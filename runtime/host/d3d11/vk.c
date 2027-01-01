/* vk.c - the Vulkan device, the window's swapchain and the frame loop. See vk.h. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <SDL2/SDL.h>
#include "vk.h"
#include <SDL2/SDL_vulkan.h>
#include <SDL2/SDL_syswm.h>
#include "win32hle.h"

#define X(f) PFN_##f f;
FFX_VK_INSTANCE_FUNCS(X)
FFX_VK_DEVICE_FUNCS(X)
#undef X
static PFN_vkGetInstanceProcAddr p_gipa;
ffx_vk_t g_vk;

/* Another Vulkan driver for the game's own drawing (Turnip, for Adreno chips). FFX_DRIVER is the
 * driver's file: a full path is used where it is (the app's own libraries), a name alone is a file
 * in the game folder, copied beside the game's library first, since Android runs no code from
 * shared storage. FFX_DRIVER_MODE "needed": only when the device's own driver can't run the game;
 * else before it. Opened by libffxdriver.so (libadrenotools), where the app carries it. If
 * anything is missing or fails, the other driver is tried.
 * driver.try is in the game folder from the moment the driver is opened until it has shown some
 * pictures. Found at the next start, the driver took the game down: it becomes driver.bad, and
 * while that is there (the app's option removes it) the driver is no longer put first. */
int ffx_vk_own_driver;
#if defined(__ANDROID__)
#include <dlfcn.h>
#include <sys/stat.h>
#include <unistd.h>
#include <android/native_window.h>
#include <vulkan/vulkan_android.h>
static int driver_copied(const char *file, char *dir, size_t ndir) {
    Dl_info me;
    if (!dladdr((void *)&driver_copied, &me) || !me.dli_fname || !strrchr(me.dli_fname, '/')) return 0;
    char to[600], buf[65536];
    snprintf(dir, ndir, "%.*s/driver/", (int)(strrchr(me.dli_fname, '/') - me.dli_fname), me.dli_fname);
    mkdir(dir, 0700);
    snprintf(to, sizeof to, "%svulkan.own.so", dir);
    FILE *in = fopen(file, "rb");
    unlink(to);
    FILE *out = in ? fopen(to, "wb") : NULL;
    int ok = in && out;
    for (size_t n; ok && (n = fread(buf, 1, sizeof buf, in)) > 0;) ok = fwrite(buf, 1, n, out) == n;
    if (out && fclose(out)) ok = 0;
    if (in) fclose(in);
    if (!ok) { fprintf(stderr, "[driver] %s: could not be copied\n", file); return 0; }
    return 1;
}
static PFN_vkGetInstanceProcAddr own_driver(void) {
    const char *file = getenv("FFX_DRIVER");
    if (!file || !*file) return NULL;
    FILE *mark = fopen("driver.try", "wb");
    if (mark) fclose(mark);
    char dir[512];
    const char *name = "vulkan.own.so";
    if (*file == '/') {
        name = strrchr(file, '/') + 1;
        snprintf(dir, sizeof dir, "%.*s", (int)(name - file), file);
    } else if (!driver_copied(file, dir, sizeof dir)) return NULL;
    /* Turnip copies a draw's constants into the shader's fast memory ahead of the draw, and on the Thor
     * (Adreno 740, TurnipZ 0.5.0) FFX's characters then came out stretched across the picture in every
     * second frame or so: gone with either of these, which leave that copying out (31 December 2026,
     * docs/performance.md). They cost no GPU time that could be measured. Set already: left as it is. */
    setenv("IR3_SHADER_DEBUG", "nouboopt,noearlypreamble", 0);
    void *lib = dlopen("libffxdriver.so", RTLD_NOW);
    void *(*open_it)(const char *, const char *) = lib ? (void *(*)(const char *, const char *))dlsym(lib, "ffx_driver_open") : NULL;
    if (!open_it) { fprintf(stderr, "[driver] no loader: %s\n", dlerror()); return NULL; }
    void *vk = open_it(dir, name);
    PFN_vkGetInstanceProcAddr g = vk ? (PFN_vkGetInstanceProcAddr)dlsym(vk, "vkGetInstanceProcAddr") : NULL;
    if (!g) { const char *e = dlerror(); fprintf(stderr, "[driver] not opened: %s\n", e ? e : "-"); return NULL; }
    fprintf(stderr, "[driver] %s opened\n", file);
    ffx_vk_own_driver = 1;
    return g;
}
#else
static PFN_vkGetInstanceProcAddr own_driver(void) { return NULL; }
#endif

static void *native_window(void);
/* SDL makes the surface with the system's loader; with our own driver it has to be that one's */
static int make_surface(SDL_Window *win) {
#if defined(__ANDROID__)
    if (ffx_vk_own_driver) {
        PFN_vkCreateAndroidSurfaceKHR mk = (PFN_vkCreateAndroidSurfaceKHR)p_gipa(g_vk.inst, "vkCreateAndroidSurfaceKHR");
        VkAndroidSurfaceCreateInfoKHR ci = { .sType = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR, .window = (struct ANativeWindow *)native_window() };
        return mk && ci.window && mk(g_vk.inst, &ci, NULL, &g_vk.surf) == VK_SUCCESS;
    }
#endif
    return SDL_Vulkan_CreateSurface(win, g_vk.inst, &g_vk.surf) == SDL_TRUE;
}

#define FRAMES 2
#define MAX_DEFER 8192
typedef struct { int kind; uint64_t h; ffx_mem m; } deferred;   /* 1 image, 2 view, 3 buffer, 4 memory only */
#define STAGING_SIZE (32u << 20)
#define RING_SIZE (32u << 20)
#define MAX_POOLS 16
static struct {
    VkCommandBuffer cmd;
    VkFence fence;
    VkSemaphore acquire;
    int begun;
    deferred *dead;
    int ndead;
    VkBuffer stage;
    ffx_mem stage_mem;
    VkDeviceSize stage_used;
    VkBuffer ring;
    ffx_mem ring_mem;
    VkDeviceSize ring_used;
    VkDescriptorPool pool[MAX_POOLS];
    int npool, curpool;
    VkQueryPool ts;                  /* FFX_STATS: GPU timestamps at the start and end of each submit */
    int ts_pending;
} g_fr[FRAMES];
static uint64_t g_frame_id;
static int g_ts_on;                              /* FFX_STATS and the queue keeps timestamps */
static double g_ts_ns;                           /* nanoseconds a timestamp tick */
static uint64_t st_gpu_ns;                       /* GPU time of the submits finished this second */
void (*ffx_vk_end_pass_hook)(void);
static int g_cur;
static VkSemaphore g_done[8];
static int g_sc_stale;
static VkExtent2D g_sc_surf_ext;                 /* the surface as it was when the swapchain was made */
static VkSurfaceTransformFlagBitsKHR g_sc_surf_xform;

static void vfail(const char *what, VkResult r) { fprintf(stderr, "[vk] %s failed: %d\n", what, (int)r); }
static int make_swapchain(void);

/* ---------------------------------------------------------------- the window's surface */
/* Android takes the window's surface away when the screen sleeps or the app goes to the
 * background, and gives a new one when it comes back: the Vulkan surface made on the old one
 * then shows nothing ever again ("BufferQueue has been abandoned", the Thor's black screen
 * after waking). So the native window is checked each frame: while there is none nothing is
 * shown (the game still runs), and when it differs from the one the surface was made on, the
 * surface and its swapchain are made anew. */
