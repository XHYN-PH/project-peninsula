/*
 * android_main.c - SDL3 entry on Android. SDLActivity calls SDL_main on its SDLThread with the
 * arguments ForestActivity.getArguments() returns: <game dir> <user dir>.
 *
 * The game runs on its own thread (the recompiled code wants a big stack); this thread owns the
 * SDL window: it hands the ANativeWindow to DXVK (gfx/dxvk/hp_wsi.cpp), turns touch and keys into
 * Win32 window messages for the game's window (runtime/src/user32.c) and pauses presentation
 * while the app is in the background.
 *
 * Debug switches come from the system property debug.tf.env (or debug.hp.env).
 */
#define _GNU_SOURCE
#include "w64.h"
#include <SDL3/SDL.h>
#include <android/log.h>
#include <android/native_window.h>
#include <dirent.h>
#include <malloc.h>
#include <pthread.h>
#include <signal.h>
#include <sys/stat.h>
#include <sys/system_properties.h>
#include <time.h>
#include <unistd.h>
#include <vulkan/vulkan.h>

int hp_dxvk_load_backend(const char *ver, const char *userdir, void *vk_gipa);
const char *hp_dxvk_backend_name(void);
void *hp_wsi_set_window(ANativeWindow *window);
int hp_wsi_has_window(void);
void hp_wsi_set_screen(uint32_t w, uint32_t h);
void hp_wsi_set_hz(uint32_t hz);
void hp_wsi_pause(int paused, int wait_ms);
void hp_dxvk_save_pipeline_cache(void) __attribute__((weak));
void hp_vk_set_driver_config(const char *hook_lib_dir, const char *driver_dir,
                             const char *driver_lib, const char *mode, int turbo);
const char *hp_vk_active_driver_info(void);
PFN_vkGetInstanceProcAddr hp_vk_get_instance_proc_addr(void);
void w64_user32_set_screen(int w, int h);
void w64_user32_set_hz(int hz);
void w64_user32_post_input(uint32_t msg, uint64_t wp, uint64_t lp);
void w64_user32_key_state(int vk, int down);
void w64_user32_mouse_pos(int x, int y);
void w64_user32_mouse_delta(int dx, int dy);
void w64_user32_mouse_btn(int btn, int down);
void w64_user32_mouse_wheel(int wheel);
void w64_user32_raw_mouse(int dx, int dy, uint16_t buttons, int16_t wheel);
void w64_user32_key(int vk, int down);
void w64_user32_hold_frames(int n);
unsigned long hp_present_count(void);
void w64_xinput_set(int idx, int connected, uint16_t buttons, uint8_t lt, uint8_t rt,
                    int16_t lx, int16_t ly, int16_t rx, int16_t ry);

static void heap_trim(void)
{
#ifdef M_PURGE
    mallopt(M_PURGE, 0);
#endif
}

static uint64_t mono_ms(void)
{
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return (uint64_t)t.tv_sec * 1000ull + (uint64_t)t.tv_nsec / 1000000ull;
}

static void mkdirs(const char *path)
{
    char buf[1400];
    snprintf(buf, sizeof buf, "%s", path);
    for (char *p = buf + 1; *p; p++) {
        if (*p == '/') { *p = '\0'; mkdir(buf, 0777); *p = '/'; }
    }
    mkdir(buf, 0777);
}

void w64_shutdown(int code)
{
    w64_log("[android] exit %d", code);
    _exit(code);
}

static void apply_env_prop(const char *prop)
{
    char v[PROP_VALUE_MAX] = "";
    __system_property_get(prop, v);
    if (!v[0]) return;
    char *save = NULL;
    for (char *t = strtok_r(v, ";", &save); t; t = strtok_r(NULL, ";", &save)) {
        char *eq = strchr(t, '=');
        if (!eq) continue;
        *eq = 0;
        setenv(t, eq + 1, 1);
        __android_log_print(ANDROID_LOG_INFO, "theforest", "env %s=%s", t, eq + 1);
    }
}

static void env_from_property(void)
{
    apply_env_prop("debug.hp.env");
    apply_env_prop("debug.tf.env");
}

static int g_rc = -1;
static void *game_thread(void *arg)
{
    (void)arg;
    if (w64_load(w64_gamedir)) { w64_log("[android] cannot load the game from %s", w64_gamedir); g_rc = 2; return NULL; }
    g_rc = w64_run_entry();
    w64_log("[android] game returned %d", g_rc);
    w64_shutdown(g_rc);
    return NULL;
}

static SDL_Window *g_win;

static void attach_surface(void)
{
    ANativeWindow *nw = SDL_GetPointerProperty(SDL_GetWindowProperties(g_win), SDL_PROP_WINDOW_ANDROID_WINDOW_POINTER, NULL);
    hp_wsi_set_window(nw);
    w64_log("[android] surface %p", (void *)nw);
}

#define WM_ACTIVATEAPP 0x001C

static SDL_AudioStream *g_astream;
static int g_ach = 2;
static pthread_mutex_t g_audio_mu = PTHREAD_MUTEX_INITIALIZER;

extern volatile int g_w64_paused;

static bool SDLCALL app_lifecycle_watch(void *userdata, SDL_Event *e)
{
    (void)userdata;
    if (e->type == SDL_EVENT_WILL_ENTER_BACKGROUND) {
        g_w64_paused = 1;
        if (g_astream) {
            SDL_PauseAudioStreamDevice(g_astream);
            SDL_ClearAudioStream(g_astream);
        }
        w64_user32_post_input(WM_ACTIVATEAPP, 0, 0);
        hp_wsi_pause(1, 2000);
        hp_wsi_set_window(NULL);
        if (hp_dxvk_save_pipeline_cache) hp_dxvk_save_pipeline_cache();
        heap_trim();
        w64_log("[android] paused (surface detached)");
    } else if (e->type == SDL_EVENT_DID_ENTER_FOREGROUND) {
        g_w64_paused = 0;
        attach_surface();
        hp_wsi_pause(0, 0);
        if (g_astream) SDL_ResumeAudioStreamDevice(g_astream);
        w64_user32_post_input(WM_ACTIVATEAPP, 1, 0);
    }
    return true;
}

