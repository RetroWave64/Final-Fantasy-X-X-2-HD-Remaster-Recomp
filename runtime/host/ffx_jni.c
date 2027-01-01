/* Calls from the app's Java side into the running game (Android only). */
#ifdef __ANDROID__
#include <jni.h>
#include <stddef.h>

extern volatile float g_ffx_fps;   /* d3d11/vk.c */

/* GameActivity's FPS readout: frames shown per second, 0 before the first */
JNIEXPORT jfloat JNICALL Java_com_ffxthor_game_GameActivity_nativeFps(JNIEnv *env, jclass cls) {
    (void)env, (void)cls;
    return g_ffx_fps;
}

extern volatile int ffx_turbo_shown;   /* ffx_turbo.c */

/* ... and whether Turbo is on and in effect (the readout's badge) */
JNIEXPORT jboolean JNICALL Java_com_ffxthor_game_GameActivity_nativeTurbo(JNIEnv *env, jclass cls) {
    (void)env, (void)cls;
    return ffx_turbo_shown ? JNI_TRUE : JNI_FALSE;
}

/* ... and the achievements earned since the game started: the k-th one's Steam name, or null */
int ffx_ach_new(int k, char *out, size_t cap);   /* ffx_steam.c */
JNIEXPORT jstring JNICALL Java_com_ffxthor_game_GameActivity_nativeEarned(JNIEnv *env, jclass cls, jint k) {
    (void)cls;
    char id[64];
    return ffx_ach_new(k, id, sizeof id) ? (*env)->NewStringUTF(env, id) : NULL;
}

extern volatile int ffx_skip_shown;    /* ffx_turbo.c */

/* ... and whether a scene is being skipped, to cover the picture */
JNIEXPORT jboolean JNICALL Java_com_ffxthor_game_GameActivity_nativeSkipping(JNIEnv *env, jclass cls) {
    (void)env, (void)cls;
    return ffx_skip_shown ? JNI_TRUE : JNI_FALSE;
}

/* ... how hard the game wants the device to vibrate, as low motor << 16 | high motor: GameActivity looks often and
 * does it, as the built-in controllers have no motor SDL knows. Without an app that looks, 0: SDL's way is used. */
static volatile int g_rumble, g_rumble_on;
int ffx_rumble(int low, int high) { g_rumble = (int)((unsigned)low << 16 | (unsigned)high); return g_rumble_on; }
JNIEXPORT jint JNICALL Java_com_ffxthor_game_GameActivity_nativeRumble(JNIEnv *env, jclass cls) {
    (void)env, (void)cls;
    g_rumble_on = 1;
    return g_rumble;
}

/* BattlePanel's Cheats page: 0..7 as in ffx_cheats.c, 8 Turbo, 9 its speed, 10 random battles, 11 Shared AP */
int ffx_cheat_get(int k);
void ffx_cheat_set(int k, int v);
int ffx_turbo_get(void), ffx_turbo_speed(void), ffx_encounters_get(void), ffx_shared_ap_get(void);
void ffx_turbo_set(int on, int speed), ffx_encounters_set(int r), ffx_shared_ap_set(int on);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeCheat(JNIEnv *env, jclass cls, jint k) {
    (void)env, (void)cls;
    return k < 8 ? ffx_cheat_get(k) : k == 8 ? ffx_turbo_get() : k == 9 ? ffx_turbo_speed() : k == 10 ? ffx_encounters_get() : ffx_shared_ap_get();
}
JNIEXPORT void JNICALL Java_com_ffxthor_game_BattlePanel_nativeSetCheat(JNIEnv *env, jclass cls, jint k, jint v) {
    (void)env, (void)cls;
    if (k < 8) ffx_cheat_set(k, v);
    else if (k == 8) ffx_turbo_set(v, 0);
    else if (k == 9) ffx_turbo_set(ffx_turbo_get(), v);
    else if (k == 10) ffx_encounters_set(v);
    else ffx_shared_ap_set(v);
}
size_t ffx_hud_snapshot(char *buf, size_t cap);          /* ffx_hud.c */
int ffx_hud_item_name(int id, char *out, size_t cap);

/* BattlePanel (the bottom screen): the battle as one JSON line, or null */
JNIEXPORT jstring JNICALL Java_com_ffxthor_game_BattlePanel_nativeSnapshot(JNIEnv *env, jclass cls) {
    (void)cls;
    static char buf[16384];   /* the UI thread's only */
    return ffx_hud_snapshot(buf, sizeof buf) ? (*env)->NewStringUTF(env, buf) : NULL;
}

/* ... whether anything changed since, and the ATB gauges (11 of them) */
int ffx_hud_pulse(int *gauge);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativePulse(JNIEnv *env, jclass cls, jintArray gauges) {
    (void)cls;
    int g[11];
    int h = ffx_hud_pulse(g);
    (*env)->SetIntArrayRegion(env, gauges, 0, 11, (const jint *)g);
    return h;
}