static void *g_surf_native;
static void *native_window(void) {
    SDL_SysWMinfo wm;
    SDL_VERSION(&wm.version);
    if (!SDL_GetWindowWMInfo(hle_screen_sdl_window(), &wm)) return NULL;
#if defined(__ANDROID__)
    return (void *)wm.info.android.window;
#elif defined(_WIN32)
    return (void *)wm.info.win.window;
#else
    return (void *)1;
#endif
}
/* 1 when there is a surface to show into */
static int surface_ready(void) {
    void *nw = native_window();
    if (!nw) return 0;
    if (nw == g_surf_native) return 1;
    vkDeviceWaitIdle(g_vk.dev);
    if (g_vk.sc) { vkDestroySwapchainKHR(g_vk.dev, g_vk.sc, NULL); g_vk.sc = VK_NULL_HANDLE; }
    if (g_vk.surf) { vkDestroySurfaceKHR(g_vk.inst, g_vk.surf, NULL); g_vk.surf = VK_NULL_HANDLE; }
    g_surf_native = NULL;
    if (!make_surface(hle_screen_sdl_window())) {
        fprintf(stderr, "[vk] new surface: %s\n", SDL_GetError());
        g_vk.surf = VK_NULL_HANDLE;
        return 0;
    }
    g_surf_native = nw;
    fprintf(stderr, "[vk] the window's surface was replaced: made anew\n");
    g_sc_stale = 0;
    return make_swapchain() == 0;
}

/* ---------------------------------------------------------------- swapchain */
/* SUBOPTIMAL alone is no reason to rebuild: Android says it of every frame whose turn the
 * compositor makes (the swapchain is drawn the window's way round, not pre-rotated), and a
 * rebuild each frame was the Thor's lag (2,911 in 100 s of the opening). Rebuilt only when
 * the surface's size or turn has changed since the swapchain was made. */
static int surface_changed(void) {
    VkSurfaceCapabilitiesKHR caps;
    if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(g_vk.phys, g_vk.surf, &caps) != VK_SUCCESS) return 1;
    return caps.currentExtent.width != g_sc_surf_ext.width || caps.currentExtent.height != g_sc_surf_ext.height ||
           caps.currentTransform != g_sc_surf_xform;
}
static int make_swapchain(void) {
    VkSurfaceCapabilitiesKHR caps;
    vkGetPhysicalDeviceSurfaceCapabilitiesKHR(g_vk.phys, g_vk.surf, &caps);
    g_sc_surf_ext = caps.currentExtent, g_sc_surf_xform = caps.currentTransform;
    VkExtent2D ext = caps.currentExtent;
    if (ext.width == 0xFFFFFFFFu) {
        int w = 0, h = 0;
        SDL_Vulkan_GetDrawableSize(hle_screen_sdl_window(), &w, &h);
        ext.width = (uint32_t)w, ext.height = (uint32_t)h;
    }
    if (!ext.width || !ext.height) return 1;                     /* minimised: no swapchain for now */
    /* A screen turned from its panel's own way round (a phone's portrait panel held landscape):
     * Android gives the turn in currentTransform, and on some devices the size the panel's way.
     * The frames are drawn the window's way round and the compositor turns them, so the size is
     * swapped back only when it doesn't already have the window's shape (the Thor gives it the
     * window's way: swapping there drew a portrait frame squeezed into the landscape window). */
    VkSurfaceTransformFlagBitsKHR xform = caps.currentTransform;
    if ((caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) && xform != VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR) {
        if (xform & (VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR | VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR |
                     VK_SURFACE_TRANSFORM_HORIZONTAL_MIRROR_ROTATE_90_BIT_KHR | VK_SURFACE_TRANSFORM_HORIZONTAL_MIRROR_ROTATE_270_BIT_KHR)) {
            int w = 0, h = 0;
            SDL_Vulkan_GetDrawableSize(hle_screen_sdl_window(), &w, &h);
            if (!w || !h || ((ext.width > ext.height) != (w > h))) {
                uint32_t t = ext.width; ext.width = ext.height, ext.height = t;
            }
        }
        xform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
    }
    if (!g_vk.scfmt.format) {
        uint32_t n = 0;
        vkGetPhysicalDeviceSurfaceFormatsKHR(g_vk.phys, g_vk.surf, &n, NULL);
        VkSurfaceFormatKHR f[64];
        if (n > 64) n = 64;
        vkGetPhysicalDeviceSurfaceFormatsKHR(g_vk.phys, g_vk.surf, &n, f);
        g_vk.scfmt = f[0];
        for (uint32_t i = 0; i < n; i++)
            if (f[i].format == VK_FORMAT_B8G8R8A8_UNORM || f[i].format == VK_FORMAT_R8G8B8A8_UNORM) { g_vk.scfmt = f[i]; break; }
    }
    uint32_t nimg = caps.minImageCount + 1;
    if (caps.maxImageCount && nimg > caps.maxImageCount) nimg = caps.maxImageCount;
    if (nimg > 8) nimg = 8;
    VkPresentModeKHR mode = VK_PRESENT_MODE_FIFO_KHR;            /* vsync, always there */
    const char *vs = getenv("FFX_VSYNC");
    if (vs && *vs == '0') {
        uint32_t n = 0;
        VkPresentModeKHR m[16];
        vkGetPhysicalDeviceSurfacePresentModesKHR(g_vk.phys, g_vk.surf, &n, NULL);
        if (n > 16) n = 16;
        vkGetPhysicalDeviceSurfacePresentModesKHR(g_vk.phys, g_vk.surf, &n, m);
        for (uint32_t i = 0; i < n; i++) if (m[i] == VK_PRESENT_MODE_MAILBOX_KHR) mode = m[i];
        if (mode == VK_PRESENT_MODE_FIFO_KHR)
            for (uint32_t i = 0; i < n; i++) if (m[i] == VK_PRESENT_MODE_IMMEDIATE_KHR) mode = m[i];
    }
    VkCompositeAlphaFlagBitsKHR alpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    if (!(caps.supportedCompositeAlpha & alpha))
        for (uint32_t b = 1; b <= 8; b <<= 1) if (caps.supportedCompositeAlpha & b) { alpha = (VkCompositeAlphaFlagBitsKHR)b; break; }
    VkSwapchainCreateInfoKHR ci = {
        .sType = VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR,
        .surface = g_vk.surf, .minImageCount = nimg, .imageFormat = g_vk.scfmt.format,
        .imageColorSpace = g_vk.scfmt.colorSpace, .imageExtent = ext, .imageArrayLayers = 1,
        .imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,
        .imageSharingMode = VK_SHARING_MODE_EXCLUSIVE, .preTransform = xform,
        .compositeAlpha = alpha, .presentMode = mode, .clipped = VK_TRUE, .oldSwapchain = g_vk.sc,
    };
    VkSwapchainKHR sc;
    VkResult r = vkCreateSwapchainKHR(g_vk.dev, &ci, NULL, &sc);
    if (r != VK_SUCCESS) { vfail("vkCreateSwapchainKHR", r); return -1; }
    if (g_vk.sc) { vkDeviceWaitIdle(g_vk.dev); vkDestroySwapchainKHR(g_vk.dev, g_vk.sc, NULL); }
    g_vk.sc = sc;
    g_vk.ext = ext;
    g_vk.nimg = 8;
    vkGetSwapchainImagesKHR(g_vk.dev, sc, &g_vk.nimg, g_vk.img);
    VkSemaphoreCreateInfo si = { .sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };
    for (uint32_t i = 0; i < g_vk.nimg; i++) if (!g_done[i]) vkCreateSemaphore(g_vk.dev, &si, NULL, &g_done[i]);
    g_sc_stale = 0;
    fprintf(stderr, "[vk] swapchain %ux%u, %u images, format %d, present mode %d\n",
            ext.width, ext.height, g_vk.nimg, (int)g_vk.scfmt.format, (int)mode);
    return 0;
}