/* ---- audio: WASAPI emulation (runtime/src/wasapi.c) plays through a single shared SDL audio stream ---- */
int w64_audio_sink_open(int rate, int channels)
{
    pthread_mutex_lock(&g_audio_mu);
    if (g_astream) {
        pthread_mutex_unlock(&g_audio_mu);
        return 0;
    }
    /* Disable AAudio ultra-low-latency (2-4 ms callbacks) so 3D rendering / GC / worker bursts
     * never cause AAudio hardware underruns, and align device period with FMOD's 1024-frame mix. */
    SDL_SetHint(SDL_HINT_ANDROID_LOW_LATENCY_AUDIO, "0");
    SDL_SetHint(SDL_HINT_AUDIO_DEVICE_SAMPLE_FRAMES, "1024");
    SDL_AudioSpec spec = { SDL_AUDIO_F32, channels, rate };
    g_astream = SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, &spec, NULL, NULL);
    if (!g_astream) {
        w64_log("[android] audio: %s", SDL_GetError());
        pthread_mutex_unlock(&g_audio_mu);
        return -1;
    }
    g_ach = channels;
    SDL_AudioSpec dev_spec = { 0 };
    int dev_frames = 0;
    SDL_AudioDeviceID dev_id = SDL_GetAudioStreamDevice(g_astream);
    if (dev_id) SDL_GetAudioDeviceFormat(dev_id, &dev_spec, &dev_frames);
    w64_log("[android] audio opened: driver=%s dev=%dHz %dch frames=%d (req=%dHz %dch)",
            SDL_GetCurrentAudioDriver() ? SDL_GetCurrentAudioDriver() : "?",
            dev_spec.freq, dev_spec.channels, dev_frames, rate, channels);
    SDL_ResumeAudioStreamDevice(g_astream);
    pthread_mutex_unlock(&g_audio_mu);
    return 0;
}
void w64_audio_sink_write(const float *frames, int n) { if (g_astream) SDL_PutAudioStreamData(g_astream, frames, n * g_ach * (int)sizeof(float)); }
int w64_audio_sink_queued(void) { return g_astream ? SDL_GetAudioStreamQueued(g_astream) / (g_ach * (int)sizeof(float)) : 0; }

/* ---- gamepads -> XInput pad 0 (+ virtual menu cursor on Title Screen & Menus) ---- */
#define MAX_HW_PADS 8
static SDL_Gamepad *g_pads[MAX_HW_PADS];
static struct { uint16_t buttons; uint8_t lt, rt; int16_t lx, ly, rx, ry; } g_hw, g_vpad;
static pthread_mutex_t g_pad_mu = PTHREAD_MUTEX_INITIALIZER;
static int g_sw, g_sh;
static int g_vcursor_vis;
static float g_vcx, g_vcy;
static int g_in_gameplay;
static uint64_t g_hidden_since_ns;

void w64_user32_click(int x, int y);
void w64_user32_get_mouse_pos(int *x, int *y);
int w64_user32_cursor_shown(void);

