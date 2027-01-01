/* dxgi.c - DXGI: the factory, one adapter, one output (the screen) and the swap chain.
 * See docs/d3d11.md. The adapter reports itself as the Thor's GPU on every host, so the
 * game picks the same settings on the PC test host as on the device. */
#include <stdio.h>
#include <string.h>
#include "d3d11_int.h"

static uint32_t g_vt_factory, g_vt_adapter, g_vt_output, g_vt_swapchain;
static ffx_obj *g_factory, *g_adapter, *g_output;

/* The modes the output lists (the Thor's top screen is 1920x1080, 60 Hz) */
static const uint32_t k_modes[][2] = { { 1280, 720 }, { 1600, 900 }, { 1920, 1080 } };
#define NMODES 3

static void put_w(uint32_t dst, const char *s, int cap) {
    int i = 0;
    for (; s[i] && i + 1 < cap; i++) MEM16(dst + 2 * i) = (uint8_t)s[i];
    MEM16(dst + 2 * i) = 0;
}

/* ---------------------------------------------------------------- factory */
static void fa_EnumAdapters(void) {                       /* (this, i, &adapter) */
    if (A32(1) > 0) { if (A32(2)) MEM32(A32(2)) = 0; RET(DXGI_ERROR_NOT_FOUND, 3); }
    ffx_obj_addref(g_adapter);
    if (A32(2)) MEM32(A32(2)) = ffx_obj_guest(g_adapter, 0);
    RET(S_OK, 3);
}
static void fa_MakeWindowAssociation(void) { RET(S_OK, 3); }
static void fa_GetWindowAssociation(void) { if (A32(1)) MEM32(A32(1)) = hle_first_hwnd(); RET(S_OK, 2); }
static void fa_CreateSwapChain(void) {                    /* (this, device, &desc, &swapchain) */
    uint32_t sc = ffx_dxgi_swapchain_new(A32(2));
    if (A32(3)) MEM32(A32(3)) = sc;
    RET(sc ? S_OK : E_INVALIDARG, 4);
}
static void fa_IsCurrent(void) { RET(1, 1); }
static void fa_GetParent(void) { if (A32(2)) MEM32(A32(2)) = 0; RET(E_NOINTERFACE, 3); }

static const win32hle_shim k_factory_impl[] = {
    FFX_IUNKNOWN, FFX_PRIVDATA,
    { "GetParent",             fa_GetParent },
    { "EnumAdapters",          fa_EnumAdapters },
    { "EnumAdapters1",         fa_EnumAdapters },
    { "MakeWindowAssociation", fa_MakeWindowAssociation },
    { "GetWindowAssociation",  fa_GetWindowAssociation },
    { "CreateSwapChain",       fa_CreateSwapChain },
    { "IsCurrent",             fa_IsCurrent },
    { 0, 0 }
};

/* ---------------------------------------------------------------- adapter */
static void adapter_desc(uint32_t d, int one) {           /* DXGI_ADAPTER_DESC(1): 292 (296) bytes */
    memset(hle_ptr(d), 0, one ? 296 : 292);
    put_w(d, "Adreno (TM) 740", 128);
    MEM32(d + 256) = 0x5143;                               /* VendorId: Qualcomm */
    MEM32(d + 260) = 0x43050A01;                           /* DeviceId */
    MEM32(d + 264) = 0, MEM32(d + 268) = 0;                /* SubSysId, Revision */
    MEM32(d + 272) = 2048u << 20;                          /* DedicatedVideoMemory: 2 GB (SIZE_T: 32-bit) */
    MEM32(d + 276) = 0;                                    /* DedicatedSystemMemory */
    MEM32(d + 280) = 2048u << 20;                          /* SharedSystemMemory */
    MEM32(d + 284) = 0x0001F00D, MEM32(d + 288) = 0;       /* AdapterLuid */
    if (one) MEM32(d + 292) = 0;                           /* Flags (DESC1) */
}
static void ad_GetDesc(void)  { adapter_desc(A32(1), 0); RET(S_OK, 2); }
static void ad_GetDesc1(void) { adapter_desc(A32(1), 1); RET(S_OK, 2); }
static void ad_EnumOutputs(void) {                        /* (this, i, &output) */
    if (A32(1) > 0) { if (A32(2)) MEM32(A32(2)) = 0; RET(DXGI_ERROR_NOT_FOUND, 3); }
    ffx_obj_addref(g_output);
    if (A32(2)) MEM32(A32(2)) = ffx_obj_guest(g_output, 0);
    RET(S_OK, 3);
}
static void ad_CheckInterfaceSupport(void) {              /* (this, guid, &umd version 64) */
    if (A32(2)) MEM32(A32(2)) = 0x00010000u, MEM32(A32(2) + 4) = 0x000A0000u;
    RET(S_OK, 3);
}
static void ad_GetParent(void) { RET(ffx_obj_query(g_factory, A32(1), A32(2)), 3); }