/* ---------------------------------------------------------------- device */
static int g_driver_shown;                       /* pictures shown with the added driver, until it has proved itself */
static int vk_up(int own) {
    SDL_Window *win = hle_screen_sdl_window();
    if (!win) { fprintf(stderr, "[vk] no window (headless)\n"); return -1; }
    p_gipa = own ? own_driver() : NULL;
    if (own && !p_gipa) return -1;
    if (!p_gipa) p_gipa = (PFN_vkGetInstanceProcAddr)SDL_Vulkan_GetVkGetInstanceProcAddr();
    if (!p_gipa) { fprintf(stderr, "[vk] no Vulkan: %s\n", SDL_GetError()); return -1; }
    PFN_vkCreateInstance create = (PFN_vkCreateInstance)p_gipa(NULL, "vkCreateInstance");

    unsigned next = 0;
    SDL_Vulkan_GetInstanceExtensions(win, &next, NULL);
    const char *exts[16];
    if (next > 16) next = 16;
    SDL_Vulkan_GetInstanceExtensions(win, &next, exts);
    VkApplicationInfo app = { .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO, .pApplicationName = "ffx-recomp",
                              .pEngineName = "ffx-recomp d3d11", .apiVersion = VK_API_VERSION_1_3 };
    VkInstanceCreateInfo ici = { .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO, .pApplicationInfo = &app,
                                 .enabledExtensionCount = next, .ppEnabledExtensionNames = exts };
    const char *layer = "VK_LAYER_KHRONOS_validation";
    if (getenv("FFX_VK_VALIDATE")) ici.enabledLayerCount = 1, ici.ppEnabledLayerNames = &layer;
    VkResult r = create(&ici, NULL, &g_vk.inst);
    if (r != VK_SUCCESS) { vfail("vkCreateInstance", r); g_vk.inst = VK_NULL_HANDLE; return -1; }
#define X(f) f = (PFN_##f)p_gipa(g_vk.inst, #f);
    FFX_VK_INSTANCE_FUNCS(X)
#undef X
    if (!make_surface(win)) { fprintf(stderr, "[vk] surface: %s\n", SDL_GetError()); g_vk.surf = VK_NULL_HANDLE; return -1; }
    g_surf_native = native_window();

    /* the GPU: FFX_VK_GPU=n picks one; otherwise the first discrete one that can show in the window */
    uint32_t ngpu = 0;
    VkPhysicalDevice gpus[8];
    vkEnumeratePhysicalDevices(g_vk.inst, &ngpu, NULL);
    if (ngpu > 8) ngpu = 8;
    vkEnumeratePhysicalDevices(g_vk.inst, &ngpu, gpus);
    const char *pick = getenv("FFX_VK_GPU");
    int best = -1, best_score = -1;
    uint32_t best_q = 0;
    for (uint32_t i = 0; i < ngpu; i++) {
        VkPhysicalDeviceProperties p;
        vkGetPhysicalDeviceProperties(gpus[i], &p);
        uint32_t nq = 0;
        VkQueueFamilyProperties q[16];
        vkGetPhysicalDeviceQueueFamilyProperties(gpus[i], &nq, NULL);
        if (nq > 16) nq = 16;
        vkGetPhysicalDeviceQueueFamilyProperties(gpus[i], &nq, q);
        int qf = -1;
        for (uint32_t j = 0; j < nq && qf < 0; j++) {
            VkBool32 ok = 0;
            vkGetPhysicalDeviceSurfaceSupportKHR(gpus[i], j, g_vk.surf, &ok);
            if (ok && (q[j].queueFlags & VK_QUEUE_GRAPHICS_BIT)) qf = (int)j;
        }
        fprintf(stderr, "[vk] GPU %u: %s (type %d)%s\n", i, p.deviceName, (int)p.deviceType, qf < 0 ? ", cannot show here" : "");
        if (qf < 0) continue;
        int score = pick ? (atoi(pick) == (int)i ? 100 : 0) : p.deviceType == VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU ? 2 : 1;
        if (score > best_score) best = (int)i, best_score = score, best_q = (uint32_t)qf;
    }
    if (best < 0) { fprintf(stderr, "[vk] no GPU can draw into the window\n"); return -1; }
    g_vk.phys = gpus[best], g_vk.qfam = best_q;
    vkGetPhysicalDeviceProperties(g_vk.phys, &g_vk.props);
    vkGetPhysicalDeviceMemoryProperties(g_vk.phys, &g_vk.mem);

    VkPhysicalDeviceFeatures have, want = { 0 };
    vkGetPhysicalDeviceFeatures(g_vk.phys, &have);
    want.samplerAnisotropy = have.samplerAnisotropy;
    want.depthClamp = have.depthClamp;
    want.fillModeNonSolid = have.fillModeNonSolid;
    want.independentBlend = have.independentBlend;
    want.textureCompressionBC = have.textureCompressionBC;
    want.dualSrcBlend = have.dualSrcBlend;
    want.sampleRateShading = have.sampleRateShading;
    want.imageCubeArray = have.imageCubeArray;
    g_vk.feat = want;
    /* Vulkan 1.3: dynamic rendering (draws without render pass objects) */
    VkPhysicalDeviceVulkan13Features f13 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES };
    VkPhysicalDeviceFeatures2 f2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, .pNext = &f13 };
    if (g_vk.props.apiVersion >= VK_API_VERSION_1_3) vkGetPhysicalDeviceFeatures2(g_vk.phys, &f2);
    if (!f13.dynamicRendering) { fprintf(stderr, "[vk] %s: no Vulkan 1.3 dynamic rendering\n", g_vk.props.deviceName); return -1; }
    VkPhysicalDeviceVulkan13Features e13 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES, .dynamicRendering = VK_TRUE };
    VkPhysicalDeviceFeatures2 e2 = { .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2, .pNext = &e13, .features = want };
    const char *bc = getenv("FFX_VK_BC");        /* the PC decodes BC as the Thor must, unless told */
    g_vk.bc = have.textureCompressionBC && bc && *bc == '1';
    float prio = 1.0f;
    VkDeviceQueueCreateInfo qci = { .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO, .queueFamilyIndex = g_vk.qfam,
                                    .queueCount = 1, .pQueuePriorities = &prio };
    const char *dext[] = { VK_KHR_SWAPCHAIN_EXTENSION_NAME };
    VkDeviceCreateInfo dci = { .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO, .queueCreateInfoCount = 1,
                               .pQueueCreateInfos = &qci, .enabledExtensionCount = 1, .ppEnabledExtensionNames = dext,
                               .pNext = &e2 };
    r = vkCreateDevice(g_vk.phys, &dci, NULL, &g_vk.dev);
    if (r != VK_SUCCESS) { vfail("vkCreateDevice", r); g_vk.dev = VK_NULL_HANDLE; return -1; }
