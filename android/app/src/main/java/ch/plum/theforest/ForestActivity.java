package ch.plum.theforest;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.RelativeLayout;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.util.Locale;

/**
 * Runs the recompiled game: SDL3 hosts the window, input and audio; libmain.so is the game
 * (Win64 runtime, lifted TheForest.exe + plugins, native Unity Mono 4.8, Direct3D 11 via DXVK).
 *
 * Physical gamepads (AYN Odin 3 built-in Xbox Wireless Controller, Bluetooth Xbox/PlayStation/Switch
 * pads, USB controllers) are read directly via Android KeyEvent/MotionEvent and mapped 1:1 to XInput
 * slot 0, bypassing SDL3's Android axis-index sorting quirks and view-focus requirements.
 */
public class ForestActivity extends SDLActivity {
    static final int RENDER_MAX = 1280;
    private static final float STICK_DEADZONE = 0.12f;

    private static volatile boolean sHwPadDetected;
    private static volatile Vibrator sVibrator;
    private PadView padView;
    private int hwButtons, hwHatButtons;
    private int hwLt, hwRt;
    private boolean hwLtBtn, hwRtBtn;
    private int hwLx, hwLy, hwRx, hwRy;

    static boolean hasHwPad() { return sHwPadDetected; }

    @SuppressWarnings("deprecation")
    private void initVibrator() {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                if (vm != null) sVibrator = vm.getDefaultVibrator();
            }
            if (sVibrator == null) {
                sVibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (sVibrator != null && !sVibrator.hasVibrator()) sVibrator = null;
        } catch (Throwable ignored) {
            sVibrator = null;
        }
    }

    /** Called from native XInputSetState() thread when Phone rumble is enabled. */
    @SuppressWarnings("deprecation")
    public static void onNativeRumble(int left, int right) {
        Vibrator v = sVibrator;
        if (v == null) return;
        try {
            int l = Math.max(0, Math.min(65535, left));
            int r = Math.max(0, Math.min(65535, right));
            int strength = Math.max(Math.max(l, r), (l * 3 + r * 2) / 5);
            if (strength < 1500) {
                v.cancel();
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                int amp = Math.max(24, Math.min(255, (strength * 255) / 65535));
                v.vibrate(VibrationEffect.createOneShot(180, amp));
            } else {
                v.vibrate(180);
            }
        } catch (Throwable ignored) { }
    }

    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    @Override protected String[] getArguments() {
        File user = Launcher.userDir(this);
        Launcher.ensureMonoBcl(this, user);
        QualityPreset.ensureDefault(this, user);
        return new String[] { Launcher.gameDir(this).getAbsolutePath(), user.getAbsolutePath() };
    }

    static native void nativeSetPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);
    static native void nativeSetHwPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);
    static native void nativeTap(float x, float y);
    static native void nativeLook(float dx, float dy);
    static native void nativeKey(int vk, boolean down);
    static native void nativeMouseMove(float x, float y, boolean relative);
    static native void nativeMouseButton(int btn, boolean down);
    static native void nativeMouseWheel(int wheel);
    static native boolean nativeCursorShown();
    static native float nativeVCursorX();
    static native float nativeVCursorY();
    static native void nativeBindHost();
    static native void nativeSetRumbleMode(int mode);
    static native void nativeSetMouseSens(float sens);
    static native void nativeSetCasSharpen(float strength);
    static native int nativeGetFpsTenths();
    static native String nativeGetDxvkName();
    static native void nativeSetVulkanDriver(String hookLibDir, String driverDir, String driverLib, String mode, boolean turbo);

    private static boolean detectPhysicalGamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null) continue;
            int src = d.getSources();
            boolean isPad = (src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
            if (isPad) {
                Log.i("TheForest", "physical gamepad detected: " + d.getName() + " (id=" + id + " src=0x" + Integer.toHexString(src) + ")");
                return true;
            }
        }
        return false;
    }

    private static boolean isFromGamepad(InputDevice d, int source) {
        int s = source;
        if (d != null) s |= d.getSources();
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private static int mapGamepadKey(int keyCode) {
        switch (keyCode) {
        case KeyEvent.KEYCODE_BUTTON_A: return 0x1000;
        case KeyEvent.KEYCODE_BUTTON_B: return 0x2000;
        case KeyEvent.KEYCODE_BUTTON_X: return 0x4000;
        case KeyEvent.KEYCODE_BUTTON_Y: return 0x8000;
        case KeyEvent.KEYCODE_BUTTON_L1: return 0x0100;
        case KeyEvent.KEYCODE_BUTTON_R1: return 0x0200;
        case KeyEvent.KEYCODE_BUTTON_START: return 0x0010;
        case KeyEvent.KEYCODE_BUTTON_SELECT:
        case KeyEvent.KEYCODE_BUTTON_MODE: return 0x0020;
        case KeyEvent.KEYCODE_BUTTON_THUMBL: return 0x0040;
        case KeyEvent.KEYCODE_BUTTON_THUMBR: return 0x0080;
        case KeyEvent.KEYCODE_DPAD_UP: return 0x0001;
        case KeyEvent.KEYCODE_DPAD_DOWN: return 0x0002;
        case KeyEvent.KEYCODE_DPAD_LEFT: return 0x0004;
        case KeyEvent.KEYCODE_DPAD_RIGHT: return 0x0008;
        default: return 0;
        }
    }

    private static int scaleStick(float v) {
        float av = Math.abs(v);
        if (av < STICK_DEADZONE) return 0;
        float norm = (av - STICK_DEADZONE) / (1f - STICK_DEADZONE);
        if (norm > 1f) norm = 1f;
        int out = Math.round(Math.copySign(norm * 32767f, v));
        if (out > 32767) out = 32767;
        if (out < -32767) out = -32767;
        return out;
    }

    private static int scaleTrigger(float v) {
        if (v < 0.05f) return 0;
        int out = Math.round(v * 255f);
        return Math.min(255, Math.max(0, out));
    }

    private void publishHwPad() {
        sHwPadDetected = true;
        int lt = hwLtBtn ? 255 : hwLt;
        int rt = hwRtBtn ? 255 : hwRt;
        try {
            nativeSetHwPad(hwButtons | hwHatButtons, lt, rt, hwLx, hwLy, hwRx, hwRy);
        } catch (UnsatisfiedLinkError ignored) {}
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        boolean fromPad = isFromGamepad(e.getDevice(), e.getSource());
        if (KeyEvent.isGamepadButton(kc) || (fromPad && (kc == KeyEvent.KEYCODE_DPAD_UP || kc == KeyEvent.KEYCODE_DPAD_DOWN
                || kc == KeyEvent.KEYCODE_DPAD_LEFT || kc == KeyEvent.KEYCODE_DPAD_RIGHT || kc == KeyEvent.KEYCODE_DPAD_CENTER))) {
            boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
            if (down && e.getRepeatCount() > 0) return true;
            if (kc == KeyEvent.KEYCODE_BUTTON_L2) {
                hwLtBtn = down;
                publishHwPad();
                return true;
            }
            if (kc == KeyEvent.KEYCODE_BUTTON_R2) {
                hwRtBtn = down;
                publishHwPad();
                return true;
            }
            int bit = (kc == KeyEvent.KEYCODE_DPAD_CENTER) ? 0x1000 : mapGamepadKey(kc);
            if (bit != 0) {
                if (down) hwButtons |= bit; else hwButtons &= ~bit;
                publishHwPad();
                return true;
            }
            // Swallow unmapped gamepad keys (e.g. BUTTON_C/Z) so they don't trigger Android system actions
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_MOVE
                && (e.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            float lx = e.getAxisValue(MotionEvent.AXIS_X);
            float ly = -e.getAxisValue(MotionEvent.AXIS_Y);
            float z = e.getAxisValue(MotionEvent.AXIS_Z);
            float rxAlt = e.getAxisValue(MotionEvent.AXIS_RX);
            float rx = (Math.abs(z) >= Math.abs(rxAlt)) ? z : rxAlt;
            float rz = e.getAxisValue(MotionEvent.AXIS_RZ);
            float ryAlt = e.getAxisValue(MotionEvent.AXIS_RY);
            float ry = -((Math.abs(rz) >= Math.abs(ryAlt)) ? rz : ryAlt);
            float lt = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE));
            float rt = Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS));
            float hx = e.getAxisValue(MotionEvent.AXIS_HAT_X);
            float hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
            int hat = 0;
            if (hx < -0.5f) hat |= 0x0004;
            else if (hx > 0.5f) hat |= 0x0008;
            if (hy < -0.5f) hat |= 0x0001;
            else if (hy > 0.5f) hat |= 0x0002;
            hwLx = scaleStick(lx);
            hwLy = scaleStick(ly);
            hwRx = scaleStick(rx);
            hwRy = scaleStick(ry);
            hwLt = scaleTrigger(lt);
            hwRt = scaleTrigger(rt);
            hwHatButtons = hat;
            publishHwPad();
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override protected void onPause() {
        try { onNativeRumble(0, 0); } catch (Throwable ignored) { }
        super.onPause();
    }

    @Override protected void onCreate(Bundle b) {
        sHwPadDetected = detectPhysicalGamepad();
        super.onCreate(b);
        initVibrator();
        try { nativeBindHost(); } catch (Throwable ignored) { }
        SharedPreferences prefs = getSharedPreferences(Launcher.PREFS, MODE_PRIVATE);
        boolean turbo = prefs.getBoolean(Launcher.PREF_ADRENO_TURBO, false);
        boolean fpsHud = prefs.getBoolean(Launcher.PREF_FPS_HUD, false);
        boolean perfLog = prefs.getBoolean(Launcher.PREF_PERF_LOG, true);
        boolean tbdrSafe = prefs.getBoolean(Launcher.PREF_TBDR_SAFE, false);
        boolean fp16Frag = prefs.getBoolean(Launcher.PREF_FP16_FRAG, false);
        float casSharpen = prefs.getFloat(Launcher.PREF_CAS_SHARPEN, 0.0f);
        String dxvkThreads = prefs.getString(Launcher.PREF_DXVK_THREADS, Launcher.DXVK_THREADS_DEFAULT);
        String cpuWorkers = prefs.getString(Launcher.PREF_CPU_WORKERS, Launcher.CPU_WORKERS_MAX);
        String fpsCap = prefs.getString(Launcher.PREF_FPS_CAP, Launcher.FPS_CAP_60);
        String dxvkVer = prefs.getString(Launcher.PREF_DXVK_VER, Launcher.DXVK_VER_192);
        String dxvkAsync = prefs.getString(Launcher.PREF_DXVK_ASYNC, Launcher.DXVK_ASYNC_GPL);
        int frameQueue = prefs.getInt(Launcher.PREF_FRAME_QUEUE, 1);
        String vramMb = prefs.getString(Launcher.PREF_VRAM_MB, "auto");
        int rumbleMode = prefs.getInt(Launcher.PREF_RUMBLE, 3);
        float mouseSens = prefs.getFloat(Launcher.PREF_MOUSE_SENS, 1.0f);
        File mesaCache = new File(getCacheDir(), "mesa_cache");
        mesaCache.mkdirs();
        nativeSetenv("TF_MESA_CACHE_DIR", mesaCache.getAbsolutePath());
        nativeSetenv("DXVK_HUD", fpsHud ? "fps" : "");
        nativeSetenv("HP_STUTTER", perfLog ? "1" : "0");
        nativeSetenv("W64_PROF", perfLog ? "1" : "0");
        nativeSetenv("HP_TBDR_SAFE", tbdrSafe ? "1" : "0");
        nativeSetenv("HP_DXVK_FP16", fp16Frag ? "1" : "0");
        nativeSetenv("HP_CAS_SHARPEN", String.format(Locale.US, "%.2f", casSharpen));
        nativeSetenv("HP_MAX_FRAME_LATENCY", String.valueOf(frameQueue));
        nativeSetenv("TF_DXVK_BACKEND", dxvkVer != null ? dxvkVer : Launcher.DXVK_VER_192);
        nativeSetenv("TF_DXVK_ASYNC", dxvkAsync != null ? dxvkAsync : Launcher.DXVK_ASYNC_GPL);
        if (vramMb != null && !vramMb.isEmpty() && !"auto".equals(vramMb)) nativeSetenv("W64_VRAM_MB", vramMb);
        else nativeSetenv("W64_VRAM_MB", "");
        nativeSetenv("TF_RUMBLE_MODE", String.valueOf(rumbleMode));
        nativeSetenv("TF_MOUSE_SENS", String.format(Locale.US, "%.2f", mouseSens));
        try {
            nativeSetRumbleMode(rumbleMode);
            nativeSetMouseSens(mouseSens);
        } catch (Throwable ignored) { }
        if (dxvkThreads != null && !dxvkThreads.isEmpty()) nativeSetenv("HP_DXVK_ASYNC_THREADS", dxvkThreads);
        if (cpuWorkers != null && !cpuWorkers.isEmpty()) nativeSetenv("W64_NCPU", cpuWorkers);
        if (fpsCap != null && !fpsCap.isEmpty()) nativeSetenv("HP_FPS_CAP", fpsCap);

        /* Match display refresh rate when 48 FPS cap is chosen (prefers 96/144 Hz exact multiples). */
        try {
            int parsedFps = (fpsCap != null && !fpsCap.isEmpty()) ? Integer.parseInt(fpsCap) : 0;
            if (parsedFps > 0) {
                WindowManager.LayoutParams wlp = getWindow().getAttributes();
                float prefHz = (float) parsedFps;
                if (parsedFps == 48 && Build.VERSION.SDK_INT >= 23) {
                    android.view.Display d = getWindowManager().getDefaultDisplay();
                    if (d != null) {
                        float exactMul = 0f, maxHz = 0f;
                        for (android.view.Display.Mode m : d.getSupportedModes()) {
                            float hz = m.getRefreshRate();
                            if (hz > maxHz) maxHz = hz;
                            int r = Math.round(hz);
                            if (r >= 48 && (r % 48 == 0)) {
                                if (exactMul == 0f || hz < exactMul) exactMul = hz;
                            }
                        }
                        if (exactMul > 0f) prefHz = exactMul;
                        else if (maxHz >= 90f) prefHz = maxHz;
                    }
                }
                wlp.preferredRefreshRate = prefHz;
                getWindow().setAttributes(wlp);
            }
        } catch (Throwable ignored) { }

        AdrenoDriverManager.DriverSelection drv = AdrenoDriverManager.resolveForLaunch(this);
        Log.i("TheForest", "vulkan driver: " + drv.displayName + " (" + drv.mode + ") turbo=" + turbo
                + " dxvk=" + dxvkVer + " async=" + dxvkAsync + " fq=" + frameQueue + " tbdrSafe=" + tbdrSafe
                + " vram=" + vramMb + " rumble=" + rumbleMode
                + " hud=" + fpsHud + " perfLog=" + perfLog + " dxvkThreads=" + dxvkThreads
                + " cpu=" + cpuWorkers + " fpsCap=" + fpsCap);
        try {
            nativeSetVulkanDriver(drv.hookLibDir, drv.driverDir, drv.driverLib, drv.mode, turbo);
        } catch (UnsatisfiedLinkError ignored) { }
        if (mSurface == null) return;
        if (mLayout != null) {
            mLayout.setBackgroundColor(Color.BLACK);
            padView = new PadView(this);
            padView.setGameSurface(mSurface);
            if (Build.VERSION.SDK_INT >= 26) {
                mSurface.setOnCapturedPointerListener((v, ev) -> padView != null && padView.handleCapturedPointerEvent(ev));
            }
            mLayout.addView(padView, new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mSurface.requestFocus();
        }

        String resPreset = Launcher.resolveResPreset(prefs);
        String aspectMode = prefs.getString(Launcher.PREF_ASPECT_MODE, Launcher.ASPECT_FULL);
        boolean force16x9 = Launcher.ASPECT_16_9.equals(aspectMode);

        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int dispW = Math.max(dm.widthPixels, dm.heightPixels);
        int dispH = Math.min(dm.widthPixels, dm.heightPixels);

        int viewW = dispW, viewH = dispH;
        if (force16x9) {
            if (dispW * 9 > dispH * 16) {
                viewH = dispH;
                viewW = Math.round((float) dispH * 16f / 9f);
            } else if (dispW * 9 < dispH * 16) {
                viewW = dispW;
                viewH = Math.round((float) dispW * 9f / 16f);
            }
            RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(viewW, viewH);
            lp.addRule(RelativeLayout.CENTER_IN_PARENT);
            mSurface.setLayoutParams(lp);
        } else {
            mSurface.setLayoutParams(new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        int maxW;
        if (Launcher.RES_540P.equals(resPreset)) maxW = 960;
        else if (Launcher.RES_640P.equals(resPreset)) maxW = 1136;
        else if (Launcher.RES_900P.equals(resPreset)) maxW = 1600;
        else if (Launcher.RES_1080P.equals(resPreset)) maxW = 1920;
        else if (Launcher.RES_NATIVE.equals(resPreset)) maxW = viewW;
        else maxW = RENDER_MAX; /* 720p default (1280) */

        if (!force16x9 && Launcher.RES_NATIVE.equals(resPreset)) {
            nativeSetenv("W64_RENDER_SIZE", "");
            Log.i("TheForest", "render surface native full (" + dispW + "x" + dispH + ")");
            return;
        }
        int sw = Math.min(viewW, maxW);
        sw = Math.max(640, (sw / 16) * 16);
        int sh = Math.max(360, Math.round((float) sw * viewH / viewW / 16f) * 16);
        if (force16x9 && sw == 960) sh = 544;
        else if (force16x9 && sw == 1136) sh = 640;
        else if (force16x9 && sw == 1280) sh = 720;
        Log.i("TheForest", "render surface " + sw + "x" + sh + " preset=" + resPreset
                + " aspect=" + aspectMode + " view=" + viewW + "x" + viewH + " display=" + dispW + "x" + dispH);
        mSurface.getHolder().setFixedSize(sw, sh);
        nativeSetenv("W64_RENDER_SIZE", sw + "x" + sh);
    }
}