static const win32hle_shim k_adapter_impl[] = {
    FFX_IUNKNOWN, FFX_PRIVDATA,
    { "GetParent",             ad_GetParent },
    { "EnumOutputs",           ad_EnumOutputs },
    { "GetDesc",               ad_GetDesc },
    { "GetDesc1",              ad_GetDesc1 },
    { "CheckInterfaceSupport", ad_CheckInterfaceSupport },
    { 0, 0 }
};

/* ---------------------------------------------------------------- output */
static void ou_GetDesc(void) {                            /* DXGI_OUTPUT_DESC: 92 bytes */
    uint32_t d = A32(1);
    memset(hle_ptr(d), 0, 92);
    put_w(d, "\\\\.\\DISPLAY1", 32);
    MEM32(d + 72) = 1920, MEM32(d + 76) = 1080;            /* DesktopCoordinates right, bottom */
    MEM32(d + 80) = 1;                                     /* AttachedToDesktop */
    MEM32(d + 84) = 1;                                     /* DXGI_MODE_ROTATION_IDENTITY */
    MEM32(d + 88) = 0x00010001;                            /* the monitor */
    RET(S_OK, 2);
}
static void put_mode(uint32_t m, uint32_t w, uint32_t h, uint32_t fmt) {   /* DXGI_MODE_DESC: 28 bytes */
    MEM32(m) = w, MEM32(m + 4) = h, MEM32(m + 8) = 60, MEM32(m + 12) = 1;
    MEM32(m + 16) = fmt, MEM32(m + 20) = 1, MEM32(m + 24) = 0;               /* progressive, unspecified scaling */
}
static void ou_GetDisplayModeList(void) {                 /* (this, format, flags, &n, modes) */
    uint32_t fmt = A32(1), pn = A32(3), modes = A32(4);
    if (!pn) RET(E_INVALIDARG, 5);
    if (!modes) { MEM32(pn) = NMODES; RET(S_OK, 5); }
    uint32_t n = MEM32(pn) < NMODES ? MEM32(pn) : NMODES;
    for (uint32_t i = 0; i < n; i++) put_mode(modes + 28 * i, k_modes[i][0], k_modes[i][1], fmt);
    MEM32(pn) = n;
    RET(n < NMODES ? 0x887A0003u : S_OK, 5);                /* DXGI_ERROR_MORE_DATA */
}
static void ou_FindClosestMatchingMode(void) {            /* (this, &want, &closest, device) */
    uint32_t want = A32(1), out = A32(2);
    uint32_t w = MEM32(want), h = MEM32(want + 4), best = NMODES - 1;
    for (uint32_t i = 0; i < NMODES; i++) if (k_modes[i][0] >= w && k_modes[i][1] >= h) { best = i; break; }
    put_mode(out, k_modes[best][0], k_modes[best][1], MEM32(want + 16) ? MEM32(want + 16) : 28);
    RET(S_OK, 4);
}
static void ou_WaitForVBlank(void) { RET(S_OK, 1); }
static void ou_GetParent(void) { RET(ffx_obj_query(g_adapter, A32(1), A32(2)), 3); }

static const win32hle_shim k_output_impl[] = {
    FFX_IUNKNOWN, FFX_PRIVDATA,
    { "GetParent",                ou_GetParent },
    { "GetDesc",                  ou_GetDesc },
    { "GetDisplayModeList",       ou_GetDisplayModeList },
    { "FindClosestMatchingMode",  ou_FindClosestMatchingMode },
    { "WaitForVBlank",            ou_WaitForVBlank },
    { 0, 0 }
};

/* ---------------------------------------------------------------- swap chain */
typedef struct {
    ffx_obj obj;
    uint8_t desc[60];                                      /* DXGI_SWAP_CHAIN_DESC */
    int fullscreen;
    ffx_texture *back;                                     /* buffer 0: the game draws into it, Present shows it */
    uint64_t frames;
} ffx_swapchain;

