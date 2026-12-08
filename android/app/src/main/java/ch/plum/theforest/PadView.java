package ch.plum.theforest;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/**
 * On-screen gamepad overlay over the game surface driving XInput pad 0 (Left Stick + Right Stick +
 * D-Pad + A/B/X/Y/LB/RB/LT/RT/LS/RS/Back/Start) + touch-look camera rotation + Android Pointer
 * Capture for hardware mice + drag-to-customize touch layout + live non-focus-stealing Quick
 * Settings Drawer + virtual menu cursor indicator for handheld controllers.
 */
public class PadView extends View {
    static final int DPAD_UP = 0x1, DPAD_DOWN = 0x2, DPAD_LEFT = 0x4, DPAD_RIGHT = 0x8;
    static final int START = 0x10, BACK = 0x20, LS = 0x40, RS = 0x80, LB = 0x100, RB = 0x200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 1 << 16, RT = 1 << 17;

    private static final String PREF_LAYOUT = "touch_layout_v1";
    private static final String PREF_FPS_OVERLAY = "fps_overlay";
    private static final float[] OPACITIES = { 0.30f, 0.55f, 0.75f, 1.0f };
    private static final float[] SCALES = { 0.80f, 1.00f, 1.15f, 1.30f };
    private static final float[] SENS_STEPS = { 0.50f, 0.75f, 1.00f, 1.50f, 2.00f };
    private static final float[] CAS_STEPS = { 0.0f, 0.35f, 0.65f, 0.90f };

    private static final class Btn {
        final String id;
        final String label;
        final int bits;
        final RectF r = new RectF();
        final boolean round;
        float offX, offY;

        Btn(String id, String label, int bits, boolean round) {
            this.id = id;
            this.label = label;
            this.bits = bits;
            this.round = round;
        }
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint leftText = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Btn[] btns = {
        new Btn("a", "A", A, true), new Btn("b", "B", B, true),
        new Btn("x", "X", X, true), new Btn("y", "Y", Y, true),
        new Btn("lb", "LB", LB, false), new Btn("rb", "RB", RB, false),
        new Btn("lt", "LT", LT, false), new Btn("rt", "RT", RT, false),
        new Btn("back", "Back", BACK, false), new Btn("start", "Start", START, false),
        new Btn("ls", "LS", LS, true), new Btn("rs", "RS", RS, true),
        new Btn("du", "↑", DPAD_UP, false), new Btn("dd", "↓", DPAD_DOWN, false),
        new Btn("dl", "←", DPAD_LEFT, false), new Btn("dr", "→", DPAD_RIGHT, false),
    };

    private final RectF toggle = new RectF();
    private final RectF gearBtn = new RectF();
    private final RectF editDoneBtn = new RectF();
    private final RectF drawerRect = new RectF();
    private final RectF drawerClose = new RectF();
    private final RectF[] drawerRows = new RectF[8];

    private final SharedPreferences prefs;
    private boolean shown = !ForestActivity.hasHwPad();
    private boolean autoHidden = false;
    private boolean hwHiddenApplied = ForestActivity.hasHwPad();
    private boolean drawerOpen;
    private boolean editMode;
    private boolean showFpsOverlay;
    private float touchOpacity = 0.75f;
    private float touchScale = 1.0f;
    private float mouseSens = 1.0f;
    private float casSharpen = 0.0f;
    private int rumbleMode = 3;

    private float lookX, lookY, vcx = -1f, vcy = -1f;
    private int lastMouseBtns;
    private View gameSurface;
    private final RectF gameBounds = new RectF();
    static final float LOOK_GAIN = 1.0f;

    private final SparseArray<Integer> owner = new SparseArray<>();
    private float stickCx, stickCy, stickR, lStickOffX, lStickOffY;
    private float rStickCx, rStickCy, rStickR, rStickOffX, rStickOffY;
    private float lx, ly, rx, ry, rsX0, rsY0;
    private long rsT0;
    private boolean rsMoved;
    private int held;

    private int dragTarget = -99; /* -1=LStick, -4=RStick, 0..btns.length-1=Btn */
    private float dragLastX, dragLastY;
    private int viewW, viewH;

    void setGameSurface(View surface) { this.gameSurface = surface; }

    private RectF currentGameBounds() {
        if (gameSurface != null && gameSurface.getWidth() > 0 && gameSurface.getHeight() > 0) {
            float l = gameSurface.getX();
            float t = gameSurface.getY();
            gameBounds.set(l, t, l + gameSurface.getWidth(), t + gameSurface.getHeight());
        } else {
            gameBounds.set(0f, 0f, Math.max(1, getWidth()), Math.max(1, getHeight()));
        }
        return gameBounds;
    }