static void *tap_thread(void *arg)
{
    intptr_t v = (intptr_t)arg;
    w64_user32_click((int)(v >> 16), (int)(v & 0xFFFF));
    return NULL;
}
static void spawn_click(int x, int y)
{
    pthread_t th;
    intptr_t v = ((intptr_t)(x & 0xFFFF) << 16) | ((intptr_t)(y & 0xFFFF));
    if (pthread_create(&th, NULL, tap_thread, (void *)v) == 0) pthread_detach(th);
}
static int16_t deadzone(int16_t v)
{
    return (v > -2500 && v < 2500) ? 0 : v;
}
static void pad_publish(void)
{
    pthread_mutex_lock(&g_pad_mu);
    #define PICK(f) (g_vpad.f ? g_vpad.f : g_hw.f)
    w64_xinput_set(0, 1, g_hw.buttons | g_vpad.buttons, g_hw.lt > g_vpad.lt ? g_hw.lt : g_vpad.lt, g_hw.rt > g_vpad.rt ? g_hw.rt : g_vpad.rt,
                   PICK(lx), PICK(ly), PICK(rx), PICK(ry));
    #undef PICK
    pthread_mutex_unlock(&g_pad_mu);
}
static uint16_t xbutton(int b)
{
    switch (b) {
    case SDL_GAMEPAD_BUTTON_SOUTH: return 0x1000; case SDL_GAMEPAD_BUTTON_EAST: return 0x2000;
    case SDL_GAMEPAD_BUTTON_WEST: return 0x4000; case SDL_GAMEPAD_BUTTON_NORTH: return 0x8000;
    case SDL_GAMEPAD_BUTTON_BACK: return 0x20; case SDL_GAMEPAD_BUTTON_START: return 0x10;
    case SDL_GAMEPAD_BUTTON_LEFT_STICK: return 0x40; case SDL_GAMEPAD_BUTTON_RIGHT_STICK: return 0x80;
    case SDL_GAMEPAD_BUTTON_LEFT_SHOULDER: return 0x100; case SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER: return 0x200;
    case SDL_GAMEPAD_BUTTON_DPAD_UP: return 0x1; case SDL_GAMEPAD_BUTTON_DPAD_DOWN: return 0x2;
    case SDL_GAMEPAD_BUTTON_DPAD_LEFT: return 0x4; case SDL_GAMEPAD_BUTTON_DPAD_RIGHT: return 0x8;
    }
    return 0;
}
static int16_t inv(int16_t v) { return v == -32768 ? 32767 : (int16_t)-v; }
static int g_pad_log_cnt;
static int g_java_hwpad_active;
static uint16_t g_prev_hw_buttons;
static void vcursor_init_pos(void)
{
    if (!g_vcursor_vis && g_sw > 0 && g_sh > 0) {
        int mx = 0, my = 0;
        w64_user32_get_mouse_pos(&mx, &my);
        if (mx <= 2 && my <= 2) {
            /* Default right on SINGLE PLAYER for instant handheld navigation */
            g_vcx = g_sw * 0.16f;
            g_vcy = g_sh * 0.45f;
        } else {
            g_vcx = (float)mx;
            g_vcy = (float)my;
        }
        g_vcursor_vis = 1;
        int ix = (int)g_vcx, iy = (int)g_vcy;
        w64_user32_mouse_pos(ix, iy);
        w64_user32_post_input(0x0200, 0, (uint64_t)(uint16_t)ix | ((uint64_t)(uint16_t)iy << 16));
    }
}
static void vcursor_tick(float dt)
{
    int shown = w64_user32_cursor_shown();
    uint64_t now = w64_now_ns();
    if (!shown) {
        g_vcursor_vis = 0;
        if (!g_hidden_since_ns) g_hidden_since_ns = now;
        else if (now - g_hidden_since_ns > 1500000000ull) g_in_gameplay = 1;
        return;
    }
    g_hidden_since_ns = 0;
    if (g_sw <= 0 || g_sh <= 0) return;

    /* In any menu (Title Screen, Options, Pause): Right Stick moves an optional visible mouse cursor
     * (useful for Options sliders & Title Screen) without interfering with native Left-Stick / D-Pad / A
     * XInput navigation! Moving Left Stick or pressing D-Pad hides the virtual cursor so native XInput A works. */
    pthread_mutex_lock(&g_pad_mu);
    int16_t rx = g_hw.rx, ry = g_hw.ry, lx = g_hw.lx, ly = g_hw.ly;
    uint16_t btns = g_hw.buttons;
    pthread_mutex_unlock(&g_pad_mu);

    float dx = 0.0f, dy = 0.0f;
    if (rx || ry) {
        dx = (float)rx / 32767.0f;
        dy = -(float)ry / 32767.0f;
    } else {
        if (lx || ly || (btns & 0x0Fu)) g_vcursor_vis = 0;
        return;
    }
    vcursor_init_pos();
    float speed = (float)g_sw * 0.55f;
    g_vcx += dx * speed * dt;
    g_vcy += dy * speed * dt;
    if (g_vcx < 0.0f) g_vcx = 0.0f;
    if (g_vcx > (float)(g_sw - 1)) g_vcx = (float)(g_sw - 1);
    if (g_vcy < 0.0f) g_vcy = 0.0f;
    if (g_vcy > (float)(g_sh - 1)) g_vcy = (float)(g_sh - 1);
    int ix = (int)g_vcx, iy = (int)g_vcy;
    w64_user32_mouse_pos(ix, iy);
    w64_user32_raw_mouse(dx > 0.0f ? 1 : (dx < 0.0f ? -1 : 0), dy > 0.0f ? 1 : (dy < 0.0f ? -1 : 0), 0, 0);
    w64_user32_post_input(0x0200, 0, (uint64_t)(uint16_t)ix | ((uint64_t)(uint16_t)iy << 16));
}
static void gamepad_event(const SDL_Event *e)
{
    if (g_java_hwpad_active) return;
    switch (e->type) {
    case SDL_EVENT_GAMEPAD_ADDED: {
        SDL_Gamepad *p = SDL_OpenGamepad(e->gdevice.which);
        if (p) {
            int stored = 0;
            for (int i = 0; i < MAX_HW_PADS; i++) {
                if (!g_pads[i]) { g_pads[i] = p; stored = 1; break; }
            }
            w64_log("[android] gamepad %s (id=%u%s)", SDL_GetGamepadName(p) ? SDL_GetGamepadName(p) : "?",
                    (unsigned)e->gdevice.which, stored ? "" : ", pool full");
            if (!stored) SDL_CloseGamepad(p);
        }
        break;
    }
    case SDL_EVENT_GAMEPAD_REMOVED:
        for (int i = 0; i < MAX_HW_PADS; i++) {
            if (g_pads[i] && SDL_GetGamepadID(g_pads[i]) == e->gdevice.which) {
                SDL_CloseGamepad(g_pads[i]);
                g_pads[i] = NULL;
                pthread_mutex_lock(&g_pad_mu);
                memset(&g_hw, 0, sizeof g_hw);
                pthread_mutex_unlock(&g_pad_mu);
                break;
            }
        }
        break;
    case SDL_EVENT_GAMEPAD_BUTTON_DOWN: case SDL_EVENT_GAMEPAD_BUTTON_UP: {
        uint16_t m = xbutton(e->gbutton.button);
        if (g_pad_log_cnt < 10 && e->gbutton.down) {
            g_pad_log_cnt++;
            w64_log("[android] sdl-pad btn=%d mask=%#x cursor=%d in_game=%d vcur=%d",
                    (int)e->gbutton.button, (unsigned)m, w64_user32_cursor_shown(), g_in_gameplay, g_vcursor_vis);
        }
        if (w64_user32_cursor_shown() && g_vcursor_vis && e->gbutton.button == SDL_GAMEPAD_BUTTON_SOUTH) {
            if (e->gbutton.down) spawn_click((int)g_vcx, (int)g_vcy);
            return;
        }
        pthread_mutex_lock(&g_pad_mu);
        if (e->gbutton.down) g_hw.buttons |= m; else g_hw.buttons &= (uint16_t)~m;
        pthread_mutex_unlock(&g_pad_mu);
        break;
    }
    case SDL_EVENT_GAMEPAD_AXIS_MOTION: {
        int16_t v = e->gaxis.value;
        pthread_mutex_lock(&g_pad_mu);
        switch (e->gaxis.axis) {
        case SDL_GAMEPAD_AXIS_LEFTX: g_hw.lx = deadzone(v); break;
        case SDL_GAMEPAD_AXIS_LEFTY: g_hw.ly = deadzone(inv(v)); break;
        case SDL_GAMEPAD_AXIS_RIGHTX: g_hw.rx = deadzone(v); break;
        case SDL_GAMEPAD_AXIS_RIGHTY: g_hw.ry = deadzone(inv(v)); break;
        case SDL_GAMEPAD_AXIS_LEFT_TRIGGER: g_hw.lt = (uint8_t)(v > 1000 ? v >> 7 : 0); break;
        case SDL_GAMEPAD_AXIS_RIGHT_TRIGGER: g_hw.rt = (uint8_t)(v > 1000 ? v >> 7 : 0); break;
        }
        pthread_mutex_unlock(&g_pad_mu);
        break;
    }
    default: return;
    }
    pad_publish();
}

/* ---- on-screen pad (PadView.java) & direct Android hardware gamepad (ForestActivity.java) ---- */
#include <jni.h>

/* ---- Dual-mode rumble (bit 0 = hardware gamepad, bit 1 = phone haptics) + mouse sens ---- */
static JavaVM *g_jvm = NULL;
static jclass g_act_cls = NULL;
static jmethodID g_rumble_mid = NULL;
static int g_rumble_mode = 3;
static float g_mouse_sens = 1.0f;
static pthread_mutex_t g_rumble_mu = PTHREAD_MUTEX_INITIALIZER;
static uint16_t g_last_rl = 0, g_last_rr = 0;
static uint64_t g_last_rumble_ms = 0, g_last_phone_ms = 0;