static void make_back(ffx_swapchain *s) {
    uint32_t d[11] = { 0 };
    memcpy(d, s->desc, 8);                                 /* Width, Height */
    if (!d[0] || !d[1]) d[0] = 1280, d[1] = 720;
    d[2] = 1, d[3] = 1, d[4] = ((uint32_t *)s->desc)[4], d[5] = 1, d[7] = 0;
    d[8] = 0x20 | 0x08;                                    /* render target, shader resource */
    if (s->back) ffx_obj_release(&s->back->obj);
    s->back = ffx_texture_new2d(d, 0);
    ((uint32_t *)s->desc)[0] = d[0], ((uint32_t *)s->desc)[1] = d[1];
}

static void sc_GetBuffer(void) {                          /* (this, i, riid, &surface) */
    ffx_swapchain *s = FFX_OBJ(ffx_swapchain, A32(0));
    if (A32(1) != 0) fprintf(stderr, "[dxgi] GetBuffer(%u): buffer 0 given\n", A32(1));
    RET(ffx_obj_query(&s->back->obj, A32(2), A32(3)), 4);
}
void ffx_movie_watch(void);   /* ffx_movie.c */
void ffx_tutorial_poll(void); /* ffx_tutorial.c */
void ffx_turbo_poll(void);    /* ffx_turbo.c */
void ffx_extra_present(void); /* ffx_extra.c */
void ffx_tweaks_poll(void);   /* ffx_tweaks.c */
void ffx_cheats_poll(void);   /* ffx_cheats.c */
void ffx_magicfix_poll(void); /* ffx_magicfix.c */
void ffx_map_poll(void);      /* ffx_map.c */
void ffx_hud_poll(void);      /* ffx_hud.c */
void ffx_continue_poll(void); /* ffx_continue.c */
void ffx_fastmath_poll(void);
void ffx_x87local_poll(void); /* ffx_fastmath.c */
void ffx_perf_frame(void);                                 /* ffx_perf.c */
void ffx_draw_trace_frame(void);                           /* d3d11_draw.c */
static void sc_Present(void) {                            /* (this, sync interval, flags) */
    ffx_swapchain *s = FFX_OBJ(ffx_swapchain, A32(0));
    if (A32(2) & 1) RET(S_OK, 3);                          /* DXGI_PRESENT_TEST: is the window visible */
    ffx_vk_present(s->back->img, s->back->w, s->back->h);
    ffx_extra_present(); ffx_draw_trace_frame(); ffx_perf_frame(); ffx_movie_watch(); ffx_tutorial_poll(); ffx_turbo_poll(); ffx_tweaks_poll(); ffx_cheats_poll(); ffx_magicfix_poll(); ffx_hud_poll(); ffx_map_poll(); ffx_continue_poll(); ffx_fastmath_poll(); ffx_x87local_poll();
    if (++s->frames == 1 || s->frames % 600 == 0) fprintf(stderr, "[dxgi] frame %llu\n", (unsigned long long)s->frames);
    hle_screen_pump();
    RET(S_OK, 3);
}
static void sc_ResizeBuffers(void) {                      /* (this, n, w, h, format, flags) */
    ffx_swapchain *s = FFX_OBJ(ffx_swapchain, A32(0));
    uint32_t *d = (uint32_t *)s->desc;
    if (A32(2)) d[0] = A32(2);
    if (A32(3)) d[1] = A32(3);
    if (A32(4)) d[4] = A32(4);
    if (A32(1)) d[10] = A32(1);
    fprintf(stderr, "[dxgi] ResizeBuffers %ux%u format %u\n", d[0], d[1], d[4]);
    ffx_vk_flush();
    make_back(s);
    RET(S_OK, 6);
}
static void sc_GetDesc(void) { ffx_swapchain *s = FFX_OBJ(ffx_swapchain, A32(0)); memcpy(APTR(1), s->desc, 60); RET(S_OK, 2); }
static void sc_GetFullscreenState(void) {                 /* (this, &full, &output) */
    ffx_swapchain *s = FFX_OBJ(ffx_swapchain, A32(0));
    if (A32(1)) MEM32(A32(1)) = (uint32_t)s->fullscreen;
    if (A32(2)) { MEM32(A32(2)) = s->fullscreen ? ffx_obj_guest(g_output, 0) : 0; if (s->fullscreen) ffx_obj_addref(g_output); }
    RET(S_OK, 3);
}
static void sc_SetFullscreenState(void) { FFX_OBJ(ffx_swapchain, A32(0))->fullscreen = (int)A32(1); RET(S_OK, 3); }
static void sc_GetContainingOutput(void) { ffx_obj_addref(g_output); if (A32(1)) MEM32(A32(1)) = ffx_obj_guest(g_output, 0); RET(S_OK, 2); }
static void sc_ResizeTarget(void) { RET(S_OK, 2); }
static void sc_GetParent(void) { RET(ffx_obj_query(g_factory, A32(1), A32(2)), 3); }
static void sc_GetDevice(void) { RET(ffx_obj_query(&ffx_d3d11_device()->obj, A32(1), A32(2)), 3); }