#define X(f) f = (PFN_##f)vkGetDeviceProcAddr(g_vk.dev, #f); if (!f) { fprintf(stderr, "[vk] no %s\n", #f); return -1; }
    FFX_VK_DEVICE_FUNCS(X)
#undef X
    vkGetDeviceQueue(g_vk.dev, g_vk.qfam, 0, &g_vk.queue);

    VkCommandPoolCreateInfo pci = { .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
                                    .flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, .queueFamilyIndex = g_vk.qfam };
    vkCreateCommandPool(g_vk.dev, &pci, NULL, &g_vk.pool);
    for (int i = 0; i < FRAMES; i++) {
        VkCommandBufferAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, .commandPool = g_vk.pool,
                                           .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY, .commandBufferCount = 1 };
        vkAllocateCommandBuffers(g_vk.dev, &ai, &g_fr[i].cmd);
        VkFenceCreateInfo fi = { .sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO, .flags = VK_FENCE_CREATE_SIGNALED_BIT };
        vkCreateFence(g_vk.dev, &fi, NULL, &g_fr[i].fence);
        VkSemaphoreCreateInfo si = { .sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO };
        vkCreateSemaphore(g_vk.dev, &si, NULL, &g_fr[i].acquire);
    }
    /* FFX_STATS: GPU time from timestamps written at each command buffer's start and end */
    if (getenv("FFX_STATS")) {
        uint32_t nq = 0;
        VkQueueFamilyProperties q[16];
        vkGetPhysicalDeviceQueueFamilyProperties(g_vk.phys, &nq, NULL);
        if (nq > 16) nq = 16;
        vkGetPhysicalDeviceQueueFamilyProperties(g_vk.phys, &nq, q);
        if (g_vk.qfam < nq && q[g_vk.qfam].timestampValidBits && g_vk.props.limits.timestampPeriod > 0) {
            g_ts_on = 1, g_ts_ns = g_vk.props.limits.timestampPeriod;
            for (int i = 0; i < FRAMES; i++) {
                VkQueryPoolCreateInfo qi = { .sType = VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO, .queryType = VK_QUERY_TYPE_TIMESTAMP, .queryCount = 2 };
                if (vkCreateQueryPool(g_vk.dev, &qi, NULL, &g_fr[i].ts) != VK_SUCCESS) g_ts_on = 0;
            }
        }
    }
    if (make_swapchain() < 0) return -1;
    g_vk.ready = 1;
    if (ffx_vk_own_driver) fprintf(stderr, "[driver] in use: %s\n", strncmp(g_vk.props.deviceName, "Adreno", 6) ? "the added one" : "the system's (the added one did not load; see logcat hook_impl)");
    fprintf(stderr, "[vk] %s, Vulkan %u.%u, BC textures %s\n", g_vk.props.deviceName,
            VK_API_VERSION_MAJOR(g_vk.props.apiVersion), VK_API_VERSION_MINOR(g_vk.props.apiVersion),
            g_vk.bc ? "sampled as they are" : "decoded on upload");
    return 0;
}

/* what a driver that could not be used leaves: the window must be free for the next one */
static void vk_down(void) {
    if (g_vk.surf && g_vk.inst) vkDestroySurfaceKHR(g_vk.inst, g_vk.surf, NULL);
    if (g_vk.inst && !g_vk.dev) vkDestroyInstance(g_vk.inst, NULL);      /* with a device made: left alone */
    memset(&g_vk, 0, sizeof g_vk);
    memset(g_done, 0, sizeof g_done);
    memset(g_fr, 0, sizeof g_fr);
    g_surf_native = NULL;
    ffx_vk_own_driver = 0;
}
int ffx_vk_init(void) {
    if (g_vk.ready) return 0;
    const char *file = getenv("FFX_DRIVER"), *mode = getenv("FFX_DRIVER_MODE");
    int have = file && *file, first = have && !(mode && !strcmp(mode, "needed"));
    if (rename("driver.try", "driver.bad") == 0) fprintf(stderr, "[driver] the added driver ended the game last time\n");
    FILE *bad = first ? fopen("driver.bad", "rb") : NULL;
    if (bad) { fclose(bad); first = 0; fprintf(stderr, "[driver] left aside: the device's own first\n"); }
    for (int go = 0; go < 1 + have; go++) {
        int own = have && (go ? !first : first);
        if (vk_up(own) == 0) { g_driver_shown = own; return 0; }
        vk_down();
        if (own) remove("driver.try");                   /* it said no, it did not crash */
        if (go < have) fprintf(stderr, "[driver] trying %s\n", own ? "the device's own driver" : "the added driver");
    }
    return -1;
}

/* ---------------------------------------------------------------- memory blocks */
#define BLOCK_SIZE (64ull << 20)
typedef struct { VkDeviceSize off, len; } span;
typedef struct {
    VkDeviceMemory mem;
    uint32_t type;
    int linear;                       /* buffers and images in blocks of their own (bufferImageGranularity) */
    uint8_t *map;
    span *free;
    int nfree, cap;
} block;
static block *g_blocks;
static int g_nblocks;

static void mem_release(const ffx_mem *m);

static int block_take(block *b, VkDeviceSize size, VkDeviceSize align, VkDeviceSize *off) {
    for (int i = 0; i < b->nfree; i++) {
        VkDeviceSize start = (b->free[i].off + align - 1) & ~(align - 1), end = b->free[i].off + b->free[i].len;
        if (start + size > end) continue;
        span tail = { start + size, end - (start + size) };
        VkDeviceSize head = start - b->free[i].off;
        if (head) b->free[i].len = head;                 /* the part before stays free */
        else { memmove(&b->free[i], &b->free[i + 1], (size_t)(b->nfree - i - 1) * sizeof(span)); b->nfree--; i--; }
        if (tail.len) {
            if (b->nfree == b->cap) b->cap = b->cap ? b->cap * 2 : 16, b->free = (span *)realloc(b->free, (size_t)b->cap * sizeof(span));
            int at = i + 1;
            memmove(&b->free[at + 1], &b->free[at], (size_t)(b->nfree - at) * sizeof(span));
            b->free[at] = tail, b->nfree++;
        }
        *off = start;
        return 1;
    }
    return 0;
}
static void block_give(block *b, VkDeviceSize off, VkDeviceSize len) {
    int i = 0;
    while (i < b->nfree && b->free[i].off < off) i++;
    if (b->nfree == b->cap) b->cap = b->cap ? b->cap * 2 : 16, b->free = (span *)realloc(b->free, (size_t)b->cap * sizeof(span));
    memmove(&b->free[i + 1], &b->free[i], (size_t)(b->nfree - i) * sizeof(span));
    b->free[i] = (span){ off, len }, b->nfree++;
    if (i + 1 < b->nfree && b->free[i].off + b->free[i].len == b->free[i + 1].off) {      /* merge with the next */
        b->free[i].len += b->free[i + 1].len;
        memmove(&b->free[i + 1], &b->free[i + 2], (size_t)(b->nfree - i - 2) * sizeof(span)), b->nfree--;
    }
    if (i > 0 && b->free[i - 1].off + b->free[i - 1].len == b->free[i].off) {          /* and the one before */
        b->free[i - 1].len += b->free[i].len;
        memmove(&b->free[i], &b->free[i + 1], (size_t)(b->nfree - i - 1) * sizeof(span)), b->nfree--;
    }
}