/* ... whose abilities it shows, of FFX-2's */
void ffx_hud_x2_look(int who, int job);
JNIEXPORT void JNICALL Java_com_ffxthor_game_BattlePanel_nativeX2Look(JNIEnv *env, jclass cls, jint who, jint job) {
    (void)env, (void)cls;
    ffx_hud_x2_look(who, job);
}

/* ... and the ability to learn next, chosen on the panel */
int ffx_hud_x2_learn(int who, int job, int id);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeX2Learn(JNIEnv *env, jclass cls, jint who, jint job, jint id) {
    (void)env, (void)cls;
    return ffx_hud_x2_learn(who, job, id);
}

/* ... and what is on the garment grids */
int ffx_hud_x2_grids(unsigned char *out, int n);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeX2Grids(JNIEnv *env, jclass cls, jbyteArray out) {
    (void)cls;
    unsigned char b[64 * 16 + 3 * 64];
    if ((*env)->GetArrayLength(env, out) != (jsize)sizeof b || !ffx_hud_x2_grids(b, sizeof b)) return 0;
    (*env)->SetByteArrayRegion(env, out, 0, sizeof b, (const jbyte *)b);
    return 1;
}

/* ... a dressphere change asked for by touch, and how it goes (ffx_change.c) */
int ffx_change_ask(int who, int grid, int from, int to, int job, int dir, int kind);
int ffx_change_state(void);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeX2Change(JNIEnv *env, jclass cls, jint who, jint grid, jint from, jint to, jint job, jint dir, jint kind) {
    (void)env, (void)cls;
    return ffx_change_ask(who, grid, from, to, job, dir, kind);
}
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeX2Changing(JNIEnv *env, jclass cls) {
    (void)env, (void)cls;
    return ffx_change_state();
}

/* ... and FFX-2's story points */
int ffx_hud_x2_story(const int *id, unsigned char *got, int n);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeStory(JNIEnv *env, jclass cls, jintArray ids, jbyteArray got) {
    (void)cls;
    int id[600];
    unsigned char g[600] = { 0 };
    jsize n = (*env)->GetArrayLength(env, ids);
    if (n > 600 || (*env)->GetArrayLength(env, got) < n) return 0;
    (*env)->GetIntArrayRegion(env, ids, 0, n, (jint *)id);
    int r = ffx_hud_x2_story(id, g, n);
    (*env)->SetByteArrayRegion(env, got, 0, n, (const jbyte *)g);
    return r;
}

/* ... FFX's mini-map (ffx_map.c): what moves, with the area's name; and its paths */
int ffx_map_live(float *out, int cap, uint8_t *fog, char *name, size_t ncap);
int ffx_map_mesh(float *out, int cap);
JNIEXPORT jstring JNICALL Java_com_ffxthor_game_BattlePanel_nativeMap(JNIEnv *env, jclass cls, jfloatArray live, jbyteArray fog) {
    (void)cls;
    float f[400];
    uint8_t g[512];
    char name[64];
    int n = ffx_map_live(f, 400, g, name, sizeof name);
    if (n > (*env)->GetArrayLength(env, live)) n = (*env)->GetArrayLength(env, live);
    (*env)->SetFloatArrayRegion(env, live, 0, n, f);
    if (f[6] != 0) (*env)->SetByteArrayRegion(env, fog, 0, 512, (const jbyte *)g);
    return (*env)->NewStringUTF(env, name);
}
int ffx_map_chests(float *out, int cap);
JNIEXPORT jint JNICALL Java_com_ffxthor_game_BattlePanel_nativeMapChests(JNIEnv *env, jclass cls, jfloatArray out) {
    (void)cls;
    float f[320];
    int len = (*env)->GetArrayLength(env, out), n = ffx_map_chests(f, len < 320 ? len : 320);
    (*env)->SetFloatArrayRegion(env, out, 0, n * 10, f);
    return n;
}
JNIEXPORT jfloatArray JNICALL Java_com_ffxthor_game_BattlePanel_nativeMapMesh(JNIEnv *env, jclass cls) {
    (void)cls;
    static float t[48000];   /* the UI thread's only */
    int n = ffx_map_mesh(t, 48000);
    jfloatArray a = (*env)->NewFloatArray(env, n);
    if (a) (*env)->SetFloatArrayRegion(env, a, 0, n, t);
    return a;
}

/* ... and an item's name, or null */
JNIEXPORT jstring JNICALL Java_com_ffxthor_game_BattlePanel_nativeItemName(JNIEnv *env, jclass cls, jint id) {
    (void)cls;
    char name[64];
    return ffx_hud_item_name(id, name, sizeof name) ? (*env)->NewStringUTF(env, name) : NULL;
}
#endif