static const win32hle_shim k_swapchain_impl[] = {
    FFX_IUNKNOWN, FFX_PRIVDATA,
    { "GetParent",           sc_GetParent },
    { "GetDevice",           sc_GetDevice },
    { "GetDesc",             sc_GetDesc },
    { "GetFullscreenState",  sc_GetFullscreenState },
    { "SetFullscreenState",  sc_SetFullscreenState },
    { "GetContainingOutput", sc_GetContainingOutput },
    { "ResizeTarget",        sc_ResizeTarget },
    { "GetBuffer",           sc_GetBuffer },
    { "Present",             sc_Present },
    { "ResizeBuffers",       sc_ResizeBuffers },
    { 0, 0 }
};

uint32_t ffx_dxgi_swapchain_new(uint32_t desc) {
    if (!desc) return 0;
    ffx_dxgi_factory();
    ffx_swapchain *s = (ffx_swapchain *)ffx_obj_new("SwapChain", sizeof *s);
    memcpy(s->desc, hle_ptr(desc), 60);
    s->fullscreen = !MEM32(desc + 48);                     /* Windowed */
    static const unsigned char *const iids[] = { IID_IDXGISwapChain_b, IID_IDXGIDeviceSubObject_b, IID_IDXGIObject_b, 0 };
    ffx_obj_face(&s->obj, g_vt_swapchain, iids);
    if (ffx_vk_init()) hle_fatal("[dxgi] no Vulkan device for the swap chain");
    make_back(s);
    fprintf(stderr, "[dxgi] swap chain %ux%u format %u, %u buffers, windowed %u, swap effect %u, flags 0x%X\n",
            MEM32(desc), MEM32(desc + 4), MEM32(desc + 16), MEM32(desc + 40), MEM32(desc + 48), MEM32(desc + 52), MEM32(desc + 56));
    return ffx_obj_guest(&s->obj, 0);
}

/* ---------------------------------------------------------------- setup */
static void make_all(void) {
    if (g_factory) return;
    g_vt_factory = ffx_vtable("IDXGIFactory1", k_IDXGIFactory1, k_factory_impl);
    g_vt_adapter = ffx_vtable("IDXGIAdapter1", k_IDXGIAdapter1, k_adapter_impl);
    g_vt_output = ffx_vtable("IDXGIOutput", k_IDXGIOutput, k_output_impl);
    g_vt_swapchain = ffx_vtable("IDXGISwapChain", k_IDXGISwapChain, k_swapchain_impl);
    static const unsigned char *const fiids[] = { IID_IDXGIFactory1_b, IID_IDXGIFactory_b, IID_IDXGIObject_b, 0 };
    static const unsigned char *const aiids[] = { IID_IDXGIAdapter1_b, IID_IDXGIAdapter_b, IID_IDXGIObject_b, 0 };
    static const unsigned char *const oiids[] = { IID_IDXGIOutput_b, IID_IDXGIObject_b, 0 };
    g_factory = (ffx_obj *)ffx_obj_new("DXGIFactory", sizeof(ffx_obj));
    ffx_obj_face(g_factory, g_vt_factory, fiids);
    g_adapter = (ffx_obj *)ffx_obj_new("DXGIAdapter", sizeof(ffx_obj));
    ffx_obj_face(g_adapter, g_vt_adapter, aiids);
    g_output = (ffx_obj *)ffx_obj_new("DXGIOutput", sizeof(ffx_obj));
    ffx_obj_face(g_output, g_vt_output, oiids);
    g_factory->refs = g_adapter->refs = g_output->refs = 1u << 30;   /* never freed */
}
uint32_t ffx_dxgi_factory(void) { make_all(); return ffx_obj_guest(g_factory, 0); }
uint32_t ffx_dxgi_adapter(void) { make_all(); return ffx_obj_guest(g_adapter, 0); }

/* CreateDXGIFactory(1)(riid, &factory): not imported by FFX, but GetProcAddress may ask */
static void k_CreateDXGIFactory(void) { make_all(); RET(ffx_obj_query(g_factory, A32(0), A32(1)), 2); }

static const win32hle_shim g_dxgi[] = {
    { "CreateDXGIFactory",  k_CreateDXGIFactory },
    { "CreateDXGIFactory1", k_CreateDXGIFactory },
    { 0, 0 }
};
void ffx_dxgi_register(void) { win32hle_register(g_dxgi); }