    private final Runnable cursorPoll = new Runnable() {
        private long lastFpsTick = 0;

        @Override public void run() {
            boolean hide;
            float nx = -1f, ny = -1f;
            try {
                hide = ForestActivity.nativeCursorShown();
                if (hide) {
                    nx = ForestActivity.nativeVCursorX();
                    ny = ForestActivity.nativeVCursorY();
                }
            } catch (UnsatisfiedLinkError e) {
                hide = false;
            }
            boolean redraw = false;
            if (!hwHiddenApplied && ForestActivity.hasHwPad()) {
                hwHiddenApplied = true;
                if (shown && !editMode) { shown = false; release(); redraw = true; }
            }
            if (hide != autoHidden) {
                autoHidden = hide;
                if (hide && !editMode) {
                    release();
                    if (Build.VERSION.SDK_INT >= 26 && gameSurface != null && gameSurface.hasPointerCapture()) {
                        gameSurface.releasePointerCapture();
                    }
                }
                redraw = true;
            }
            if (nx != vcx || ny != vcy) {
                vcx = nx; vcy = ny;
                redraw = true;
            }
            long now = System.currentTimeMillis();
            if ((showFpsOverlay || drawerOpen) && now - lastFpsTick >= 450) {
                lastFpsTick = now;
                redraw = true;
            }
            if (redraw) invalidate();
            postDelayed(this, (nx >= 0f) ? 33 : 200);
        }
    };

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); post(cursorPoll); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(cursorPoll); super.onDetachedFromWindow(); }

    private boolean active() { return shown && !autoHidden; }

    public void ensureMouseCapture() {
        if (Build.VERSION.SDK_INT >= 26 && gameSurface != null && !autoHidden) {
            if (!gameSurface.hasFocus()) gameSurface.requestFocus();
            if (!gameSurface.hasPointerCapture()) gameSurface.requestPointerCapture();
        }
    }

    public PadView(Context c) {
        super(c);
        /* Keep PadView non-focusable so SDLSurface always retains Android focus for external gamepads & keyboards. */
        setFocusable(false);
        setFocusableInTouchMode(false);
        prefs = c.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        for (int i = 0; i < drawerRows.length; i++) drawerRows[i] = new RectF();

        touchOpacity = prefs.getFloat(Launcher.PREF_TOUCH_OPACITY, 0.75f);
        touchScale = prefs.getFloat(Launcher.PREF_TOUCH_SCALE, 1.0f);
        mouseSens = prefs.getFloat(Launcher.PREF_MOUSE_SENS, 1.0f);
        casSharpen = prefs.getFloat(Launcher.PREF_CAS_SHARPEN, 0.0f);
        rumbleMode = prefs.getInt(Launcher.PREF_RUMBLE, 3);
        showFpsOverlay = prefs.getBoolean(PREF_FPS_OVERLAY, false);
        loadLayout();

        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3f);
        stroke.setColor(Color.argb(170, 255, 255, 255));
        text.setColor(Color.argb(225, 255, 255, 255));
        text.setTextAlign(Paint.Align.CENTER);
        smallText.setColor(Color.argb(235, 236, 244, 236));
        smallText.setTextAlign(Paint.Align.CENTER);
        leftText.setColor(Color.argb(240, 238, 246, 238));
        leftText.setTextAlign(Paint.Align.LEFT);
    }

    private void loadLayout() {
        String raw = prefs.getString(PREF_LAYOUT, "");
        lStickOffX = lStickOffY = rStickOffX = rStickOffY = 0f;
        for (Btn b : btns) { b.offX = 0f; b.offY = 0f; }
        if (raw == null || raw.isEmpty()) return;
        for (String tok : raw.split(";")) {
            String[] kv = tok.split("=");
            if (kv.length != 2) continue;
            String[] xy = kv[1].split(",");
            if (xy.length != 2) continue;
            try {
                float ox = Float.parseFloat(xy[0]);
                float oy = Float.parseFloat(xy[1]);
                if ("ls_stick".equals(kv[0])) { lStickOffX = ox; lStickOffY = oy; }
                else if ("rs_stick".equals(kv[0])) { rStickOffX = ox; rStickOffY = oy; }
                else {
                    for (Btn b : btns) {
                        if (b.id.equals(kv[0])) { b.offX = ox; b.offY = oy; break; }
                    }
                }
            } catch (NumberFormatException ignored) { }
        }
    }

    private void saveLayout() {
        StringBuilder sb = new StringBuilder();
        if (lStickOffX != 0f || lStickOffY != 0f)
            sb.append(String.format(Locale.US, "ls_stick=%.4f,%.4f;", lStickOffX, lStickOffY));
        if (rStickOffX != 0f || rStickOffY != 0f)
            sb.append(String.format(Locale.US, "rs_stick=%.4f,%.4f;", rStickOffX, rStickOffY));
        for (Btn b : btns) {
            if (b.offX != 0f || b.offY != 0f)
                sb.append(String.format(Locale.US, "%s=%.4f,%.4f;", b.id, b.offX, b.offY));
        }
        prefs.edit().putString(PREF_LAYOUT, sb.toString()).apply();
    }

    private void resetLayout() {
        lStickOffX = lStickOffY = rStickOffX = rStickOffY = 0f;
        for (Btn b : btns) { b.offX = 0f; b.offY = 0f; }
        touchScale = 1.0f;
        touchOpacity = 0.75f;
        prefs.edit()
            .remove(PREF_LAYOUT)
            .putFloat(Launcher.PREF_TOUCH_SCALE, touchScale)
            .putFloat(Launcher.PREF_TOUCH_OPACITY, touchOpacity)
            .apply();
        recomputeLayout();
        invalidate();
    }

    private static void shiftRect(RectF r, float dx, float dy, int w, int h) {
        float hw = r.width() * 0.5f, hh = r.height() * 0.5f;
        float cx = Math.max(hw + 4f, Math.min(w - hw - 4f, r.centerX() + dx));
        float cy = Math.max(hh + 4f, Math.min(h - hh - 4f, r.centerY() + dy));
        r.set(cx - hw, cy - hh, cx + hw, cy + hh);
    }

    private void recomputeLayout() {
        int w = viewW, h = viewH;
        if (w <= 0 || h <= 0) return;
        float u = Math.min(w, h) / 12f;
        float sc = touchScale;

        /* Left analog stick */
        stickR = u * 1.55f * sc;
        stickCx = Math.max(stickR + 8f, Math.min(w - stickR - 8f, u * 2.3f + lStickOffX * w));
        stickCy = Math.max(stickR + 8f, Math.min(h - stickR - 8f, h - u * 2.5f + lStickOffY * h));

        /* Right analog stick */
        rStickR = u * 1.45f * sc;
        rStickCx = Math.max(rStickR + 8f, Math.min(w - rStickR - 8f, w - u * 5.9f + rStickOffX * w));
        rStickCy = Math.max(rStickR + 8f, Math.min(h - rStickR - 8f, h - u * 2.35f + rStickOffY * h));

        /* Face buttons (A/B/X/Y) */
        float cx = w - u * 2.4f, cy = h - u * 4.1f, b = u * 0.68f * sc, d = u * 1.15f * sc;
        btns[0].r.set(cx - b, cy + d - b, cx + b, cy + d + b);   // A bottom
        btns[1].r.set(cx + d - b, cy - b, cx + d + b, cy + b);   // B right
        btns[2].r.set(cx - d - b, cy - b, cx - d + b, cy + b);   // X left
        btns[3].r.set(cx - b, cy - d - b, cx + b, cy - d + b);   // Y top

        float sw = u * 2.1f * sc, sh = u * 0.9f * sc;
        btns[4].r.set(u * 0.5f, h - u * 7.5f, u * 0.5f + sw, h - u * 7.5f + sh);         // LB
        btns[6].r.set(u * 0.5f, h - u * 8.7f, u * 0.5f + sw, h - u * 8.7f + sh);         // LT
        btns[5].r.set(w - u * 0.5f - sw, h - u * 7.5f, w - u * 0.5f, h - u * 7.5f + sh); // RB
        btns[7].r.set(w - u * 0.5f - sw, h - u * 8.7f, w - u * 0.5f, h - u * 8.7f + sh); // RT

        float mw = u * 2.15f * Math.min(sc, 1.15f), mh = u * 0.8f * Math.min(sc, 1.15f);
        btns[8].r.set(w / 2f - u * 0.35f - mw, u * 0.4f, w / 2f - u * 0.35f, u * 0.4f + mh);  // Back
        btns[9].r.set(w / 2f + u * 0.35f, u * 0.4f, w / 2f + u * 0.35f + mw, u * 0.4f + mh);  // Start

        float sb = u * 0.50f * sc;
        float baseLsX = u * 2.3f + u * 1.55f * 1.25f, baseLsY = h - u * 2.5f + u * 1.55f * 0.85f;
        float baseRsX = w - u * 5.9f - u * 1.45f * 1.25f, baseRsY = h - u * 2.35f + u * 1.45f * 0.85f;
        btns[10].r.set(baseLsX - sb, baseLsY - sb, baseLsX + sb, baseLsY + sb); // LS
        btns[11].r.set(baseRsX - sb, baseRsY - sb, baseRsX + sb, baseRsY + sb); // RS

        /* D-Pad */
        float dcx = u * 2.3f + u * 3.1f, dcy = h - u * 4.7f, db = u * 0.46f * sc, dd = u * 1.02f * sc;
        btns[12].r.set(dcx - db, dcy - dd - db, dcx + db, dcy - dd + db); // Up
        btns[13].r.set(dcx - db, dcy + dd - db, dcx + db, dcy + dd + db); // Down
        btns[14].r.set(dcx - dd - db, dcy - db, dcx - dd + db, dcy + db); // Left
        btns[15].r.set(dcx + dd - db, dcy - db, dcx + dd + db, dcy + db); // Right

        for (Btn btn : btns) {
            if (btn.offX != 0f || btn.offY != 0f) {
                shiftRect(btn.r, btn.offX * w, btn.offY * h, w, h);
            }
        }

        /* Top-right controls: [⚙] [Pad] */
        toggle.set(w - u * 2.0f, u * 0.4f, w - u * 0.4f, u * 1.2f);
        gearBtn.set(w - u * 3.15f, u * 0.4f, w - u * 2.2f, u * 1.2f);
        editDoneBtn.set(w / 2f + u * 2.8f, u * 0.35f, w / 2f + u * 4.7f, u * 1.15f);

        /* Quick Settings Drawer panel */
        float dw = Math.min(w * 0.44f, u * 8.2f);
        float dh = Math.min(h - u * 1.6f, u * 9.8f);
        float dl = w - dw - u * 0.4f;
        float dt = u * 1.35f;
        drawerRect.set(dl, dt, dl + dw, dt + dh);
        drawerClose.set(drawerRect.right - u * 1.1f, drawerRect.top + u * 0.2f,
                        drawerRect.right - u * 0.25f, drawerRect.top + u * 0.95f);
        float headerH = u * 1.15f;
        float pad = u * 0.22f;
        float rowH = (dh - headerH - pad * (drawerRows.length + 1)) / drawerRows.length;
        for (int i = 0; i < drawerRows.length; i++) {
            float ry0 = dt + headerH + pad + i * (rowH + pad);
            drawerRows[i].set(dl + u * 0.35f, ry0, dl + dw - u * 0.35f, ry0 + rowH);
        }

        text.setTextSize(u * 0.38f * Math.min(sc, 1.15f));
        smallText.setTextSize(u * 0.35f);
        leftText.setTextSize(u * 0.35f);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        viewW = w;
        viewH = h;
        recomputeLayout();
    }

    private int alpha(int base) {
        return Math.max(12, Math.min(255, Math.round(base * touchOpacity)));
    }

    private String rumbleLabel() {
        if (rumbleMode == 1) return "Gamepad";
        if (rumbleMode == 2) return "Phone";
        if (rumbleMode == 0) return "Off";
        return "Pad + Phone";
    }

    private String casLabel() {
        if (casSharpen < 0.05f) return "Off";
        if (casSharpen < 0.50f) return "Low (35%)";
        if (casSharpen < 0.80f) return "Medium (65%)";
        return "Crisp (90%)";
    }

    @Override protected void onDraw(Canvas cv) {
        /* Top-left live FPS + DXVK pill */
        if (showFpsOverlay) {
            int fps10 = 0;
            String dxvk = "";
            try {
                fps10 = ForestActivity.nativeGetFpsTenths();
                dxvk = ForestActivity.nativeGetDxvkName();
            } catch (Throwable ignored) { }
            String label = String.format(Locale.US, "%.1f FPS · DXVK %s", fps10 / 10.0f, dxvk != null ? dxvk : "?");
            float tw = smallText.measureText(label);
            float u = Math.min(viewW, viewH) / 12f;
            float pillTop = prefs.getBoolean(Launcher.PREF_FPS_HUD, false) ? u * 1.12f : u * 0.38f;
            RectF pill = new RectF(u * 0.4f, pillTop, u * 0.95f + tw, pillTop + u * 0.72f);
            fill.setColor(Color.argb(145, 14, 22, 18));
            stroke.setColor(Color.argb(165, 112, 198, 126));
            cv.drawRoundRect(pill, 12, 12, fill);
            cv.drawRoundRect(pill, 12, 12, stroke);
            smallText.setColor(Color.argb(240, 238, 246, 238));
            cv.drawText(label, pill.centerX(), pill.centerY() + smallText.getTextSize() / 3f, smallText);
        }

        /* Top-right buttons: [⚙] [Pad] */
        fill.setColor(drawerOpen ? Color.argb(190, 78, 168, 96) : Color.argb(105, 0, 0, 0));
        stroke.setColor(Color.argb(180, 255, 255, 255));
        cv.drawRoundRect(gearBtn, 12, 12, fill);
        cv.drawRoundRect(gearBtn, 12, 12, stroke);
        smallText.setColor(Color.argb(235, 255, 255, 255));
        cv.drawText("⚙", gearBtn.centerX(), gearBtn.centerY() + smallText.getTextSize() / 3f, smallText);

        fill.setColor(Color.argb(105, 0, 0, 0));
        cv.drawRoundRect(toggle, 12, 12, fill);
        cv.drawRoundRect(toggle, 12, 12, stroke);
        cv.drawText(shown ? "Pad ✕" : "Pad", toggle.centerX(), toggle.centerY() + smallText.getTextSize() / 3f, smallText);

        /* Optional virtual menu cursor for physical controllers */
        if (vcx >= 0f && vcy >= 0f) {
            RectF gb = currentGameBounds();
            float px = gb.left + vcx * gb.width(), py = gb.top + vcy * gb.height();
            float r = Math.max(12f, Math.min(gb.width(), gb.height()) * 0.014f);
            fill.setColor(Color.argb(190, 255, 224, 64));
            cv.drawCircle(px, py, r * 0.45f, fill);
            fill.setColor(Color.argb(80, 0, 0, 0));
            cv.drawCircle(px, py, r, fill);
            cv.drawCircle(px, py, r, stroke);
        }

        if (active() || editMode) {
            int sColor = editMode ? Color.argb(230, 255, 196, 64) : Color.argb(alpha(185), 255, 255, 255);
            stroke.setColor(sColor);
            text.setColor(Color.argb(alpha(235), 255, 255, 255));

            /* Left Stick */
            fill.setColor(Color.argb(alpha(64), 255, 255, 255));
            cv.drawCircle(stickCx, stickCy, stickR, fill);
            cv.drawCircle(stickCx, stickCy, stickR, stroke);
            float lkx = stickCx + lx * stickR, lky = stickCy - ly * stickR;
            fill.setColor(Color.argb(alpha(150), 255, 255, 255));
            cv.drawCircle(lkx, lky, stickR * 0.4f, fill);
            cv.drawText("L", lkx, lky + text.getTextSize() / 3f, text);

            /* Right Stick */
            fill.setColor(Color.argb(alpha(64), 255, 255, 255));
            cv.drawCircle(rStickCx, rStickCy, rStickR, fill);
            cv.drawCircle(rStickCx, rStickCy, rStickR, stroke);
            float rkx = rStickCx + rx * rStickR, rky = rStickCy - ry * rStickR;
            fill.setColor(Color.argb(alpha(150), 255, 255, 255));
            cv.drawCircle(rkx, rky, rStickR * 0.4f, fill);
            cv.drawText("R", rkx, rky + text.getTextSize() / 3f, text);

            for (int i = 0; i < btns.length; i++) {
                Btn b = btns[i];
                boolean down = !editMode && (held & b.bits) != 0;
                boolean dragging = editMode && dragTarget == i;
                fill.setColor(dragging ? Color.argb(190, 255, 165, 32)
                        : down ? Color.argb(alpha(180), 112, 198, 126)
                        : Color.argb(alpha(80), 0, 0, 0));
                if (b.round) { cv.drawOval(b.r, fill); cv.drawOval(b.r, stroke); }
                else { cv.drawRoundRect(b.r, 14, 14, fill); cv.drawRoundRect(b.r, 14, 14, stroke); }
                cv.drawText(b.label, b.r.centerX(), b.r.centerY() + text.getTextSize() / 3f, text);
            }
        }

        if (editMode) {
            float u = Math.min(viewW, viewH) / 12f;
            RectF banner = new RectF(viewW / 2f - u * 4.5f, u * 1.32f, viewW / 2f + u * 4.5f, u * 2.02f);
            fill.setColor(Color.argb(200, 18, 26, 20));
            stroke.setColor(Color.argb(235, 255, 196, 64));
            cv.drawRoundRect(banner, 14, 14, fill);
            cv.drawRoundRect(banner, 14, 14, stroke);
            smallText.setColor(Color.argb(245, 255, 214, 102));
            cv.drawText("EDIT LAYOUT — Drag any stick or button", banner.centerX(), banner.centerY() + smallText.getTextSize() / 3f, smallText);

            fill.setColor(Color.argb(220, 48, 168, 84));
            stroke.setColor(Color.argb(240, 255, 255, 255));
            cv.drawRoundRect(editDoneBtn, 12, 12, fill);
            cv.drawRoundRect(editDoneBtn, 12, 12, stroke);
            smallText.setColor(Color.WHITE);
            cv.drawText("Done", editDoneBtn.centerX(), editDoneBtn.centerY() + smallText.getTextSize() / 3f, smallText);
        }

        if (drawerOpen) {
            drawQuickDrawer(cv);
        }
    }

    private void drawQuickDrawer(Canvas cv) {
        fill.setColor(Color.argb(228, 14, 22, 18));
        stroke.setColor(Color.argb(210, 112, 198, 126));
        cv.drawRoundRect(drawerRect, 20, 20, fill);
        cv.drawRoundRect(drawerRect, 20, 20, stroke);

        String dxvk = "";
        try { dxvk = ForestActivity.nativeGetDxvkName(); } catch (Throwable ignored) { }
        float u = Math.min(viewW, viewH) / 12f;
        leftText.setColor(Color.rgb(138, 220, 152));
        cv.drawText("Quick Settings  ·  DXVK " + dxvk, drawerRect.left + u * 0.4f, drawerRect.top + u * 0.72f, leftText);

        fill.setColor(Color.argb(150, 42, 60, 48));
        stroke.setColor(Color.argb(170, 255, 255, 255));
        cv.drawRoundRect(drawerClose, 10, 10, fill);
        cv.drawRoundRect(drawerClose, 10, 10, stroke);
        smallText.setColor(Color.WHITE);
        cv.drawText("✕", drawerClose.centerX(), drawerClose.centerY() + smallText.getTextSize() / 3f, smallText);

        String[] labels = {
            "Edit Touch Layout:  " + (editMode ? "Editing..." : "Tap to Drag"),
            "Reset Touch Layout",
            String.format(Locale.US, "Touch Opacity:  %d%%", Math.round(touchOpacity * 100f)),
            String.format(Locale.US, "Touch Scale:  %.2f×", touchScale),
            String.format(Locale.US, "Mouse / Look Sens:  %.2f×", mouseSens),
            "AMD CAS Sharpness:  " + casLabel(),
            "Rumble:  " + rumbleLabel(),
            "FPS Overlay:  " + (showFpsOverlay ? "On" : "Off"),
        };
        for (int i = 0; i < drawerRows.length; i++) {
            RectF rr = drawerRows[i];
            fill.setColor(i == 0 && editMode ? Color.argb(190, 196, 132, 24) : Color.argb(155, 30, 44, 34));
            stroke.setColor(Color.argb(110, 255, 255, 255));
            cv.drawRoundRect(rr, 12, 12, fill);
            cv.drawRoundRect(rr, 12, 12, stroke);
            leftText.setColor(Color.rgb(236, 244, 236));
            cv.drawText(labels[i], rr.left + u * 0.35f, rr.centerY() + leftText.getTextSize() / 3f, leftText);
        }
    }

    private float nextStep(float cur, float[] steps) {
        int best = 0;
        float bestD = 999f;
        for (int i = 0; i < steps.length; i++) {
            float d = Math.abs(cur - steps[i]);
            if (d < bestD) { bestD = d; best = i; }
        }
        return steps[(best + 1) % steps.length];
    }

    private void handleDrawerTap(float x, float y) {
        if (!drawerRect.contains(x, y) || drawerClose.contains(x, y)) {
            drawerOpen = false;
            if (gameSurface != null) gameSurface.requestFocus();
            invalidate();
            return;
        }
        for (int i = 0; i < drawerRows.length; i++) {
            if (!drawerRows[i].contains(x, y)) continue;
            switch (i) {
            case 0:
                editMode = !editMode;
                if (editMode) { shown = true; drawerOpen = false; release(); }
                break;
            case 1:
                resetLayout();
                break;
            case 2:
                touchOpacity = nextStep(touchOpacity, OPACITIES);
                prefs.edit().putFloat(Launcher.PREF_TOUCH_OPACITY, touchOpacity).apply();
                break;
            case 3:
                touchScale = nextStep(touchScale, SCALES);
                prefs.edit().putFloat(Launcher.PREF_TOUCH_SCALE, touchScale).apply();
                recomputeLayout();
                break;
            case 4:
                mouseSens = nextStep(mouseSens, SENS_STEPS);
                prefs.edit().putFloat(Launcher.PREF_MOUSE_SENS, mouseSens).apply();
                try { ForestActivity.nativeSetMouseSens(mouseSens); } catch (Throwable ignored) { }
                break;
            case 5:
                casSharpen = nextStep(casSharpen, CAS_STEPS);
                prefs.edit().putFloat(Launcher.PREF_CAS_SHARPEN, casSharpen).apply();
                try { ForestActivity.nativeSetCasSharpen(casSharpen); } catch (Throwable ignored) { }
                break;
            case 6:
                rumbleMode = (rumbleMode == 3) ? 1 : (rumbleMode == 1) ? 2 : (rumbleMode == 2) ? 0 : 3;
                prefs.edit().putInt(Launcher.PREF_RUMBLE, rumbleMode).apply();
                try { ForestActivity.nativeSetRumbleMode(rumbleMode); } catch (Throwable ignored) { }
                break;
            case 7:
                showFpsOverlay = !showFpsOverlay;
                prefs.edit().putBoolean(PREF_FPS_OVERLAY, showFpsOverlay).apply();
                break;
            }
            invalidate();
            return;
        }
    }

    private int hit(float x, float y) {
        if (gearBtn.contains(x, y)) return -5;
        if (toggle.contains(x, y)) return -3;
        if (!active() && !editMode) return Integer.MIN_VALUE;
        float dx = x - stickCx, dy = y - stickCy;
        if (dx * dx + dy * dy < stickR * stickR * (editMode ? 1.25f : 1.9f)) return -1;
        float rdx = x - rStickCx, rdy = y - rStickCy;
        if (rdx * rdx + rdy * rdy < rStickR * rStickR * (editMode ? 1.25f : 1.9f)) return -4;
        for (int i = 0; i < btns.length; i++) {
            RectF r = new RectF(btns[i].r);
            r.inset(-r.width() * 0.14f, -r.height() * 0.14f);
            if (r.contains(x, y)) return i;
        }
        if (x > getWidth() * 0.40f && y > getHeight() * 0.20f) return -2;
        return Integer.MIN_VALUE;
    }

    private static boolean isMouseEvent(MotionEvent e) {
        int src = e.getSource();
        if ((src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK)
            return false;
        if ((src & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                || (src & InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE)
            return true;
        return e.getPointerCount() > 0 && e.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE;
    }

    private void syncMouseButtons(int cur) {
        int diff = cur ^ lastMouseBtns;
        if (diff == 0) return;
        lastMouseBtns = cur;
        if ((diff & MotionEvent.BUTTON_PRIMARY) != 0)
            ForestActivity.nativeMouseButton(1, (cur & MotionEvent.BUTTON_PRIMARY) != 0);
        if ((diff & MotionEvent.BUTTON_SECONDARY) != 0)
            ForestActivity.nativeMouseButton(2, (cur & MotionEvent.BUTTON_SECONDARY) != 0);
        if ((diff & MotionEvent.BUTTON_TERTIARY) != 0)
            ForestActivity.nativeMouseButton(3, (cur & MotionEvent.BUTTON_TERTIARY) != 0);
        if ((diff & MotionEvent.BUTTON_BACK) != 0)
            ForestActivity.nativeMouseButton(4, (cur & MotionEvent.BUTTON_BACK) != 0);
        if ((diff & MotionEvent.BUTTON_FORWARD) != 0)
            ForestActivity.nativeMouseButton(5, (cur & MotionEvent.BUTTON_FORWARD) != 0);
    }

    public boolean handleCapturedPointerEvent(MotionEvent e) {
        int a = e.getActionMasked();
        switch (a) {
        case MotionEvent.ACTION_MOVE:
        case MotionEvent.ACTION_HOVER_MOVE: {
            float dx = e.getX(), dy = e.getY();
            if (dx != 0f || dy != 0f) ForestActivity.nativeMouseMove(dx, dy, true);
            syncMouseButtons(e.getButtonState());
            return true;
        }
        case MotionEvent.ACTION_BUTTON_PRESS:
        case MotionEvent.ACTION_BUTTON_RELEASE:
        case MotionEvent.ACTION_DOWN:
        case MotionEvent.ACTION_UP: {
            syncMouseButtons(e.getButtonState());
            return true;
        }
        case MotionEvent.ACTION_SCROLL: {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0f) ForestActivity.nativeMouseWheel(Math.round(v * 120f));
            return true;
        }
        default:
            syncMouseButtons(e.getButtonState());
            return true;
        }
    }

    @Override public boolean onGenericMotionEvent(MotionEvent e) {
        if (isMouseEvent(e)) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_HOVER_MOVE) {
                RectF gb = currentGameBounds();
                float nx = Math.max(0f, Math.min(1f, (e.getX() - gb.left) / gb.width()));
                float ny = Math.max(0f, Math.min(1f, (e.getY() - gb.top) / gb.height()));
                ForestActivity.nativeMouseMove(nx, ny, false);
                return true;
            }
            if (a == MotionEvent.ACTION_SCROLL) {
                float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (v != 0f) ForestActivity.nativeMouseWheel(Math.round(v * 120f));
                return true;
            }
            if (a == MotionEvent.ACTION_BUTTON_PRESS || a == MotionEvent.ACTION_BUTTON_RELEASE) {
                if (a == MotionEvent.ACTION_BUTTON_PRESS) ensureMouseCapture();
                syncMouseButtons(e.getButtonState());
                return true;
            }
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (isMouseEvent(e)) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                if (gearBtn.contains(e.getX(), e.getY())) {
                    drawerOpen = !drawerOpen;
                    invalidate();
                    return true;
                }
                if (drawerOpen) { handleDrawerTap(e.getX(), e.getY()); return true; }
                if (toggle.contains(e.getX(), e.getY())) {
                    shown = !shown; release(); invalidate(); return true;
                }
                ensureMouseCapture();
            }
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_UP
                    || a == MotionEvent.ACTION_BUTTON_PRESS || a == MotionEvent.ACTION_BUTTON_RELEASE) {
                int bs = e.getButtonState();
                if (a == MotionEvent.ACTION_DOWN && bs == 0) bs = MotionEvent.BUTTON_PRIMARY;
                syncMouseButtons(bs);
            } else if (a == MotionEvent.ACTION_MOVE) {
                RectF gb = currentGameBounds();
                float nx = Math.max(0f, Math.min(1f, (e.getX() - gb.left) / gb.width()));
                float ny = Math.max(0f, Math.min(1f, (e.getY() - gb.top) / gb.height()));
                ForestActivity.nativeMouseMove(nx, ny, false);
                syncMouseButtons(e.getButtonState());
            } else if (a == MotionEvent.ACTION_CANCEL) {
                syncMouseButtons(0);
            }
            return true;
        }

        int a = e.getActionMasked(), idx = e.getActionIndex(), id = e.getPointerId(idx);

        if (drawerOpen) {
            if (a == MotionEvent.ACTION_DOWN) {
                if (gearBtn.contains(e.getX(idx), e.getY(idx))) {
                    drawerOpen = false;
                    if (gameSurface != null) gameSurface.requestFocus();
                    invalidate();
                } else {
                    handleDrawerTap(e.getX(idx), e.getY(idx));
                }
            }
            return true;
        }

        if (editMode) {
            float tx = e.getX(idx), ty = e.getY(idx);
            if (a == MotionEvent.ACTION_DOWN) {
                if (editDoneBtn.contains(tx, ty) || toggle.contains(tx, ty)) {
                    editMode = false;
                    dragTarget = -99;
                    saveLayout();
                    if (gameSurface != null) gameSurface.requestFocus();
                    invalidate();
                    return true;
                }
                if (gearBtn.contains(tx, ty)) {
                    drawerOpen = true;
                    dragTarget = -99;
                    saveLayout();
                    invalidate();
                    return true;
                }
                int h = hit(tx, ty);
                if (h == -1 || h == -4 || h >= 0) {
                    dragTarget = h;
                    dragLastX = tx;
                    dragLastY = ty;
                    invalidate();
                }
            } else if (a == MotionEvent.ACTION_MOVE && dragTarget != -99 && viewW > 0 && viewH > 0) {
                float dx = (e.getX() - dragLastX) / viewW;
                float dy = (e.getY() - dragLastY) / viewH;
                dragLastX = e.getX();
                dragLastY = e.getY();
                if (dragTarget == -1) {
                    lStickOffX = Math.max(-0.85f, Math.min(0.85f, lStickOffX + dx));
                    lStickOffY = Math.max(-0.85f, Math.min(0.85f, lStickOffY + dy));
                } else if (dragTarget == -4) {
                    rStickOffX = Math.max(-0.85f, Math.min(0.85f, rStickOffX + dx));
                    rStickOffY = Math.max(-0.85f, Math.min(0.85f, rStickOffY + dy));
                } else if (dragTarget >= 0 && dragTarget < btns.length) {
                    btns[dragTarget].offX = Math.max(-0.85f, Math.min(0.85f, btns[dragTarget].offX + dx));
                    btns[dragTarget].offY = Math.max(-0.85f, Math.min(0.85f, btns[dragTarget].offY + dy));
                }
                recomputeLayout();
                invalidate();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                if (dragTarget != -99) {
                    dragTarget = -99;
                    saveLayout();
                    invalidate();
                }
            }
            return true;
        }

        switch (a) {
        case MotionEvent.ACTION_DOWN: case MotionEvent.ACTION_POINTER_DOWN: {
            int h = hit(e.getX(idx), e.getY(idx));
            if (h == Integer.MIN_VALUE) return a != MotionEvent.ACTION_DOWN || owner.size() > 0;
            if (h == -5) {
                drawerOpen = true;
                release();
                invalidate();
                return true;
            }
            if (h == -3) { shown = !shown; release(); invalidate(); return true; }
            owner.put(id, h);
            if (h == -2) { rsX0 = lookX = e.getX(idx); rsY0 = lookY = e.getY(idx); rsT0 = e.getEventTime(); rsMoved = false; }
            if (h >= 0) { held |= btns[h].bits; send(); }
            move(e);
            return true;
        }
        case MotionEvent.ACTION_MOVE:
            move(e);
            return true;
        case MotionEvent.ACTION_UP: case MotionEvent.ACTION_POINTER_UP: case MotionEvent.ACTION_CANCEL: {
            Integer h = owner.get(id);
            owner.remove(id);
            if (a == MotionEvent.ACTION_CANCEL || a == MotionEvent.ACTION_UP) owner.clear();
            if (h != null) {
                if (h == -1) { lx = 0; ly = 0; }
                if (h == -4) { rx = 0; ry = 0; }
                if (h == -2) {
                    if (!rsMoved && e.getEventTime() - rsT0 < 300) {
                        RectF gb = currentGameBounds();
                        float nx = Math.max(0f, Math.min(1f, (e.getX(idx) - gb.left) / gb.width()));
                        float ny = Math.max(0f, Math.min(1f, (e.getY(idx) - gb.top) / gb.height()));
                        ForestActivity.nativeTap(nx, ny);
                    }
                }
                if (h >= 0) held &= ~btns[h].bits;
            }
            if (owner.size() == 0) { held = 0; lx = ly = rx = ry = 0; }
            send();
            return true;
        }
        }
        return true;
    }

    private void move(MotionEvent e) {
        boolean padChanged = false;
        for (int i = 0; i < e.getPointerCount(); i++) {
            Integer h = owner.get(e.getPointerId(i));
            if (h == null) continue;
            float x = e.getX(i), y = e.getY(i);
            if (h == -1) {
                float dx = (x - stickCx) / stickR, dy = (y - stickCy) / stickR, m = (float) Math.hypot(dx, dy);
                if (m > 1) { dx /= m; dy /= m; }
                if (dx != lx || -dy != ly) { lx = dx; ly = -dy; padChanged = true; }
            } else if (h == -4) {
                float dx = (x - rStickCx) / rStickR, dy = (y - rStickCy) / rStickR, m = (float) Math.hypot(dx, dy);
                if (m > 1) { dx /= m; dy /= m; }
                if (dx != rx || -dy != ry) { rx = dx; ry = -dy; padChanged = true; }
            } else if (h == -2) {
                if (Math.hypot(x - rsX0, y - rsY0) > Math.max(stickR * 0.15f, 12f)) rsMoved = true;
                if (rsMoved) ForestActivity.nativeLook((x - lookX) * LOOK_GAIN / getWidth(), (y - lookY) * LOOK_GAIN / getHeight());
                lookX = x; lookY = y;
            }
        }
        if (padChanged) send();
    }

    private void release() { owner.clear(); held = 0; lx = ly = rx = ry = 0; send(); }

    private void send() {
        ForestActivity.nativeSetPad(held & 0xFFFF, (held & LT) != 0 ? 255 : 0, (held & RT) != 0 ? 255 : 0,
                (int) (lx * 32767), (int) (ly * 32767), (int) (rx * 32767), (int) (ry * 32767));
        invalidate();
    }
}