static int mem_alloc(VkMemoryRequirements mr, VkMemoryPropertyFlags props, int linear, ffx_mem *out) {
    uint32_t type = ffx_vk_memtype(mr.memoryTypeBits, props);
    if (type == ~0u && (props & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) && (props & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT))
        type = ffx_vk_memtype(mr.memoryTypeBits, props & ~(VkMemoryPropertyFlags)VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (type == ~0u) { fprintf(stderr, "[vk] no memory type for 0x%X\n", (unsigned)props); return -1; }
    int host = (g_vk.mem.memoryTypes[type].propertyFlags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) != 0;
    memset(out, 0, sizeof *out);
    if (mr.size > BLOCK_SIZE / 2) {                      /* large: memory of its own */
        VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = mr.size, .memoryTypeIndex = type };
        VkResult r = vkAllocateMemory(g_vk.dev, &ai, NULL, &out->mem);
        if (r != VK_SUCCESS) { vfail("vkAllocateMemory", r); return -1; }
        out->size = mr.size, out->block = -1;
        if (host) vkMapMemory(g_vk.dev, out->mem, 0, VK_WHOLE_SIZE, 0, (void **)&out->map);
        return 0;
    }
    for (int pass = 0; pass < 2; pass++) {
        for (int i = 0; i < g_nblocks; i++) {
            block *b = &g_blocks[i];
            VkDeviceSize off;
            if (b->type != type || b->linear != linear || !block_take(b, mr.size, mr.alignment ? mr.alignment : 1, &off)) continue;
            out->mem = b->mem, out->off = off, out->size = mr.size, out->block = i;
            out->map = b->map ? b->map + off : NULL;
            return 0;
        }
        /* none had room: a new block */
        VkMemoryAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO, .allocationSize = BLOCK_SIZE, .memoryTypeIndex = type };
        VkDeviceMemory m;
        VkResult r = vkAllocateMemory(g_vk.dev, &ai, NULL, &m);
        if (r != VK_SUCCESS) { vfail("vkAllocateMemory (block)", r); return -1; }
        g_blocks = (block *)realloc(g_blocks, (size_t)(g_nblocks + 1) * sizeof(block));
        block *b = &g_blocks[g_nblocks++];
        memset(b, 0, sizeof *b);
        b->mem = m, b->type = type, b->linear = linear;
        if (host) vkMapMemory(g_vk.dev, m, 0, VK_WHOLE_SIZE, 0, (void **)&b->map);
        block_give(b, 0, BLOCK_SIZE);
    }
    return -1;
}
static void mem_release(const ffx_mem *m) {
    if (!m->mem) return;
    if (m->block < 0) vkFreeMemory(g_vk.dev, m->mem, NULL);
    else block_give(&g_blocks[m->block], m->off, m->size);
}

/* ---------------------------------------------------------------- frames */
static void free_dead(int f) {
    for (int i = 0; i < g_fr[f].ndead; i++) {
        deferred *d = &g_fr[f].dead[i];
        if (d->kind == 1) vkDestroyImage(g_vk.dev, (VkImage)(uintptr_t)d->h, NULL);
        else if (d->kind == 2) vkDestroyImageView(g_vk.dev, (VkImageView)(uintptr_t)d->h, NULL);
        else if (d->kind == 3) vkDestroyBuffer(g_vk.dev, (VkBuffer)(uintptr_t)d->h, NULL);
        mem_release(&d->m);
    }
    g_fr[f].ndead = 0;
    g_fr[f].stage_used = 0;
    g_fr[f].ring_used = 0;
    for (int i = 0; i < g_fr[f].npool; i++) vkResetDescriptorPool(g_vk.dev, g_fr[f].pool[i], 0);
    g_fr[f].curpool = 0;
}
static void defer(int kind, uint64_t h, const ffx_mem *m) {
    if (!g_fr[g_cur].dead) g_fr[g_cur].dead = (deferred *)malloc(MAX_DEFER * sizeof(deferred));
    if (g_fr[g_cur].ndead >= MAX_DEFER) ffx_vk_flush();
    deferred *d = &g_fr[g_cur].dead[g_fr[g_cur].ndead++];
    d->kind = kind, d->h = h;
    if (m) d->m = *m; else memset(&d->m, 0, sizeof d->m);
}
void ffx_vk_defer_image(VkImage img, const ffx_mem *mem) { defer(1, (uint64_t)(uintptr_t)img, mem); }
void ffx_vk_defer_view(VkImageView v) { defer(2, (uint64_t)(uintptr_t)v, NULL); }
void ffx_vk_defer_buffer(VkBuffer b, const ffx_mem *mem) { defer(3, (uint64_t)(uintptr_t)b, mem); }

static VkCommandBuffer frame_cmd(void);
static uint64_t st_fence_ns, st_acq_ns;
static uint64_t st_end_ns, st_submit_ns, st_present_ns;
/* nanoseconds: whole seconds and the remainder apart, since the counter times 1e9 passes 2^64
 * after some 18 seconds of uptime at a 1 GHz counter (it did: a bogus interval every wrap) */
static uint64_t now_ns(void) {
    static uint64_t f;
    if (!f) f = SDL_GetPerformanceFrequency();
    uint64_t c = SDL_GetPerformanceCounter();
    return c / f * 1000000000ull + c % f * 1000000000ull / f;
}
uint8_t *ffx_vk_ring(VkDeviceSize size, VkDeviceSize align, VkBuffer *buf, VkDeviceSize *off) {
    frame_cmd();
    if (!g_fr[g_cur].ring)
        ffx_vk_buffer(RING_SIZE, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT |
                      VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      &g_fr[g_cur].ring, &g_fr[g_cur].ring_mem);
    VkDeviceSize at = (g_fr[g_cur].ring_used + align - 1) & ~(align - 1);
    if (at + size <= RING_SIZE) {
        g_fr[g_cur].ring_used = at + size;
        *buf = g_fr[g_cur].ring, *off = at;
        return g_fr[g_cur].ring_mem.map + at;
    }
    ffx_mem m;                                           /* full: a buffer of its own, freed with the frame */
    if (ffx_vk_buffer(size, VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT |
                      VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, buf, &m)) return NULL;
    ffx_vk_defer_buffer(*buf, &m);
    *off = 0;
    return m.map;
}
VkDescriptorSet ffx_vk_descset(VkDescriptorSetLayout layout) {
    frame_cmd();
    for (;;) {
        int f = g_cur, p = g_fr[f].curpool;
        if (p == g_fr[f].npool) {
            if (p == MAX_POOLS) hle_fatal("[vk] descriptor pools: more than %d in a frame", MAX_POOLS);
            VkDescriptorPoolSize sz[] = { { VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, 16384 }, { VK_DESCRIPTOR_TYPE_SAMPLER, 16384 },
                                          { VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE, 16384 }, { VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER, 4096 } };
            VkDescriptorPoolCreateInfo ci = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO, .maxSets = 4096,
                                              .poolSizeCount = 4, .pPoolSizes = sz };
            VkResult r = vkCreateDescriptorPool(g_vk.dev, &ci, NULL, &g_fr[f].pool[p]);
            if (r != VK_SUCCESS) hle_fatal("[vk] vkCreateDescriptorPool: %d", (int)r);
            g_fr[f].npool++;
        }
        VkDescriptorSetAllocateInfo ai = { .sType = VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO,
                                           .descriptorPool = g_fr[f].pool[p], .descriptorSetCount = 1, .pSetLayouts = &layout };
        VkDescriptorSet set;
        if (vkAllocateDescriptorSets(g_vk.dev, &ai, &set) == VK_SUCCESS) return set;
        g_fr[f].curpool++;                               /* this pool is full: the next */
    }
}
uint64_t ffx_vk_frame_id(void) { frame_cmd(); return g_frame_id; }

