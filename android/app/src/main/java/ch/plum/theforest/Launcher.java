package ch.plum.theforest;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Start screen: where the game data is, importing it, display / tuning / Vulkan driver / log viewer, and starting the game. */
public class Launcher extends Activity {
    private static final int PICK_FOLDER = 1, PICK_PACK = 2, PICK_DRIVER = 3;
    static final String PREFS = "theforest";
    static final String PREF_FULL_RES = "full_res";
    static final String PREF_RES_PRESET = "res_preset";
    static final String RES_540P = "540p";
    static final String RES_640P = "640p";
    static final String RES_720P = "720p";
    static final String RES_900P = "900p";
    static final String RES_1080P = "1080p";
    static final String RES_NATIVE = "native";
    static final String PREF_ASPECT_MODE = "aspect_mode";
    static final String ASPECT_FULL = "full";
    static final String ASPECT_16_9 = "16_9";
    static final String PREF_FPS_HUD = "fps_hud";
    static final String PREF_ADRENO_TURBO = "adreno_turbo";
    static final String PREF_PERF_LOG = "perf_log";
    static final String PREF_DXVK_THREADS = "dxvk_threads";
    static final String DXVK_THREADS_DEFAULT = "2";
    static final String DXVK_THREADS_FAST = "4";
    static final String PREF_CPU_WORKERS = "cpu_workers";
    static final String CPU_WORKERS_COOL = "4";
    static final String CPU_WORKERS_MAX = "6";
    static final String PREF_FPS_CAP = "fps_cap";
    static final String FPS_CAP_60 = "60";
    static final String FPS_CAP_48 = "48";
    static final String FPS_CAP_45 = "45";
    static final String FPS_CAP_30 = "30";
    static final String FPS_CAP_OFF = "0";
    static final String PREF_DXVK_VER = "dxvk_ver";
    static final String DXVK_VER_192 = "1.9.2";
    static final String DXVK_VER_269 = "2.6.9";
    static final String PREF_DXVK_ASYNC = "dxvk_async";
    static final String DXVK_ASYNC_GPL = "gpl_async";
    static final String DXVK_ASYNC_ONLY = "async";
    static final String DXVK_ASYNC_OFF = "off";
    static final String PREF_FRAME_QUEUE = "frame_queue";
    static final String PREF_TBDR_SAFE = "tbdr_safe";
    static final String PREF_CAS_SHARPEN = "cas_sharpen";
    static final String PREF_FP16_FRAG = "fp16_frag";
    static final String PREF_VRAM_MB = "vram_mb";
    static final String PREF_RUMBLE = "rumble_mode";
    static final String PREF_TOUCH_OPACITY = "touch_opacity";
    static final String PREF_TOUCH_SCALE = "touch_scale";
    static final String PREF_MOUSE_SENS = "mouse_sens";

    static String resolveResPreset(SharedPreferences prefs) {
        String p = prefs.getString(PREF_RES_PRESET, null);
        if (p != null && !p.isEmpty()) return p;
        return prefs.getBoolean(PREF_FULL_RES, false) ? RES_NATIVE : RES_720P;
    }
    private TextView status, driverLabel, driverWarn;
    private ProgressBar bar;
    private Button play, importBtn, packBtn, clearJitBtn, clearCacheBtn, importDriverBtn, clearDriverBtn;
    private Spinner driverSpinner;
    private final List<String> driverModeKeys = new ArrayList<>();
    private boolean updatingDriverUi;
    private String detectedGpu = "";
    private android.os.ParcelFileDescriptor packFd;
    private GameImporter importer;
    private final Handler ui = new Handler(Looper.getMainLooper());