static void phone_rumble_jni(uint16_t left, uint16_t right)
{
    JavaVM *jvm = __atomic_load_n(&g_jvm, __ATOMIC_ACQUIRE);
    jclass cls = __atomic_load_n(&g_act_cls, __ATOMIC_ACQUIRE);
    jmethodID mid = __atomic_load_n(&g_rumble_mid, __ATOMIC_ACQUIRE);
    if (!jvm || !cls || !mid) return;
    JNIEnv *env = NULL;
    int attached = 0;
    jint st = (*jvm)->GetEnv(jvm, (void **)&env, JNI_VERSION_1_6);
    if (st == JNI_EDETACHED) {
        if ((*jvm)->AttachCurrentThread(jvm, &env, NULL) != JNI_OK || !env) return;
        attached = 1;
    } else if (st != JNI_OK || !env) {
        return;
    }
    (*env)->CallStaticVoidMethod(env, cls, mid, (jint)left, (jint)right);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (attached) (*jvm)->DetachCurrentThread(jvm);
}

void w64_rumble_set(uint16_t left, uint16_t right)
{
    int mode = __atomic_load_n(&g_rumble_mode, __ATOMIC_RELAXED);
    if (mode == 0) { left = 0; right = 0; }
    uint64_t now = mono_ms();
    pthread_mutex_lock(&g_rumble_mu);
    int changed = (left != g_last_rl || right != g_last_rr);
    int keepalive = ((left || right) && (now - g_last_rumble_ms >= 220));
    if (!changed && !keepalive) {
        pthread_mutex_unlock(&g_rumble_mu);
        return;
    }
    g_last_rl = left;
    g_last_rr = right;
    g_last_rumble_ms = now;
    int do_phone = (mode & 2) && (left == 0 && right == 0 ? 1 : (now - g_last_phone_ms >= 40));
    if (do_phone) g_last_phone_ms = now;
    pthread_mutex_unlock(&g_rumble_mu);

    if (mode & 1) {
        pthread_mutex_lock(&g_pad_mu);
        for (int i = 0; i < MAX_HW_PADS; i++) {
            if (g_pads[i]) SDL_RumbleGamepad(g_pads[i], left, right, (left || right) ? 600 : 0);
        }
        pthread_mutex_unlock(&g_pad_mu);
    }
    if (do_phone) {
        phone_rumble_jni(left, right);
    }
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeBindHost(JNIEnv *env, jclass cls)
{
    JavaVM *jvm = NULL;
    if ((*env)->GetJavaVM(env, &jvm) == JNI_OK && jvm) {
        jclass gcls = (jclass)(*env)->NewGlobalRef(env, cls);
        jmethodID mid = gcls ? (*env)->GetStaticMethodID(env, gcls, "onNativeRumble", "(II)V") : NULL;
        if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); mid = NULL; }
        __atomic_store_n(&g_act_cls, gcls, __ATOMIC_RELEASE);
        __atomic_store_n(&g_rumble_mid, mid, __ATOMIC_RELEASE);
        __atomic_store_n(&g_jvm, jvm, __ATOMIC_RELEASE);
    }
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetRumbleMode(JNIEnv *env, jclass cls, jint mode)
{
    (void)env; (void)cls;
    int m = (int)mode;
    if (m < 0 || m > 3) m = 3;
    __atomic_store_n(&g_rumble_mode, m, __ATOMIC_RELAXED);
    if (!(m & 1)) {
        pthread_mutex_lock(&g_pad_mu);
        for (int i = 0; i < MAX_HW_PADS; i++) {
            if (g_pads[i]) SDL_RumbleGamepad(g_pads[i], 0, 0, 0);
        }
        pthread_mutex_unlock(&g_pad_mu);
    }
    if (!(m & 2)) phone_rumble_jni(0, 0);
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetMouseSens(JNIEnv *env, jclass cls, jfloat sens)
{
    (void)env; (void)cls;
    if (sens < 0.2f) sens = 0.2f;
    if (sens > 4.0f) sens = 4.0f;
    g_mouse_sens = sens;
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetCasSharpen(JNIEnv *env, jclass cls, jfloat strength)
{
    (void)env; (void)cls;
    extern void hp_dxvk_set_cas(float s);
    if (strength < 0.0f) strength = 0.0f;
    if (strength > 1.0f) strength = 1.0f;
    hp_dxvk_set_cas(strength);
}

JNIEXPORT jint JNICALL Java_ch_plum_theforest_ForestActivity_nativeGetFpsTenths(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    static unsigned long s_prev_n = 0;
    static uint64_t s_prev_ms = 0;
    static int s_fps10 = 0;
    unsigned long n = hp_present_count();
    uint64_t now = mono_ms();
    if (s_prev_ms == 0) { s_prev_n = n; s_prev_ms = now; return 0; }
    uint64_t dt = now - s_prev_ms;
    if (dt >= 400) {
        unsigned long dn = (n >= s_prev_n) ? (n - s_prev_n) : 0;
        s_fps10 = (int)((dn * 10000ull + dt / 2) / dt);
        s_prev_n = n;
        s_prev_ms = now;
    }
    return (jint)s_fps10;
}

JNIEXPORT jstring JNICALL Java_ch_plum_theforest_ForestActivity_nativeGetDxvkName(JNIEnv *env, jclass cls)
{
    (void)cls;
    return (*env)->NewStringUTF(env, hp_dxvk_backend_name());
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeKey(JNIEnv *env, jclass cls, jint vk, jboolean down)
{
    (void)env; (void)cls;
    if (vk) w64_user32_key((int)vk, down ? 1 : 0);
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeMouseMove(JNIEnv *env, jclass cls, jfloat x, jfloat y, jboolean relative)
{
    (void)env; (void)cls;
    if (relative) {
        float s = g_mouse_sens;
        float sx = x * s, sy = y * s;
        int dx = (int)(sx + (sx >= 0 ? 0.5f : -0.5f));
        int dy = (int)(sy + (sy >= 0 ? 0.5f : -0.5f));
        if (dx || dy) w64_user32_mouse_delta(dx, dy);
    } else {
        int px = (int)(x * (float)(g_sw > 0 ? g_sw : 1280));
        int py = (int)(y * (float)(g_sh > 0 ? g_sh : 720));
        w64_user32_mouse_pos(px, py);
        uint64_t lp = ((uint64_t)(uint16_t)px) | ((uint64_t)(uint16_t)py << 16);
        w64_user32_post_input(0x0200 /* WM_MOUSEMOVE */, 0, lp);
    }
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeMouseButton(JNIEnv *env, jclass cls, jint btn, jboolean down)
{
    (void)env; (void)cls;
    w64_user32_mouse_btn((int)btn, down ? 1 : 0);
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeMouseWheel(JNIEnv *env, jclass cls, jint wheel)
{
    (void)env; (void)cls;
    w64_user32_mouse_wheel((int)wheel);
}

JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetHwPad(JNIEnv *env, jclass cls, jint buttons, jint lt, jint rt,
                                                                            jint lx, jint ly, jint rx, jint ry)
{
    (void)env; (void)cls;
    g_java_hwpad_active = 1;
    uint16_t b = (uint16_t)buttons;
    uint16_t newly_pressed = (uint16_t)(b & ~g_prev_hw_buttons);
    g_prev_hw_buttons = b;
    int shown = w64_user32_cursor_shown();
    if (g_pad_log_cnt < 15 && (newly_pressed || (g_pad_log_cnt < 3 && (lx || ly || rx || ry || lt || rt)))) {
        g_pad_log_cnt++;
        w64_log("[android] hwpad btn=%#x lt=%d rt=%d L=(%d,%d) R=(%d,%d) cur=%d vcur=%d",
                (unsigned)b, (int)lt, (int)rt, (int)lx, (int)ly, (int)rx, (int)ry, shown, g_vcursor_vis);
    }
    if (shown && g_vcursor_vis && (b & 0x1000u)) {
        if (newly_pressed & 0x1000u) spawn_click((int)g_vcx, (int)g_vcy);
        b &= (uint16_t)~0x1000u;
    }
    pthread_mutex_lock(&g_pad_mu);
    g_hw.buttons = b; g_hw.lt = (uint8_t)lt; g_hw.rt = (uint8_t)rt;
    g_hw.lx = (int16_t)lx; g_hw.ly = (int16_t)ly; g_hw.rx = (int16_t)rx; g_hw.ry = (int16_t)ry;
    pthread_mutex_unlock(&g_pad_mu);
    pad_publish();
}
JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetPad(JNIEnv *env, jclass cls, jint buttons, jint lt, jint rt,
                                                                          jint lx, jint ly, jint rx, jint ry)
{
    (void)env; (void)cls;
    pthread_mutex_lock(&g_pad_mu);
    g_vpad.buttons = (uint16_t)buttons; g_vpad.lt = (uint8_t)lt; g_vpad.rt = (uint8_t)rt;
    g_vpad.lx = (int16_t)lx; g_vpad.ly = (int16_t)ly; g_vpad.rx = (int16_t)rx; g_vpad.ry = (int16_t)ry;
    pthread_mutex_unlock(&g_pad_mu);
    pad_publish();
}
JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeLook(JNIEnv *env, jclass cls, jfloat dx, jfloat dy)
{
    (void)env; (void)cls;
    static float rx, ry;
    float s = g_mouse_sens;
    rx += dx * (float)g_sw * s; ry += dy * (float)g_sh * s;
    int ix = (int)rx, iy = (int)ry;
    rx -= (float)ix; ry -= (float)iy;
    if (ix || iy) w64_user32_raw_mouse(ix, iy, 0, 0);
}
JNIEXPORT jboolean JNICALL Java_ch_plum_theforest_ForestActivity_nativeCursorShown(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    return w64_user32_cursor_shown() ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jfloat JNICALL Java_ch_plum_theforest_ForestActivity_nativeVCursorX(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    return (g_vcursor_vis && g_sw > 0) ? (g_vcx / (float)g_sw) : -1.0f;
}
JNIEXPORT jfloat JNICALL Java_ch_plum_theforest_ForestActivity_nativeVCursorY(JNIEnv *env, jclass cls)
{
    (void)env; (void)cls;
    return (g_vcursor_vis && g_sh > 0) ? (g_vcy / (float)g_sh) : -1.0f;
}
JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeTap(JNIEnv *env, jclass cls, jfloat x, jfloat y)
{
    (void)env; (void)cls;
    spawn_click((int)(x * g_sw), (int)(y * g_sh));
}
JNIEXPORT void JNICALL Java_ch_plum_theforest_ForestActivity_nativeSetVulkanDriver(
    JNIEnv *env, jclass cls, jstring hookLibDir, jstring driverDir, jstring driverLib, jstring mode, jboolean turbo)
{
    (void)cls;
    const char *h = hookLibDir ? (*env)->GetStringUTFChars(env, hookLibDir, NULL) : NULL;
    const char *d = driverDir ? (*env)->GetStringUTFChars(env, driverDir, NULL) : NULL;
    const char *l = driverLib ? (*env)->GetStringUTFChars(env, driverLib, NULL) : NULL;
    const char *m = mode ? (*env)->GetStringUTFChars(env, mode, NULL) : NULL;
    hp_vk_set_driver_config(h, d, l, m, turbo == JNI_TRUE ? 1 : 0);
    if (h) (*env)->ReleaseStringUTFChars(env, hookLibDir, h);
    if (d) (*env)->ReleaseStringUTFChars(env, driverDir, d);
    if (l) (*env)->ReleaseStringUTFChars(env, driverLib, l);
    if (m) (*env)->ReleaseStringUTFChars(env, mode, m);
}

/* ---- touch -> mouse ---- */
#define WM_MOUSEMOVE   0x0200
#define WM_LBUTTONDOWN 0x0201
#define WM_LBUTTONUP   0x0202
static SDL_FingerID g_finger;
static int g_finger_down, g_lx, g_ly, g_down_x, g_down_y, g_menu_touch, g_menu_drag;
static unsigned long g_down_frame;
static uint64_t mlp(int x, int y) { return (uint64_t)(uint16_t)x | ((uint64_t)(uint16_t)y << 16); }
static int g_touch_log_cnt;
static void touch(const SDL_TouchFingerEvent *f, int kind)
{
    int x = (int)(f->x * g_sw), y = (int)(f->y * g_sh);
    if (kind == SDL_EVENT_FINGER_DOWN) {
        if (g_finger_down) return;
        g_finger = f->fingerID; g_finger_down = 1;
        g_down_x = x; g_down_y = y; g_menu_drag = 0;
        g_vcursor_vis = 0;
        g_menu_touch = w64_user32_cursor_shown();
        if (g_menu_touch) {
            /* NGUI UICamera.ProcessMouse() ignores clicks in Controller scheme if mouse delta == 0,
             * and cancels OnClick if delta > clickThreshold on the press frame. Settle hover for 1 frame first! */
            if (x == g_lx && y == g_ly) {
                int nx = x > 0 ? x - 1 : x + 1;
                w64_user32_mouse_pos(nx, y);
                w64_user32_raw_mouse(nx - x, 0, 0, 0);
                w64_user32_post_input(WM_MOUSEMOVE, 0, mlp(nx, y));
                w64_user32_hold_frames(1);
            }
            w64_user32_mouse_pos(x, y);
            w64_user32_raw_mouse(x != g_lx ? (x - g_lx) : 1, y - g_ly, 0, 0);
            w64_user32_post_input(WM_MOUSEMOVE, 0, mlp(x, y));
            w64_user32_hold_frames(1);
        } else {
            w64_user32_mouse_pos(x, y);
            w64_user32_post_input(WM_MOUSEMOVE, 0, mlp(x, y));
            w64_user32_raw_mouse(x - g_lx, y - g_ly, 0, 0);
        }
        w64_user32_key_state(1 /* VK_LBUTTON */, 1);
        w64_user32_raw_mouse(0, 0, 0x0001 /* RI_MOUSE_LEFT_BUTTON_DOWN */, 0);
        w64_user32_post_input(WM_LBUTTONDOWN, 1, mlp(x, y));
        g_down_frame = hp_present_count();
        if (g_touch_log_cnt < 10) {
            g_touch_log_cnt++;
            w64_log("[android] touch down (%d,%d) menu=%d f=%lu", x, y, g_menu_touch, g_down_frame);
        }
    } else if (f->fingerID == g_finger && g_finger_down) {
        w64_user32_mouse_pos(x, y);
        if (kind == SDL_EVENT_FINGER_MOTION) {
            w64_user32_raw_mouse(x - g_lx, y - g_ly, 0, 0);
            w64_user32_post_input(WM_MOUSEMOVE, 1, mlp(x, y));
        } else {
            g_finger_down = 0;
            if (hp_present_count() < g_down_frame + 2) w64_user32_hold_frames(2);
            w64_user32_key_state(1, 0);
            w64_user32_raw_mouse(0, 0, 0x0002 /* RI_MOUSE_LEFT_BUTTON_UP */, 0);
            w64_user32_post_input(WM_LBUTTONUP, 0, mlp(x, y));
            if (g_touch_log_cnt < 10) {
                g_touch_log_cnt++;
                w64_log("[android] touch up (%d,%d) f=%lu", x, y, hp_present_count());
            }
        }
    } else return;
    g_lx = x; g_ly = y;
}

static int tf_input_vk_from_scancode(int sc)
{
    if (sc >= 4 && sc <= 29) return 'A' + (sc - 4);
    if (sc >= 30 && sc <= 38) return '1' + (sc - 30);
    if (sc == 39) return '0';
    if (sc >= 58 && sc <= 69) return 0x70 + (sc - 58);
    switch (sc) {
    case 40: return 0x0D; case 41: return 0x1B; case 42: return 0x08; case 43: return 0x09; case 44: return 0x20;
    case 45: return 0xBD; case 46: return 0xBB; case 47: return 0xDB; case 48: return 0xDD; case 49: return 0xDC;
    case 51: return 0xBA; case 52: return 0xDE; case 53: return 0xC0; case 54: return 0xBC; case 55: return 0xBE;
    case 56: return 0xBF; case 57: return 0x14;
    case 73: return 0x2D; case 74: return 0x24; case 75: return 0x21; case 76: return 0x2E; case 77: return 0x23;
    case 78: return 0x22; case 79: return 0x27; case 80: return 0x25; case 81: return 0x28; case 82: return 0x26;
    case 224: case 228: return 0x11;
    case 225: case 229: return 0x10;
    case 226: case 230: return 0x12;
    }
    return 0;
}

static void key(const SDL_KeyboardEvent *k)
{
    int vk = tf_input_vk_from_scancode(k->scancode);
    if (vk) w64_user32_key(vk, k->type == SDL_EVENT_KEY_DOWN);
}

static int cmp_str_asc(const void *a, const void *b)
{
    return strcmp(*(const char *const *)a, *(const char *const *)b);
}

static void archive_prev_log(const char *userdir, const char *logp)
{
    struct stat st;
    if (stat(logp, &st) != 0 || st.st_size <= 0) return;
    char ldir[1200];
    snprintf(ldir, sizeof ldir, "%s/logs", userdir);
    mkdir(ldir, 0777);
    struct tm tm;
    time_t mt = st.st_mtime ? st.st_mtime : time(NULL);
    localtime_r(&mt, &tm);
    char dst[1280];
    snprintf(dst, sizeof dst, "%s/runtime_%04d%02d%02d_%02d%02d%02d.log",
             ldir, tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday,
             tm.tm_hour, tm.tm_min, tm.tm_sec);
    if (rename(logp, dst) != 0) unlink(logp);

    /* Keep the 10 most recent archived session logs */
    DIR *d = opendir(ldir);
    if (!d) return;
    char *names[128];
    int n = 0;
    struct dirent *de;
    while ((de = readdir(d)) != NULL && n < 128) {
        if (!strncmp(de->d_name, "runtime_", 8) && strstr(de->d_name, ".log"))
            names[n++] = strdup(de->d_name);
    }
    closedir(d);
    if (n > 10) {
        qsort(names, (size_t)n, sizeof names[0], cmp_str_asc);
        for (int i = 0; i < n - 10; i++) {
            char oldp[1344];
            snprintf(oldp, sizeof oldp, "%s/%s", ldir, names[i]);
            unlink(oldp);
        }
    }
    for (int i = 0; i < n; i++) free(names[i]);
}

__attribute__((visibility("default"))) int SDL_main(int argc, char *argv[])
{
    {
        stack_t ss;
        ss.ss_sp = malloc(65536);
        ss.ss_size = 65536;
        ss.ss_flags = 0;
        if (ss.ss_sp) sigaltstack(&ss, NULL);
    }
    env_from_property();
    snprintf(w64_gamedir, sizeof w64_gamedir, "%s", argc > 1 ? argv[1] : "/sdcard/Android/data/ch.plum.theforest/files/game");
    snprintf(w64_userdir, sizeof w64_userdir, "%s", argc > 2 ? argv[2] : "/sdcard/Android/data/ch.plum.theforest/files/user");
    mkdir(w64_userdir, 0777);
    setenv("HOME", w64_userdir, 0);
    setenv("XDG_DATA_HOME", w64_userdir, 0);
    setenv("XDG_CONFIG_HOME", w64_userdir, 0);
    setenv("DXVK_STATE_CACHE_PATH", w64_userdir, 0);
    setenv("DXVK_LOG_PATH", w64_userdir, 0);
    {
        const char *mcache_env = getenv("TF_MESA_CACHE_DIR");
        char mcache[1200];
        if (mcache_env && *mcache_env)
            snprintf(mcache, sizeof mcache, "%s", mcache_env);
        else
            snprintf(mcache, sizeof mcache, "%s/mesa_cache", w64_userdir);
        mkdirs(mcache);
        setenv("MESA_SHADER_CACHE_DIR", mcache, 0);
        setenv("XDG_CACHE_HOME", mcache, 0);
    }
    const char *tbdr_safe_env = getenv("HP_TBDR_SAFE");
    int tbdr_safe = (tbdr_safe_env && *tbdr_safe_env) ? (atoi(tbdr_safe_env) != 0) : 0;
    if (tbdr_safe) {
        setenv("HP_DXVK_TBDR_OPT", "0", 1);
        setenv("HP_DXVK_RP_OPT", "0", 1);
        setenv("HP_DXVK_NO_ROBUST", "0", 1);
    } else {
        setenv("HP_DXVK_TBDR_OPT", "1", 0);
        setenv("HP_DXVK_RP_OPT", "2", 0);
    }
    const char *fq_env = getenv("HP_MAX_FRAME_LATENCY");
    int frame_q = (fq_env && *fq_env) ? atoi(fq_env) : 1;
    if (frame_q < 1) frame_q = 1;
    if (frame_q > 3) frame_q = 3;
    setenv("HP_DXVK_IMPLICIT_FLUSH", "0", 0);
    char bcl[1200];
    snprintf(bcl, sizeof bcl, "%s/mono_bcl", w64_userdir);
    setenv("W64_MONO_BCL", bcl, 0);
    char logp[1200];
    snprintf(logp, sizeof logp, "%s/runtime.log", w64_userdir);
    archive_prev_log(w64_userdir, logp);
    setenv("W64_LOGFILE", logp, 0);
    {
        time_t now_t = time(NULL);
        struct tm tm;
        localtime_r(&now_t, &tm);
        w64_log("=== SESSION START %04d-%02d-%02d %02d:%02d:%02d | perf_log=%s stutter=%s dxvk_threads=%s ===",
                tm.tm_year + 1900, tm.tm_mon + 1, tm.tm_mday, tm.tm_hour, tm.tm_min, tm.tm_sec,
                getenv("W64_PROF") ? getenv("W64_PROF") : "0",
                getenv("HP_STUTTER") ? getenv("HP_STUTTER") : "0",
                getenv("HP_DXVK_ASYNC_THREADS") ? getenv("HP_DXVK_ASYNC_THREADS") : "default");
    }
    if (getenv("W64_TRACE")) w64_trace = atoi(getenv("W64_TRACE"));
    { extern int g_eh_trace; if (getenv("W64_EH_TRACE")) g_eh_trace = 1; }
    if (chdir(w64_gamedir)) {}

    /* Dynamically load selected DXVK backend (1.9.2 or 2.6.9-gplall) with automatic fallback. */
    const char *dxvk_req = getenv("TF_DXVK_BACKEND");
    if (hp_dxvk_load_backend(dxvk_req, w64_userdir, (void *)hp_vk_get_instance_proc_addr()) != 0) {
        w64_log("[android] FATAL: failed to load any DXVK backend");
        return 1;
    }
    int is_dxvk_269 = (strstr(hp_dxvk_backend_name(), "2.6") != NULL);
    if (is_dxvk_269) {
        char c269[1200];
        snprintf(c269, sizeof c269, "%s/dxvk269_cache", w64_userdir);
        mkdirs(c269);
        setenv("DXVK_STATE_CACHE_PATH", c269, 1);
    }
    const char *async_mode = getenv("TF_DXVK_ASYNC");
    if (!async_mode || !*async_mode) async_mode = "gpl_async";
    int async_on = (strcmp(async_mode, "off") != 0);
    int gpl_on = (strcmp(async_mode, "async") != 0);
    setenv("DXVK_ASYNC", async_on ? "1" : "0", 1);
    setenv("DXVK_GPLASYNCCACHE", (async_on && gpl_on) ? "1" : "0", 1);
    const char *sh_env = getenv("HP_DXVK_ASYNC_THREADS");
    int compiler_threads = (sh_env && *sh_env) ? atoi(sh_env) : 2;
    if (compiler_threads < 1) compiler_threads = 1;
    if (compiler_threads > 6) compiler_threads = 6;
    const char *vram_env = getenv("W64_VRAM_MB");
    int vram_mb = (vram_env && *vram_env) ? atoi(vram_env) : 0;

    if (!getenv("DXVK_CONFIG_FILE")) {
        char confp[1200];
        snprintf(confp, sizeof confp, "%s/dxvk.conf", w64_userdir);
        FILE *cf = fopen(confp, "w");
        if (cf) {
            fprintf(cf,
                "d3d11.relaxedBarriers = %s\n"
                "d3d11.invariantPosition = %s\n"
                "d3d11.floatControls = False\n"
                "dxgi.maxFrameLatency = %d\n",
                tbdr_safe ? "False" : "True",
                tbdr_safe ? "True" : "False",
                frame_q);
            if (vram_mb >= 512) {
                fprintf(cf, "dxgi.maxDeviceMemory = %d\n", vram_mb);
            }
            if (is_dxvk_269) {
                fprintf(cf,
                    "dxvk.enableGraphicsPipelineLibrary = %s\n"
                    "dxvk.enableAsync = %s\n"
                    "dxvk.gplAsyncCache = %s\n"
                    "dxvk.numCompilerThreads = %d\n"
                    "dxvk.minSwapchainLatency = %d\n",
                    gpl_on ? "Auto" : "False",
                    async_on ? "True" : "False",
                    (async_on && gpl_on) ? "True" : "False",
                    compiler_threads,
                    frame_q);
            }
            fclose(cf);
            setenv("DXVK_CONFIG_FILE", confp, 0);
        }
    }

    SDL_SetHint(SDL_HINT_ORIENTATIONS, "LandscapeLeft LandscapeRight");
    if (!SDL_Init(SDL_INIT_VIDEO | SDL_INIT_EVENTS | SDL_INIT_AUDIO | SDL_INIT_GAMEPAD)) { w64_log("[android] SDL_Init: %s", SDL_GetError()); return 1; }
    g_win = SDL_CreateWindow("Project Peninsula", 0, 0, SDL_WINDOW_FULLSCREEN);
    if (!g_win) { w64_log("[android] SDL_CreateWindow: %s", SDL_GetError()); return 1; }
    SDL_GetWindowSizeInPixels(g_win, &g_sw, &g_sh);
    const char *rs = getenv("W64_RENDER_SIZE");
    if (rs && rs[0]) sscanf(rs, "%dx%d", &g_sw, &g_sh);
    if (g_sw < g_sh) { int t = g_sw; g_sw = g_sh; g_sh = t; }
    if (rs && rs[0]) { g_sw &= ~15; g_sh &= ~15; }
    const char *fps_env = getenv("HP_FPS_CAP");
    int fps_cap = (fps_env && *fps_env) ? atoi(fps_env) : 0;
    int disp_hz = (fps_cap == 48) ? 48 : 60;
    w64_user32_set_screen(g_sw, g_sh);
    w64_user32_set_hz(disp_hz);
    hp_wsi_set_screen((uint32_t)g_sw, (uint32_t)g_sh);
    hp_wsi_set_hz((uint32_t)disp_hz);
    char scr[32];
    snprintf(scr, sizeof scr, "%dx%d", g_sw, g_sh);
    setenv("W64_SCREEN", scr, 1);
    if (!getenv("W64_ARGS")) {
        static char args[512];
        snprintf(args, sizeof args, "-screen-fullscreen 0 -popupwindow -screen-width %d -screen-height %d "
                 "-logFile C:\\Users\\Player\\player.log", g_sw, g_sh);
        setenv("W64_ARGS", args, 1);
    }
    {
        const char *rm = getenv("TF_RUMBLE_MODE");
        if (rm && *rm) {
            int m = atoi(rm);
            if (m >= 0 && m <= 3) __atomic_store_n(&g_rumble_mode, m, __ATOMIC_RELAXED);
        }
        const char *ms = getenv("TF_MOUSE_SENS");
        if (ms && *ms) {
            float s = (float)atof(ms);
            if (s >= 0.2f && s <= 4.0f) g_mouse_sens = s;
        }
    }
    w64_log("[diag] DXVK=%s Async=%s(threads=%d) FrameQ=%d TBDRSafe=%d CAS=%s FP16=%s VRAM=%dMB FPS=%d(%dHz) Rumble=%d Driver=%s",
            hp_dxvk_backend_name(), async_mode, compiler_threads, frame_q, tbdr_safe,
            getenv("HP_CAS_SHARPEN") ? getenv("HP_CAS_SHARPEN") : "0",
            getenv("HP_DXVK_FP16") ? getenv("HP_DXVK_FP16") : "0",
            vram_mb, fps_cap, disp_hz, __atomic_load_n(&g_rumble_mode, __ATOMIC_RELAXED),
            hp_vk_active_driver_info());
    w64_log("[android] game %s user %s bcl %s screen %dx%d args %s",
            w64_gamedir, w64_userdir, bcl, g_sw, g_sh, getenv("W64_ARGS"));
    attach_surface();
    SDL_AddEventWatch(app_lifecycle_watch, NULL);
    pad_publish();
    { void w64_user32_script_start(void); w64_user32_script_start(); }

    pthread_attr_t at;
    pthread_attr_init(&at);
    pthread_attr_setstacksize(&at, 512u << 20);
    pthread_t th;
    if (pthread_create(&th, &at, game_thread, NULL)) { w64_log("[android] pthread_create failed"); return 1; }

    uint64_t last_tick = w64_now_ns();
    uint64_t last_trim_ms = mono_ms();
    for (;;) {
        SDL_Event e;
        int wait_ms = w64_user32_cursor_shown() ? 16 : 100;
        int got = SDL_WaitEventTimeout(&e, wait_ms);
        uint64_t now = w64_now_ns();
        uint64_t now_m = mono_ms();
        if (now_m - last_trim_ms >= 300000ull) {
            last_trim_ms = now_m;
            heap_trim();
        }
        float dt = (float)(now - last_tick) * 1e-9f;
        if (dt > 0.05f) dt = 0.05f;
        if (dt >= 0.012f) { last_tick = now; vcursor_tick(dt); }
        if (!got) continue;
        switch (e.type) {
        case SDL_EVENT_FINGER_DOWN: case SDL_EVENT_FINGER_MOTION: case SDL_EVENT_FINGER_UP:
            touch(&e.tfinger, e.type);
            break;
        case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP:
            key(&e.key);
            break;
        case SDL_EVENT_GAMEPAD_ADDED: case SDL_EVENT_GAMEPAD_REMOVED: case SDL_EVENT_GAMEPAD_BUTTON_DOWN:
        case SDL_EVENT_GAMEPAD_BUTTON_UP: case SDL_EVENT_GAMEPAD_AXIS_MOTION:
            gamepad_event(&e);
            break;
        case SDL_EVENT_WINDOW_RESTORED:
        case SDL_EVENT_WINDOW_SHOWN:
        case SDL_EVENT_WINDOW_EXPOSED:
            if (!hp_wsi_has_window()) {
                attach_surface();
                if (hp_wsi_has_window()) {
                    hp_wsi_pause(0, 0);
                    w64_user32_post_input(WM_ACTIVATEAPP, 1, 0);
                }
            }
            break;
        case SDL_EVENT_TERMINATING:
        case SDL_EVENT_QUIT:
            w64_shutdown(0);
            break;
        default:
            break;
        }
    }
    return 0;
}