uint8_t *ffx_vk_staging(VkDeviceSize size, VkBuffer *buf, VkDeviceSize *off) {
    frame_cmd();                                         /* the frame is open: its staging was freed */
    if (!g_fr[g_cur].stage)
        ffx_vk_buffer(STAGING_SIZE, VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                      &g_fr[g_cur].stage, &g_fr[g_cur].stage_mem);
    VkDeviceSize at = (g_fr[g_cur].stage_used + 15) & ~(VkDeviceSize)15;
    if (at + size <= STAGING_SIZE) {
        g_fr[g_cur].stage_used = at + size;
        *buf = g_fr[g_cur].stage, *off = at;
        return g_fr[g_cur].stage_mem.map + at;
    }
    /* larger than what is left: a buffer of its own, freed with the frame */
    ffx_mem m;
    if (ffx_vk_buffer(size, VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
                      VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, buf, &m)) return NULL;
    ffx_vk_defer_buffer(*buf, &m);
    *off = 0;
    return m.map;
}

static VkCommandBuffer frame_cmd(void) {
    if (!g_fr[g_cur].begun) {
        g_frame_id++;
        uint64_t t0 = now_ns();
        vkWaitForFences(g_vk.dev, 1, &g_fr[g_cur].fence, VK_TRUE, UINT64_MAX);
        st_fence_ns += now_ns() - t0;
        if (g_fr[g_cur].ts_pending) {                    /* the last submit from this slot is done: its GPU time */
            uint64_t t[2];
            if (vkGetQueryPoolResults(g_vk.dev, g_fr[g_cur].ts, 0, 2, sizeof t, t, 8, VK_QUERY_RESULT_64_BIT) == VK_SUCCESS && t[1] > t[0])
                st_gpu_ns += (uint64_t)((double)(t[1] - t[0]) * g_ts_ns);
            g_fr[g_cur].ts_pending = 0;
        }
        free_dead(g_cur);
        VkCommandBufferBeginInfo bi = { .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
                                        .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT };
        vkBeginCommandBuffer(g_fr[g_cur].cmd, &bi);
        if (g_ts_on) {
            vkCmdResetQueryPool(g_fr[g_cur].cmd, g_fr[g_cur].ts, 0, 2);
            vkCmdWriteTimestamp(g_fr[g_cur].cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, g_fr[g_cur].ts, 0);
        }
        g_fr[g_cur].begun = 1;
    }
    return g_fr[g_cur].cmd;
}
VkCommandBuffer ffx_vk_cmd_draw(void) { return frame_cmd(); }
VkCommandBuffer ffx_vk_cmd(void) {
    if (ffx_vk_end_pass_hook) ffx_vk_end_pass_hook();
    return frame_cmd();
}

void ffx_vk_barrier(VkCommandBuffer cmd) {
    VkMemoryBarrier mb = { .sType = VK_STRUCTURE_TYPE_MEMORY_BARRIER,
                           .srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT,
                           .dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT };
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &mb, 0, NULL, 0, NULL);
}

static void submit(VkSemaphore wait, VkSemaphore signal) {
    VkCommandBuffer cmd = ffx_vk_cmd();
    if (g_ts_on) vkCmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, g_fr[g_cur].ts, 1), g_fr[g_cur].ts_pending = 1;
    uint64_t te = now_ns();
    vkEndCommandBuffer(cmd);
    st_end_ns += now_ns() - te;
    VkPipelineStageFlags stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
    VkSubmitInfo si = { .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO, .commandBufferCount = 1, .pCommandBuffers = &cmd,
                        .waitSemaphoreCount = wait ? 1u : 0u, .pWaitSemaphores = &wait, .pWaitDstStageMask = &stage,
                        .signalSemaphoreCount = signal ? 1u : 0u, .pSignalSemaphores = &signal };
    vkResetFences(g_vk.dev, 1, &g_fr[g_cur].fence);
    uint64_t t0 = now_ns();
    VkResult r = vkQueueSubmit(g_vk.queue, 1, &si, g_fr[g_cur].fence);
    st_submit_ns += now_ns() - t0;
    if (r != VK_SUCCESS) hle_fatal("[vk] vkQueueSubmit: %d (device lost?)", (int)r);
    g_fr[g_cur].begun = 0;
}

void ffx_vk_flush(void) {
    if (!g_fr[g_cur].begun) return;
    submit(VK_NULL_HANDLE, VK_NULL_HANDLE);
    vkWaitForFences(g_vk.dev, 1, &g_fr[g_cur].fence, VK_TRUE, UINT64_MAX);
    free_dead(g_cur);
}

static void image_barrier(VkCommandBuffer cmd, VkImage img, VkImageLayout from, VkImageLayout to,
                          VkAccessFlags src, VkAccessFlags dst) {
    VkImageMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .srcAccessMask = src, .dstAccessMask = dst,
                               .oldLayout = from, .newLayout = to, .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .image = img,
                               .subresourceRange = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 } };
    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 1, &b);
}

/* FFX_SHOT=n,m,...: the game's picture of those frames as shot_<n>.bmp (RGBA8 or BGRA8 back buffers) */
static void screenshot(VkImage src, uint32_t w, uint32_t h, uint32_t frame) {
    VkBuffer b;
    ffx_mem m;
    VkDeviceSize size = (VkDeviceSize)w * h * 4;
    if (ffx_vk_buffer(size, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, &b, &m)) return;
    VkCommandBuffer cmd = ffx_vk_cmd();
    ffx_vk_barrier(cmd);
    VkBufferImageCopy r = { .imageSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .imageExtent = { w, h, 1 } };
    vkCmdCopyImageToBuffer(cmd, src, VK_IMAGE_LAYOUT_GENERAL, b, 1, &r);
    ffx_vk_flush();
    /* beside the host program (the game changes the working folder to its own install) */
    char name[1024];
    char *base = SDL_GetBasePath();
    snprintf(name, sizeof name, "%sshot_%u.bmp", base ? base : "", frame);
    SDL_free(base);
    FILE *f = fopen(name, "wb");
    if (f) {
        uint32_t hdr[13] = { 0, 0, 54, 40, w, (uint32_t)-(int32_t)h, 1 | (32 << 16), 0, (uint32_t)size, 2835, 2835, 0, 0 };
        uint32_t fsize = 54 + (uint32_t)size;
        fwrite("BM", 1, 2, f);
        fwrite(&fsize, 4, 1, f);
        fwrite(hdr + 1, 4, 12, f);
        uint8_t *px = (uint8_t *)malloc((size_t)size);
        memcpy(px, m.map, (size_t)size);
        for (VkDeviceSize i = 0; i < size; i += 4) { uint8_t t = px[i]; px[i] = px[i + 2]; px[i + 2] = t; }   /* RGBA to BMP's BGRA */
        fwrite(px, 1, (size_t)size, f);
        free(px);
        fclose(f);
        fprintf(stderr, "[vk] wrote %s\n", name);
    }
    vkDestroyBuffer(g_vk.dev, b, NULL);
    mem_release(&m);
}