    static File importDir(Activity a) { return new File(a.getExternalFilesDir(null), "game"); }
    static File obbDir(Activity a) { return a.getObbDir(); }
    static File gameDir(Activity a) {
        File imp = importDir(a);
        if (GameImporter.installed(imp)) return imp;
        File obb = obbDir(a);
        if (obb != null && GameImporter.installed(obb)) return obb;
        return imp;
    }
    static File userDir(Activity a) { return new File(a.getExternalFilesDir(null), "user"); }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) sum += dirSize(c);
        return sum;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteTree(c);
        f.delete();
    }

    private void updateJitCacheButton() {
        if (clearJitBtn != null) {
            long bytes = dirSize(new File(userDir(this), "jit_cache"));
            String sz = bytes > 0
                    ? String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
                    : getString(R.string.status_jit_cache_empty);
            clearJitBtn.setText(getString(R.string.btn_clear_jit_cache, sz));
            clearJitBtn.setEnabled(bytes > 0);
        }
        if (clearCacheBtn != null) {
            File u = userDir(this);
            long bytes = dirSize(new File(u, "dxvk269_cache"))
                    + dirSize(new File(u, "mesa_cache"))
                    + dirSize(new File(getCacheDir(), "mesa_cache"));
            File[] files = u.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && (f.getName().endsWith(".dxvk-cache") || f.getName().endsWith(".vkcache")))
                        bytes += f.length();
                }
            }
            String sz = bytes > 0
                    ? String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
                    : getString(R.string.status_jit_cache_empty);
            clearCacheBtn.setText(getString(R.string.btn_clear_cache, sz));
            clearCacheBtn.setEnabled(bytes > 0);
        }
    }

    /** Extract bundled open-source Mono 4.8 BCL DLLs into userDir/mono_bcl (refreshed on APK update). */
    static void ensureMonoBcl(Context ctx, File userDir) {
        File dst = new File(userDir, "mono_bcl");
        dst.mkdirs();
        try {
            long apkTs = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
            File stamp = new File(dst, ".apk_ts_" + apkTs);
            boolean refresh = !stamp.isFile();
            AssetManager am = ctx.getAssets();
            String[] names = am.list("mono_bcl");
            if (names == null) return;
            byte[] buf = new byte[65536];
            for (String n : names) {
                File out = new File(dst, n);
                if (!refresh && out.isFile() && out.length() > 0) continue;
                try (InputStream in = am.open("mono_bcl/" + n);
                     OutputStream os = new FileOutputStream(out)) {
                    int k;
                    while ((k = in.read(buf)) > 0) os.write(buf, 0, k);
                }
            }
            if (refresh) {
                File[] old = dst.listFiles();
                if (old != null) for (File f : old) if (f.getName().startsWith(".apk_ts_")) f.delete();
                try (FileOutputStream os = new FileOutputStream(stamp)) { os.write('1'); }
            }
        } catch (Exception e) {
            Log.e("TheForest", "ensureMonoBcl failed: " + e.getMessage());
        }
    }

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        importDir(this).mkdirs();
        userDir(this).mkdirs();
        ensureMonoBcl(this, userDir(this));
        QualityPreset.ensureDefault(this, userDir(this));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(32), dp(28), dp(32), dp(28));
        col.setBackgroundColor(Color.rgb(14, 22, 18));

        TextView title = new TextView(this);
        title.setText("PROJECT PENINSULA");
        title.setTextColor(Color.rgb(225, 232, 220));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);
        TextView credit = new TextView(this);
        credit.setText("Modified and Enhanced by XHYN_PH");
        credit.setTextColor(Color.rgb(138, 220, 152));
        credit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        credit.setPaintFlags(credit.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        credit.setPadding(0, dp(2), 0, dp(4));
        credit.setOnClickListener(v -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com/@xhyn_ph"))); }
            catch (Throwable ignored) { }
        });
        col.addView(credit);
        TextView sub = new TextView(this);
        sub.setText(getString(BuildConfig.LAZY_JIT ? R.string.subtitle_lazy : R.string.subtitle_aot, BuildConfig.VERSION_NAME));
        sub.setTextColor(Color.rgb(155, 180, 160));
        sub.setPadding(0, 0, 0, dp(20));
        col.addView(sub);

        status = new TextView(this);
        status.setTextColor(Color.rgb(230, 235, 230));
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        status.setPadding(0, 0, 0, dp(12));
        col.addView(status);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setVisibility(View.GONE);
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        play = new Button(this);
        play.setText(R.string.btn_play);
        play.setOnClickListener(v -> startGame());
        importBtn = new Button(this);
        importBtn.setText(R.string.btn_import_folder);
        importBtn.setOnClickListener(v -> pickFolder());
        packBtn = new Button(this);
        packBtn.setText(R.string.btn_import_pack);
        packBtn.setOnClickListener(v -> pickPack());
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(play, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f));
        row.addView(importBtn, wp);
        row.addView(packBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        col.addView(row);

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        TextView dispLabel = new TextView(this);
        dispLabel.setText(R.string.disp_label);
        dispLabel.setTextColor(Color.rgb(195, 215, 200));
        dispLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dispLabel.setPadding(dp(4), dp(14), 0, dp(4));
        col.addView(dispLabel);

        LinearLayout dispRow = new LinearLayout(this);
        dispRow.setOrientation(LinearLayout.HORIZONTAL);
        final String[] resKeys = { RES_540P, RES_640P, RES_720P, RES_900P, RES_1080P, RES_NATIVE };
        Spinner resSpinner = new Spinner(this);
        ArrayAdapter<String> resAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.res_opt_540p), getString(R.string.res_opt_640p),
                        getString(R.string.res_opt_720p), getString(R.string.res_opt_900p),
                        getString(R.string.res_opt_1080p), getString(R.string.res_opt_native)));
        resAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        resSpinner.setAdapter(resAdapter);
        String curRes = resolveResPreset(prefs);
        int resSel = 0;
        for (int i = 0; i < resKeys.length; i++) if (resKeys[i].equals(curRes)) resSel = i;
        resSpinner.setSelection(resSel, false);
        resSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < resKeys.length) {
                    prefs.edit()
                            .putString(PREF_RES_PRESET, resKeys[pos])
                            .putBoolean(PREF_FULL_RES, RES_NATIVE.equals(resKeys[pos]))
                            .apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });

        final String[] aspectKeys = { ASPECT_FULL, ASPECT_16_9 };
        Spinner aspectSpinner = new Spinner(this);
        ArrayAdapter<String> aspectAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.aspect_opt_full), getString(R.string.aspect_opt_16_9)));
        aspectAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        aspectSpinner.setAdapter(aspectAdapter);
        String curAspect = prefs.getString(PREF_ASPECT_MODE, ASPECT_FULL);
        aspectSpinner.setSelection(ASPECT_16_9.equals(curAspect) ? 1 : 0, false);
        aspectSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < aspectKeys.length) {
                    prefs.edit().putString(PREF_ASPECT_MODE, aspectKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams resLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams aspLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f);
        aspLp.leftMargin = dp(8);
        dispRow.addView(resSpinner, resLp);
        dispRow.addView(aspectSpinner, aspLp);
        col.addView(dispRow);

        TextView perfLabel = new TextView(this);
        perfLabel.setText(R.string.perf_label);
        perfLabel.setTextColor(Color.rgb(195, 215, 200));
        perfLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        perfLabel.setPadding(dp(4), dp(12), 0, dp(4));
        col.addView(perfLabel);

        LinearLayout perfRow = new LinearLayout(this);
        perfRow.setOrientation(LinearLayout.HORIZONTAL);
        perfRow.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox fpsHudCb = new CheckBox(this);
        fpsHudCb.setText(R.string.cb_fps_hud);
        fpsHudCb.setTextColor(Color.rgb(225, 232, 225));
        fpsHudCb.setChecked(prefs.getBoolean(PREF_FPS_HUD, false));
        fpsHudCb.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(PREF_FPS_HUD, on).apply());
        CheckBox turboCb = new CheckBox(this);
        turboCb.setText(R.string.cb_adreno_turbo);
        turboCb.setTextColor(Color.rgb(225, 232, 225));
        turboCb.setChecked(prefs.getBoolean(PREF_ADRENO_TURBO, false));
        turboCb.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(PREF_ADRENO_TURBO, on).apply());
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        perfRow.addView(fpsHudCb, cbLp);
        perfRow.addView(turboCb, cbLp);
        col.addView(perfRow);

        CheckBox perfLogCb = new CheckBox(this);
        perfLogCb.setText(R.string.cb_perf_log);
        perfLogCb.setTextColor(Color.rgb(225, 232, 225));
        perfLogCb.setChecked(prefs.getBoolean(PREF_PERF_LOG, true));
        perfLogCb.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(PREF_PERF_LOG, on).apply());
        col.addView(perfLogCb);

        CheckBox tbdrCb = new CheckBox(this);
        tbdrCb.setText(R.string.cb_tbdr_safe);
        tbdrCb.setTextColor(Color.rgb(225, 232, 225));
        tbdrCb.setChecked(prefs.getBoolean(PREF_TBDR_SAFE, false));
        tbdrCb.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(PREF_TBDR_SAFE, on).apply());
        col.addView(tbdrCb);

        CheckBox fp16Cb = new CheckBox(this);
        fp16Cb.setText(R.string.cb_fp16_frag);
        fp16Cb.setTextColor(Color.rgb(225, 232, 225));
        fp16Cb.setChecked(prefs.getBoolean(PREF_FP16_FRAG, false));
        fp16Cb.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(PREF_FP16_FRAG, on).apply());
        col.addView(fp16Cb);

        LinearLayout casRow = new LinearLayout(this);
        casRow.setOrientation(LinearLayout.HORIZONTAL);
        casRow.setGravity(Gravity.CENTER_VERTICAL);
        casRow.setPadding(dp(4), dp(4), 0, 0);
        TextView casLabel = new TextView(this);
        casLabel.setText(R.string.cas_label);
        casLabel.setTextColor(Color.rgb(210, 222, 212));
        casLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final float[] casVals = { 0.0f, 0.35f, 0.65f, 0.90f };
        Spinner casSpinner = new Spinner(this);
        ArrayAdapter<String> casAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.cas_off), getString(R.string.cas_low),
                        getString(R.string.cas_med), getString(R.string.cas_crisp)));
        casAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        casSpinner.setAdapter(casAdapter);
        float curCas = prefs.getFloat(PREF_CAS_SHARPEN, 0.0f);
        int casSel = 0;
        float bestCasD = 999f;
        for (int i = 0; i < casVals.length; i++) {
            float d = Math.abs(curCas - casVals[i]);
            if (d < bestCasD) { bestCasD = d; casSel = i; }
        }
        casSpinner.setSelection(casSel, false);
        casSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < casVals.length) {
                    prefs.edit().putFloat(PREF_CAS_SHARPEN, casVals[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams casSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        casSpLp.leftMargin = dp(8);
        casRow.addView(casLabel);
        casRow.addView(casSpinner, casSpLp);
        col.addView(casRow);

        LinearLayout dxvkRow = new LinearLayout(this);
        dxvkRow.setOrientation(LinearLayout.HORIZONTAL);
        dxvkRow.setGravity(Gravity.CENTER_VERTICAL);
        dxvkRow.setPadding(dp(4), dp(4), 0, 0);
        TextView dxvkLabel = new TextView(this);
        dxvkLabel.setText(R.string.dxvk_ver_label);
        dxvkLabel.setTextColor(Color.rgb(210, 222, 212));
        dxvkLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] dxvkKeys = { DXVK_VER_192, DXVK_VER_269 };
        Spinner dxvkSpinner = new Spinner(this);
        ArrayAdapter<String> dxvkAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.dxvk_ver_192), getString(R.string.dxvk_ver_269)));
        dxvkAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        dxvkSpinner.setAdapter(dxvkAdapter);
        String curDxvk = prefs.getString(PREF_DXVK_VER, DXVK_VER_192);
        dxvkSpinner.setSelection(DXVK_VER_269.equals(curDxvk) ? 1 : 0, false);
        dxvkSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < dxvkKeys.length) {
                    prefs.edit().putString(PREF_DXVK_VER, dxvkKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams dxvkSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dxvkSpLp.leftMargin = dp(8);
        dxvkRow.addView(dxvkLabel);
        dxvkRow.addView(dxvkSpinner, dxvkSpLp);
        col.addView(dxvkRow);

        LinearLayout asyncRow = new LinearLayout(this);
        asyncRow.setOrientation(LinearLayout.HORIZONTAL);
        asyncRow.setGravity(Gravity.CENTER_VERTICAL);
        asyncRow.setPadding(dp(4), dp(2), 0, 0);
        TextView asyncLabel = new TextView(this);
        asyncLabel.setText(R.string.dxvk_async_label);
        asyncLabel.setTextColor(Color.rgb(210, 222, 212));
        asyncLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] asyncKeys = { DXVK_ASYNC_GPL, DXVK_ASYNC_ONLY, DXVK_ASYNC_OFF };
        Spinner asyncSpinner = new Spinner(this);
        ArrayAdapter<String> asyncAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.dxvk_async_gpl), getString(R.string.dxvk_async_only), getString(R.string.dxvk_async_off)));
        asyncAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        asyncSpinner.setAdapter(asyncAdapter);
        String curAsync = prefs.getString(PREF_DXVK_ASYNC, DXVK_ASYNC_GPL);
        int asyncSel = 0;
        for (int i = 0; i < asyncKeys.length; i++) if (asyncKeys[i].equals(curAsync)) asyncSel = i;
        asyncSpinner.setSelection(asyncSel, false);
        asyncSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < asyncKeys.length) {
                    prefs.edit().putString(PREF_DXVK_ASYNC, asyncKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams asyncSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        asyncSpLp.leftMargin = dp(8);
        asyncRow.addView(asyncLabel);
        asyncRow.addView(asyncSpinner, asyncSpLp);
        col.addView(asyncRow);

        LinearLayout thRow = new LinearLayout(this);
        thRow.setOrientation(LinearLayout.HORIZONTAL);
        thRow.setGravity(Gravity.CENTER_VERTICAL);
        thRow.setPadding(dp(4), dp(4), 0, 0);
        TextView thLabel = new TextView(this);
        thLabel.setText(R.string.dxvk_threads_label);
        thLabel.setTextColor(Color.rgb(210, 222, 212));
        thLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] threadKeys = { DXVK_THREADS_DEFAULT, DXVK_THREADS_FAST };
        Spinner threadSpinner = new Spinner(this);
        ArrayAdapter<String> thAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.dxvk_threads_2), getString(R.string.dxvk_threads_4)));
        thAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        threadSpinner.setAdapter(thAdapter);
        String curThreads = prefs.getString(PREF_DXVK_THREADS, DXVK_THREADS_DEFAULT);
        threadSpinner.setSelection(DXVK_THREADS_FAST.equals(curThreads) ? 1 : 0, false);
        threadSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < threadKeys.length) {
                    prefs.edit().putString(PREF_DXVK_THREADS, threadKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams thSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        thSpLp.leftMargin = dp(8);
        thRow.addView(thLabel);
        thRow.addView(threadSpinner, thSpLp);
        col.addView(thRow);

        LinearLayout cpuRow = new LinearLayout(this);
        cpuRow.setOrientation(LinearLayout.HORIZONTAL);
        cpuRow.setGravity(Gravity.CENTER_VERTICAL);
        cpuRow.setPadding(dp(4), dp(2), 0, 0);
        TextView cpuLabel = new TextView(this);
        cpuLabel.setText(R.string.cpu_workers_label);
        cpuLabel.setTextColor(Color.rgb(210, 222, 212));
        cpuLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] cpuKeys = { CPU_WORKERS_MAX, CPU_WORKERS_COOL };
        Spinner cpuSpinner = new Spinner(this);
        ArrayAdapter<String> cpuAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.cpu_workers_6), getString(R.string.cpu_workers_4)));
        cpuAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        cpuSpinner.setAdapter(cpuAdapter);
        String curCpu = prefs.getString(PREF_CPU_WORKERS, CPU_WORKERS_MAX);
        cpuSpinner.setSelection(CPU_WORKERS_COOL.equals(curCpu) ? 1 : 0, false);
        cpuSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < cpuKeys.length) {
                    prefs.edit().putString(PREF_CPU_WORKERS, cpuKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams cpuSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cpuSpLp.leftMargin = dp(8);
        cpuRow.addView(cpuLabel);
        cpuRow.addView(cpuSpinner, cpuSpLp);
        col.addView(cpuRow);

        LinearLayout fpsRow = new LinearLayout(this);
        fpsRow.setOrientation(LinearLayout.HORIZONTAL);
        fpsRow.setGravity(Gravity.CENTER_VERTICAL);
        fpsRow.setPadding(dp(4), dp(2), 0, 0);
        TextView fpsLabel = new TextView(this);
        fpsLabel.setText(R.string.fps_cap_label);
        fpsLabel.setTextColor(Color.rgb(210, 222, 212));
        fpsLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] fpsKeys = { FPS_CAP_60, FPS_CAP_48, FPS_CAP_45, FPS_CAP_30, FPS_CAP_OFF };
        Spinner fpsSpinner = new Spinner(this);
        ArrayAdapter<String> fpsAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.fps_cap_60), getString(R.string.fps_cap_48), getString(R.string.fps_cap_45),
                        getString(R.string.fps_cap_30), getString(R.string.fps_cap_off)));
        fpsAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        fpsSpinner.setAdapter(fpsAdapter);
        String curFpsCap = prefs.getString(PREF_FPS_CAP, FPS_CAP_60);
        int fpsSel = 0;
        for (int i = 0; i < fpsKeys.length; i++) if (fpsKeys[i].equals(curFpsCap)) fpsSel = i;
        fpsSpinner.setSelection(fpsSel, false);
        fpsSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < fpsKeys.length) {
                    prefs.edit().putString(PREF_FPS_CAP, fpsKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams fpsSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fpsSpLp.leftMargin = dp(8);
        fpsRow.addView(fpsLabel);
        fpsRow.addView(fpsSpinner, fpsSpLp);
        col.addView(fpsRow);

        LinearLayout fqRow = new LinearLayout(this);
        fqRow.setOrientation(LinearLayout.HORIZONTAL);
        fqRow.setGravity(Gravity.CENTER_VERTICAL);
        fqRow.setPadding(dp(4), dp(2), 0, 0);
        TextView fqLabel = new TextView(this);
        fqLabel.setText(R.string.frame_queue_label);
        fqLabel.setTextColor(Color.rgb(210, 222, 212));
        fqLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final int[] fqVals = { 1, 2, 3 };
        Spinner fqSpinner = new Spinner(this);
        ArrayAdapter<String> fqAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.frame_queue_1), getString(R.string.frame_queue_2), getString(R.string.frame_queue_3)));
        fqAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        fqSpinner.setAdapter(fqAdapter);
        int curFq = prefs.getInt(PREF_FRAME_QUEUE, 1);
        int fqSel = Math.max(0, Math.min(2, curFq - 1));
        fqSpinner.setSelection(fqSel, false);
        fqSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < fqVals.length) {
                    prefs.edit().putInt(PREF_FRAME_QUEUE, fqVals[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams fqSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fqSpLp.leftMargin = dp(8);
        fqRow.addView(fqLabel);
        fqRow.addView(fqSpinner, fqSpLp);
        col.addView(fqRow);

        LinearLayout vramRow = new LinearLayout(this);
        vramRow.setOrientation(LinearLayout.HORIZONTAL);
        vramRow.setGravity(Gravity.CENTER_VERTICAL);
        vramRow.setPadding(dp(4), dp(2), 0, 0);
        TextView vramLabel = new TextView(this);
        vramLabel.setText(R.string.vram_label);
        vramLabel.setTextColor(Color.rgb(210, 222, 212));
        vramLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final String[] vramKeys = { "auto", "2048", "3072", "4096", "6144" };
        Spinner vramSpinner = new Spinner(this);
        ArrayAdapter<String> vramAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.vram_auto), getString(R.string.vram_2048), getString(R.string.vram_3072),
                        getString(R.string.vram_4096), getString(R.string.vram_6144)));
        vramAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        vramSpinner.setAdapter(vramAdapter);
        String curVram = prefs.getString(PREF_VRAM_MB, "auto");
        int vramSel = 0;
        for (int i = 0; i < vramKeys.length; i++) if (vramKeys[i].equals(curVram)) vramSel = i;
        vramSpinner.setSelection(vramSel, false);
        vramSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < vramKeys.length) {
                    prefs.edit().putString(PREF_VRAM_MB, vramKeys[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams vramSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vramSpLp.leftMargin = dp(8);
        vramRow.addView(vramLabel);
        vramRow.addView(vramSpinner, vramSpLp);
        col.addView(vramRow);

        LinearLayout rumRow = new LinearLayout(this);
        rumRow.setOrientation(LinearLayout.HORIZONTAL);
        rumRow.setGravity(Gravity.CENTER_VERTICAL);
        rumRow.setPadding(dp(4), dp(2), 0, 0);
        TextView rumLabel = new TextView(this);
        rumLabel.setText(R.string.rumble_label);
        rumLabel.setTextColor(Color.rgb(210, 222, 212));
        rumLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        final int[] rumVals = { 3, 1, 2, 0 };
        Spinner rumSpinner = new Spinner(this);
        ArrayAdapter<String> rumAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.asList(getString(R.string.rumble_both), getString(R.string.rumble_pad),
                        getString(R.string.rumble_phone), getString(R.string.rumble_off)));
        rumAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        rumSpinner.setAdapter(rumAdapter);
        int curRum = prefs.getInt(PREF_RUMBLE, 3);
        int rumSel = 0;
        for (int i = 0; i < rumVals.length; i++) if (rumVals[i] == curRum) rumSel = i;
        rumSpinner.setSelection(rumSel, false);
        rumSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < rumVals.length) {
                    prefs.edit().putInt(PREF_RUMBLE, rumVals[pos]).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        LinearLayout.LayoutParams rumSpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rumSpLp.leftMargin = dp(8);
        rumRow.addView(rumLabel);
        rumRow.addView(rumSpinner, rumSpLp);
        col.addView(rumRow);

        LinearLayout utilRow = new LinearLayout(this);
        utilRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(10);
        Button presetBtn = new Button(this);
        presetBtn.setText(R.string.btn_mobile_preset);
        presetBtn.setOnClickListener(v -> {
            boolean ok = QualityPreset.applyMobilePreset(userDir(this));
            status.setText(ok ? R.string.status_preset_applied : R.string.status_preset_failed);
        });
        utilRow.addView(presetBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        Button logBtn = new Button(this);
        logBtn.setText(R.string.btn_view_log);
        logBtn.setOnClickListener(v -> showRuntimeLogDialog());
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f);
        llp.leftMargin = dp(8);
        utilRow.addView(logBtn, llp);
        clearCacheBtn = new Button(this);
        clearCacheBtn.setOnClickListener(v -> {
            File u = userDir(this);
            deleteTree(new File(u, "dxvk269_cache"));
            deleteTree(new File(u, "mesa_cache"));
            deleteTree(new File(getCacheDir(), "mesa_cache"));
            File[] files = u.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && (f.getName().endsWith(".dxvk-cache") || f.getName().endsWith(".vkcache")))
                        f.delete();
                }
            }
            updateJitCacheButton();
            status.setText(R.string.status_cache_cleared);
        });
        LinearLayout.LayoutParams clcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clcLp.leftMargin = dp(8);
        utilRow.addView(clearCacheBtn, clcLp);
        if (BuildConfig.LAZY_JIT) {
            clearJitBtn = new Button(this);
            clearJitBtn.setOnClickListener(v -> {
                deleteTree(new File(userDir(this), "jit_cache"));
                updateJitCacheButton();
                status.setText(R.string.status_jit_cache_cleared);
            });
            LinearLayout.LayoutParams jlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            jlp.leftMargin = dp(8);
            utilRow.addView(clearJitBtn, jlp);
        }
        col.addView(utilRow, ulp);

        driverLabel = new TextView(this);
        driverLabel.setText(R.string.drv_label);
        driverLabel.setTextColor(Color.rgb(195, 215, 200));
        driverLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        driverLabel.setPadding(dp(4), dp(14), 0, dp(4));
        col.addView(driverLabel);

        LinearLayout drvRow = new LinearLayout(this);
        drvRow.setOrientation(LinearLayout.HORIZONTAL);
        driverSpinner = new Spinner(this);
        driverSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (updatingDriverUi || pos < 0 || pos >= driverModeKeys.size()) return;
                String mode = driverModeKeys.get(pos);
                AdrenoDriverManager.setMode(Launcher.this, mode);
                if (AdrenoDriverManager.MODE_BUILTIN.equals(mode)) {
                    new Thread(() -> AdrenoDriverManager.ensureBuiltinExtracted(Launcher.this), "drv-builtin").start();
                }
                updateDriverWarning(mode);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        importDriverBtn = new Button(this);
        importDriverBtn.setText(R.string.drv_btn_import);
        importDriverBtn.setOnClickListener(v -> pickDriver());
        clearDriverBtn = new Button(this);
        clearDriverBtn.setText(R.string.drv_btn_clear);
        clearDriverBtn.setOnClickListener(v -> {
            AdrenoDriverManager.clearCustomDriver(this);
            refreshDriverUi();
            status.setText(R.string.drv_status_cleared);
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.1f);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        ilp.leftMargin = dp(8);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(8);
        drvRow.addView(driverSpinner, slp);
        drvRow.addView(importDriverBtn, ilp);
        drvRow.addView(clearDriverBtn, clp);
        col.addView(drvRow);

        driverWarn = new TextView(this);
        driverWarn.setTextColor(Color.rgb(235, 195, 115));
        driverWarn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        driverWarn.setPadding(dp(4), dp(4), 0, 0);
        driverWarn.setVisibility(View.GONE);
        col.addView(driverWarn);

        TextView help = new TextView(this);
        help.setTextColor(Color.rgb(145, 165, 150));
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        help.setPadding(0, dp(20), 0, 0);
        help.setText(getString(R.string.help_text,
                importDir(this).getAbsolutePath(),
                obbDir(this) != null ? obbDir(this).getAbsolutePath() : "Android/obb/ch.plum.theforest",
                userDir(this).getAbsolutePath()));
        col.addView(help);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Color.rgb(14, 22, 18));
        sv.addView(col);
        setContentView(sv);
        refreshDriverUi();
        new Thread(() -> {
            String gpu = AdrenoDriverManager.detectGpuRenderer(this);
            if (!gpu.isEmpty()) ui.post(() -> {
                detectedGpu = gpu;
                if (driverLabel != null) driverLabel.setText(getString(R.string.drv_label_gpu, gpu));
                updateDriverWarning(AdrenoDriverManager.getMode(this));
            });
        }, "gpu-probe").start();
        refresh();
    }

    private void refreshDriverUi() {
        if (driverSpinner == null) return;
        updatingDriverUi = true;
        driverModeKeys.clear();
        List<String> labels = new ArrayList<>();

        driverModeKeys.add(AdrenoDriverManager.MODE_SYSTEM);
        labels.add(getString(R.string.drv_opt_system));

        if (AdrenoDriverManager.hasBuiltinAsset(this)) {
            driverModeKeys.add(AdrenoDriverManager.MODE_BUILTIN);
            labels.add(getString(R.string.drv_opt_builtin));
        }

        boolean hasCustom = AdrenoDriverManager.hasCustomDriver(this);
        if (hasCustom) {
            String name = AdrenoDriverManager.getCustomDisplayName(this);
            if (name.isEmpty()) name = AdrenoDriverManager.getCustomLibraryName(this);
            driverModeKeys.add(AdrenoDriverManager.MODE_CUSTOM);
            labels.add(getString(R.string.drv_opt_custom, name));
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        driverSpinner.setAdapter(adapter);

        String mode = AdrenoDriverManager.getMode(this);
        int sel = driverModeKeys.indexOf(mode);
        if (sel < 0) sel = 0;
        driverSpinner.setSelection(sel, false);
        if (clearDriverBtn != null) clearDriverBtn.setVisibility(hasCustom ? View.VISIBLE : View.GONE);
        updateDriverWarning(mode);
        updatingDriverUi = false;
    }

    private void updateDriverWarning(String mode) {
        if (driverWarn == null) return;
        boolean customMode = !AdrenoDriverManager.MODE_SYSTEM.equals(mode);
        boolean showWarn = customMode && !detectedGpu.isEmpty() && !AdrenoDriverManager.isAdrenoRenderer(detectedGpu);
        driverWarn.setText(R.string.drv_warn_non_adreno);
        driverWarn.setVisibility(showWarn ? View.VISIBLE : View.GONE);
    }

    @Override protected void onResume() {
        super.onResume();
        if (play != null && importer == null) refresh();
    }

    private void refresh() {
        updateJitCacheButton();
        boolean ok = GameImporter.installed(gameDir(this));
        File pack = ok ? null : GameImporter.findPack(obbDir(this), GameImporter.HUB_FALLBACK);
        if (pack != null && importer == null) { unpack(pack, pack::delete); return; }
        play.setEnabled(ok);
        if (ok) {
            String src = getString(gameDir(this).equals(importDir(this))
                    ? R.string.status_source_imported : R.string.status_source_hub);
            status.setText(getString(R.string.status_data_found, src));
        } else {
            status.setText(R.string.status_no_data);
        }
    }

    private void unpack(File pack, Runnable afterwards) {
        play.setEnabled(false);
        importBtn.setEnabled(false);
        packBtn.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        importer = new GameImporter(this, obbDir(this), (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.progress_extracting, file, done / 1e9, total / 1e9, rate));
        }));
        final GameImporter imp = importer;
        final android.os.ParcelFileDescriptor pfd = packFd;
        new Thread(() -> {
            GameImporter.Result r;
            if (pfd != null) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(pfd.getFileDescriptor())) {
                    r = imp.extractPack(fis.getChannel(), afterwards);
                } catch (Exception e) {
                    r = new GameImporter.Result(false, getString(R.string.imp_extract_failed, String.valueOf(e.getMessage())));
                }
            } else {
                r = imp.extractPack(pack, afterwards);
            }
            final GameImporter.Result res = r;
            ui.post(() -> {
                importer = null;
                if (packFd != null) { try { packFd.close(); } catch (Exception ignored) { } packFd = null; }
                bar.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                packBtn.setEnabled(true);
                boolean ok = GameImporter.installed(gameDir(this));
                play.setEnabled(ok);
                status.setText(ok ? getString(R.string.status_ready_to_play, res.message) : res.message);
            });
        }, "unpack").start();
    }

    private void showRuntimeLogDialog() {
        File logFile = new File(userDir(this), "runtime.log");
        File logsDir = new File(userDir(this), "logs");
        File[] archived = logsDir.isDirectory() ? logsDir.listFiles((d, nm) -> nm.startsWith("runtime_") && nm.endsWith(".log")) : null;
        int archivedCount = archived != null ? archived.length : 0;
        String content;
        if (!logFile.isFile() || logFile.length() == 0) {
            content = getString(R.string.log_empty);
        } else {
            final int maxBytes = 64 * 1024;
            try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
                long len = raf.length();
                long start = Math.max(0, len - maxBytes);
                raf.seek(start);
                byte[] buf = new byte[(int) (len - start)];
                raf.readFully(buf);
                String tail = new String(buf, StandardCharsets.UTF_8);
                if (start > 0) {
                    int nl = tail.indexOf('\n');
                    if (nl >= 0 && nl + 1 < tail.length()) tail = tail.substring(nl + 1);
                    tail = "... (showing last " + (len - start) / 1024 + " KB of " + (len / 1024) + " KB; "
                            + archivedCount + " previous session(s) saved in user/logs/)\n\n" + tail;
                } else if (archivedCount > 0) {
                    tail = "(" + (len / 1024) + " KB; " + archivedCount + " previous session(s) saved in user/logs/)\n\n" + tail;
                }
                content = tail;
            } catch (Exception e) {
                content = "Failed to read runtime.log: " + e.getMessage();
            }
        }
        final String finalLog = content;
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(finalLog);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        sv.addView(tv);
        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(R.string.log_title)
                .setView(sv)
                .setNegativeButton(R.string.log_btn_close, null);
        if (logFile.isFile() && logFile.length() > 0) {
            b.setPositiveButton(R.string.log_btn_copy, (d, w) -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("runtime.log", finalLog));
                    status.setText(R.string.log_copied);
                }
            });
            b.setNeutralButton(R.string.log_btn_clear, (d, w) -> {
                logFile.delete();
                status.setText(R.string.log_cleared);
            });
        }
        b.show();
    }

    private void startGame() {
        startActivity(new Intent(this, ForestActivity.class));
    }

    private void pickPack() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/octet-stream" });
        startActivityForResult(i, PICK_PACK);
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, PICK_FOLDER);
    }

    private void pickDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"
        });
        startActivityForResult(i, PICK_DRIVER);
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) { }
        String last = uri.getLastPathSegment();
        return last != null ? last : "";
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_DRIVER && res == RESULT_OK && data != null && data.getData() != null) {
            Uri doc = data.getData();
            String hint = queryDisplayName(doc);
            importDriverBtn.setEnabled(false);
            new Thread(() -> {
                AdrenoDriverManager.ImportResult r = AdrenoDriverManager.importDriver(this, doc, hint);
                ui.post(() -> {
                    importDriverBtn.setEnabled(true);
                    refreshDriverUi();
                    status.setText(r.ok
                            ? getString(R.string.drv_status_imported, r.name)
                            : getString(R.string.drv_status_failed, r.message));
                });
            }, "drv-import").start();
            return;
        }
        if (req == PICK_PACK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri doc = data.getData();
            try {
                packFd = getContentResolver().openFileDescriptor(doc, "r");
                if (packFd == null) { status.setText(R.string.status_pack_unreadable); return; }
                unpack(null, () -> {
                    try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), doc); } catch (Exception ignored) { }
                });
            } catch (Exception e) {
                status.setText(getString(R.string.status_pack_unreadable_err, String.valueOf(e.getMessage())));
            }
            return;
        }
        if (req != PICK_FOLDER || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        play.setEnabled(false);
        importBtn.setEnabled(false);
        bar.setVisibility(View.VISIBLE);
        importer = new GameImporter(this, importDir(this), (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            status.setText(getString(R.string.progress_copying, file, done / 1e9, total / 1e9, rate));
        }));
        new Thread(() -> {
            GameImporter.Result r = importer.importTree(tree);
            ui.post(() -> {
                importer = null;
                bar.setVisibility(View.GONE);
                importBtn.setEnabled(true);
                refresh();
                if (!r.ok || !GameImporter.installed(gameDir(this))) status.setText(r.message);
                else status.setText(getString(R.string.status_ready_to_play, r.message));
            });
        }, "import").start();
    }
}