/* FFX_STATS: once a second, what a frame costs and how evenly frames come.
 *   [pace] the time between one shown frame and the next (ms): fastest, median, 95th and 99th
 *          percentile, slowest; "late" frames took over 50 ms (at 30 a second on a 60 Hz screen a
 *          frame that misses its turn shows for 50 ms or more), "early" ones under 25 ms.
 *   [gpu]  the GPU's own time on this second's command buffers, per frame; the render thread's
 *          time waiting on the GPU (a frame slot still in use) and on the swapchain.
 *   [stats] draws, objects, pipelines, uploads, and render passes ended early, by cause. */
#define PACE_MAX 512
static void stats(void) {
    static int on = -1;
    static uint64_t last, frames, prev;
    static float iv[PACE_MAX];
    static int niv;
    if (on < 0) on = getenv("FFX_STATS") != NULL;
    if (!on) return;
    extern int ffx_stat_live, ffx_stat_pipes, ffx_stat_draws, ffx_stat_passes, ffx_stat_split, ffx_stat_split_by[8];
    extern uint64_t ffx_stat_pipe_ns, ffx_stat_shader_ns;
    extern int ffx_stat_newpipes, ffx_stat_newshaders;
    uint64_t t = now_ns();
    if (prev && niv < PACE_MAX) iv[niv++] = (float)((t - prev) / 1e6);
    prev = t;
    frames++;
    if (!last) last = t;
    if (t - last < 1000000000ull) return;
    /* the intervals in order (insertion sort: at most a few dozen) */
    for (int i = 1; i < niv; i++) { float v = iv[i]; int j = i - 1; while (j >= 0 && iv[j] > v) iv[j + 1] = iv[j], j--; iv[j + 1] = v; }
    int late = 0, early = 0;
    double sum = 0;
    for (int i = 0; i < niv; i++) { sum += iv[i]; if (iv[i] > 50.f) late++; if (iv[i] < 25.f) early++; }
#define PCT(q) (niv ? iv[(int)((niv - 1) * (q) + 0.5)] : 0.f)
    fprintf(stderr, "[pace] %d frames in %.0f ms: min %.1f, median %.1f, p95 %.1f, p99 %.1f, max %.1f ms; %d late (>50), %d early (<25)\n",
            niv, (t - last) / 1e6, PCT(0), PCT(0.5), PCT(0.95), PCT(0.99), PCT(1), late, early);
#undef PCT
    fprintf(stderr, "[gpu] %.1f ms/frame on the GPU%s; waiting for a frame slot %.1f ms/frame, for the swapchain %.1f ms/frame; "
            "new pipelines %d (%.1f ms), new shaders %d (%.1f ms)\n",
            st_gpu_ns / 1e6 / (double)frames, g_ts_on ? "" : " (no timestamps)", st_fence_ns / 1e6 / (double)frames,
            st_acq_ns / 1e6 / (double)frames, ffx_stat_newpipes, ffx_stat_pipe_ns / 1e6, ffx_stat_newshaders, ffx_stat_shader_ns / 1e6);
    ffx_stat_newpipes = ffx_stat_newshaders = 0, ffx_stat_pipe_ns = ffx_stat_shader_ns = 0, st_gpu_ns = 0;
    niv = 0;
    (void)sum;
    extern uint64_t ffx_stat_copied, ffx_stat_copies, ffx_stat_big[4];
    fprintf(stderr, "[stats] %d passes/frame, %d ended early (buffer upload %d, texture upload %d, clear %d, copy %d, mips %d, new image %d, other %d)\n",
            (int)(ffx_stat_passes / frames), (int)(ffx_stat_split / frames), (int)(ffx_stat_split_by[1] / frames),
            (int)(ffx_stat_split_by[2] / frames), (int)(ffx_stat_split_by[3] / frames), (int)(ffx_stat_split_by[4] / frames),
            (int)(ffx_stat_split_by[6] / frames), (int)(ffx_stat_split_by[7] / frames), (int)(ffx_stat_split_by[5] / frames));
    ffx_stat_passes = ffx_stat_split = 0;
    memset(ffx_stat_split_by, 0, sizeof(int) * 8);
    fprintf(stderr, "[stats] %llu frames, %d draws/frame, %d objects, %d pipelines, "
            "copied %llu KB/frame in %llu copies (by buffer size <4K %llu, <64K %llu, <1M %llu, more %llu KB)\n",
            (unsigned long long)frames, (int)(ffx_stat_draws / frames), ffx_stat_live, ffx_stat_pipes,
            (unsigned long long)(ffx_stat_copied / frames / 1024), (unsigned long long)(ffx_stat_copies / frames),
            (unsigned long long)(ffx_stat_big[0] / frames / 1024), (unsigned long long)(ffx_stat_big[1] / frames / 1024),
            (unsigned long long)(ffx_stat_big[2] / frames / 1024), (unsigned long long)(ffx_stat_big[3] / frames / 1024));
    ffx_stat_copied = ffx_stat_copies = 0, ffx_stat_big[0] = ffx_stat_big[1] = ffx_stat_big[2] = ffx_stat_big[3] = 0;
    /* the drawing thread's own processor time, and its waits inside the driver: all of it with the machine held */
    static uint64_t cpu0;
    struct timespec ct;
    clock_gettime(CLOCK_THREAD_CPUTIME_ID, &ct);
    uint64_t cpu = (uint64_t)ct.tv_sec * 1000000000ull + (uint64_t)ct.tv_nsec;
    fprintf(stderr, "[wait] per frame: end %.2f, submit %.2f, present %.2f ms; drawing thread %.2f ms of processor\n",
            st_end_ns / 1e6 / (double)frames, st_submit_ns / 1e6 / (double)frames, st_present_ns / 1e6 / (double)frames,
            cpu0 ? (double)(cpu - cpu0) / 1e6 / (double)frames : 0.0);
    cpu0 = cpu, st_end_ns = st_submit_ns = st_present_ns = 0;
    last = t, frames = 0, ffx_stat_draws = 0, st_fence_ns = st_acq_ns = 0;
}
/* frames shown per second, over the last half second or more: the FPS readout (GameActivity.java,
 * through ffx_jni.c) */
volatile float g_ffx_fps;
void ffx_vk_present(VkImage src, uint32_t w, uint32_t h) {
    static uint32_t frame;
    frame++;
    {
        static uint64_t t0;
        static uint32_t f0;
        uint64_t t = now_ns();
        if (!t0) t0 = t, f0 = frame;
        else if (t - t0 >= 500000000ull) g_ffx_fps = (float)((frame - f0) * 1e9 / (double)(t - t0)), t0 = t, f0 = frame;
    }
    stats();
    extern void ffx_draw_pcache_tick(void);
    ffx_draw_pcache_tick();
    const char *shots = getenv("FFX_SHOT");
    if (shots) {
        for (const char *p = shots; *p;) {
            if ((uint32_t)strtoul(p, NULL, 10) == frame) { screenshot(src, w, h, frame); break; }
            while (*p && *p != ',') p++;
            if (*p) p++;
        }
    }
    /* FFX_SHOT_FILE: a shot (shot_<frame>.bmp) whenever that file exists, which is then deleted:
     * a test driver asks for the picture when it wants it */
    static const char *req = (const char *)-1;
    if (req == (const char *)-1) req = getenv("FFX_SHOT_FILE");
    if (req && !(frame % 10)) {
        FILE *f = fopen(req, "rb");
        if (f) { fclose(f); remove(req); screenshot(src, w, h, frame); fprintf(stderr, "[vk] shot_%u.bmp\n", frame); }
    }
    extern int ffx_split_why;
    ffx_split_why = -1;                                  /* the frame's end: not a pass ended early */
    VkCommandBuffer cmd = ffx_vk_cmd();
    uint32_t idx = 0;
    VkResult r = VK_ERROR_OUT_OF_DATE_KHR;
    int ready = surface_ready();
    if (ready && g_sc_stale) make_swapchain();
    uint64_t ta = now_ns();
    if (ready && !g_sc_stale && g_vk.sc) {
        r = vkAcquireNextImageKHR(g_vk.dev, g_vk.sc, UINT64_MAX, g_fr[g_cur].acquire, VK_NULL_HANDLE, &idx);
        if (r == VK_ERROR_OUT_OF_DATE_KHR && make_swapchain() == 0)
            r = vkAcquireNextImageKHR(g_vk.dev, g_vk.sc, UINT64_MAX, g_fr[g_cur].acquire, VK_NULL_HANDLE, &idx);
    }
    st_acq_ns += now_ns() - ta;
    if (r == VK_ERROR_SURFACE_LOST_KHR) g_surf_native = NULL;          /* made anew next frame */
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) {             /* nothing to show into: the work still runs */
        submit(VK_NULL_HANDLE, VK_NULL_HANDLE);
        g_cur = (g_cur + 1) % FRAMES;
        return;
    }
    VkImage dst = g_vk.img[idx];
    ffx_vk_barrier(cmd);
    image_barrier(cmd, dst, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT);
    VkClearColorValue black = { { 0, 0, 0, 1 } };
    VkImageSubresourceRange all = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1 };
    vkCmdClearColorImage(cmd, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &all);
    image_barrier(cmd, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                  VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);
    /* letterboxed: the game's picture as large as the window allows, its shape kept */
    uint32_t W = g_vk.ext.width, H = g_vk.ext.height, dw = W, dh = (uint32_t)((uint64_t)W * h / w);
    if (dh > H) dh = H, dw = (uint32_t)((uint64_t)H * w / h);
    int32_t x = (int32_t)(W - dw) / 2, y = (int32_t)(H - dh) / 2;
    VkImageBlit blit = {
        .srcSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 }, .srcOffsets = { { 0, 0, 0 }, { (int32_t)w, (int32_t)h, 1 } },
        .dstSubresource = { VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1 },
        .dstOffsets = { { x, y, 0 }, { x + (int32_t)dw, y + (int32_t)dh, 1 } },
    };
    vkCmdBlitImage(cmd, src, VK_IMAGE_LAYOUT_GENERAL, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_LINEAR);
    image_barrier(cmd, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0);
    submit(g_fr[g_cur].acquire, g_done[idx]);
    VkPresentInfoKHR pi = { .sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR, .waitSemaphoreCount = 1, .pWaitSemaphores = &g_done[idx],
                            .swapchainCount = 1, .pSwapchains = &g_vk.sc, .pImageIndices = &idx };
    uint64_t tp = now_ns();
    r = vkQueuePresentKHR(g_vk.queue, &pi);
    st_present_ns += now_ns() - tp;
    if (g_driver_shown && r >= 0 && ++g_driver_shown > 60) { g_driver_shown = 0; remove("driver.try"); }
    if (r == VK_ERROR_OUT_OF_DATE_KHR || (r == VK_SUBOPTIMAL_KHR && surface_changed())) g_sc_stale = 1;
    if (r == VK_ERROR_SURFACE_LOST_KHR) g_surf_native = NULL;
    hle_screen_gl_picture((int)w, (int)h, x, y, (int)dw, (int)dh);
    g_cur = (g_cur + 1) % FRAMES;
}

/* ---------------------------------------------------------------- memory */
uint32_t ffx_vk_memtype(uint32_t bits, VkMemoryPropertyFlags want) {
    for (uint32_t i = 0; i < g_vk.mem.memoryTypeCount; i++)
        if ((bits & (1u << i)) && (g_vk.mem.memoryTypes[i].propertyFlags & want) == want) return i;
    return ~0u;
}

int ffx_vk_image(const VkImageCreateInfo *ci, VkImage *img, ffx_mem *mem) {
    VkResult r = vkCreateImage(g_vk.dev, ci, NULL, img);
    if (r != VK_SUCCESS) { vfail("vkCreateImage", r); return -1; }
    VkMemoryRequirements mr;
    vkGetImageMemoryRequirements(g_vk.dev, *img, &mr);
    if (mem_alloc(mr, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0, mem)) { vkDestroyImage(g_vk.dev, *img, NULL); return -1; }
    vkBindImageMemory(g_vk.dev, *img, mem->mem, mem->off);
    VkImageAspectFlags aspect = VK_IMAGE_ASPECT_COLOR_BIT;
    if (ci->usage & VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT) {
        aspect = VK_IMAGE_ASPECT_DEPTH_BIT;
        if (ci->format == VK_FORMAT_D24_UNORM_S8_UINT || ci->format == VK_FORMAT_D32_SFLOAT_S8_UINT) aspect |= VK_IMAGE_ASPECT_STENCIL_BIT;
    }
    VkImageMemoryBarrier b = { .sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, .dstAccessMask = VK_ACCESS_MEMORY_WRITE_BIT | VK_ACCESS_MEMORY_READ_BIT,
                               .oldLayout = VK_IMAGE_LAYOUT_UNDEFINED, .newLayout = VK_IMAGE_LAYOUT_GENERAL,
                               .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
                               .image = *img, .subresourceRange = { aspect, 0, VK_REMAINING_MIP_LEVELS, 0, VK_REMAINING_ARRAY_LAYERS } };
    extern int ffx_split_why;
    ffx_split_why = 7;
    vkCmdPipelineBarrier(ffx_vk_cmd(), VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, NULL, 0, NULL, 1, &b);
    return 0;
}

int ffx_vk_buffer(VkDeviceSize size, VkBufferUsageFlags usage, VkMemoryPropertyFlags props, VkBuffer *buf, ffx_mem *mem) {
    VkBufferCreateInfo bi = { .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO, .size = size ? size : 4, .usage = usage,
                              .sharingMode = VK_SHARING_MODE_EXCLUSIVE };
    VkResult r = vkCreateBuffer(g_vk.dev, &bi, NULL, buf);
    if (r != VK_SUCCESS) { vfail("vkCreateBuffer", r); return -1; }
    VkMemoryRequirements mr;
    vkGetBufferMemoryRequirements(g_vk.dev, *buf, &mr);
    if (mem_alloc(mr, props, 1, mem)) { vkDestroyBuffer(g_vk.dev, *buf, NULL); return -1; }
    vkBindBufferMemory(g_vk.dev, *buf, mem->mem, mem->off);
    return 0;
}
