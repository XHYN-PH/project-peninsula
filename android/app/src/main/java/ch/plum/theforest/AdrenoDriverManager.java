package ch.plum.theforest;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.net.Uri;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Manages Adreno custom Vulkan driver selection, built-in DD-Turnip extraction,
 * and .zip / .adpkg / .so custom driver import into private app storage.
 */
final class AdrenoDriverManager {
    private static final String TAG = "TheForest";

    static final String MODE_SYSTEM = "system";
    static final String MODE_BUILTIN = "builtin";
    static final String MODE_CUSTOM = "custom";

    private static final String PREF_MODE = "adreno_driver_mode";
    private static final String PREF_CUSTOM_NAME = "adreno_custom_name";
    private static final String PREF_CUSTOM_LIB = "adreno_custom_lib";
    private static final String PREF_GPU_RENDERER = "cached_gpu_renderer";
    private static final String PREF_GPU_FP = "cached_gpu_fingerprint";

    private static final String BUILTIN_DIR = "builtin_dd_turnip";
    private static final String BUILTIN_LIB = "libvulkan_freedreno.so";
    private static final String CUSTOM_DIR = "custom";

    static final class DriverSelection {
        final String mode;
        final String hookLibDir;
        final String driverDir;
        final String driverLib;
        final String displayName;

        DriverSelection(String mode, String hookLibDir, String driverDir, String driverLib, String displayName) {
            this.mode = mode;
            this.hookLibDir = hookLibDir != null ? hookLibDir : "";
            this.driverDir = driverDir != null ? driverDir : "";
            this.driverLib = driverLib != null ? driverLib : "";
            this.displayName = displayName != null ? displayName : "";
        }
    }

    static final class ImportResult {
        final boolean ok;
        final String name;
        final String libraryName;
        final String message;

        ImportResult(boolean ok, String name, String libraryName, String message) {
            this.ok = ok;
            this.name = name;
            this.libraryName = libraryName;
            this.message = message;
        }
    }

    static File driversRoot(Context ctx) {
        return new File(ctx.getFilesDir(), "adreno_drivers");
    }

    static File customDir(Context ctx) {
        return new File(driversRoot(ctx), CUSTOM_DIR);
    }

    static File builtinDir(Context ctx) {
        return new File(driversRoot(ctx), BUILTIN_DIR);
    }

    static String getMode(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        String m = p.getString(PREF_MODE, MODE_SYSTEM);
        if (MODE_CUSTOM.equals(m) && !hasCustomDriver(ctx)) return MODE_SYSTEM;
        if (MODE_BUILTIN.equals(m) || MODE_CUSTOM.equals(m)) return m;
        return MODE_SYSTEM;
    }

    static void setMode(Context ctx, String mode) {
        ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE)
                .edit().putString(PREF_MODE, mode).apply();
    }

    static String getCustomDisplayName(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        return p.getString(PREF_CUSTOM_NAME, "");
    }

    static String getCustomLibraryName(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        return p.getString(PREF_CUSTOM_LIB, "");
    }

    static boolean hasCustomDriver(Context ctx) {
        String lib = getCustomLibraryName(ctx);
        if (lib == null || lib.isEmpty()) return false;
        File f = new File(customDir(ctx), lib);
        return f.isFile() && f.length() > 0;
    }

    static boolean hasBuiltinAsset(Context ctx) {
        try {
            String[] list = ctx.getAssets().list("adreno_builtin");
            if (list == null) return false;
            for (String n : list) {
                if (BUILTIN_LIB.equals(n)) return true;
            }
        } catch (IOException ignored) { }
        return false;
    }

    static void clearCustomDriver(Context ctx) {
        deleteTree(customDir(ctx));
        SharedPreferences p = ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor ed = p.edit()
                .remove(PREF_CUSTOM_NAME)
                .remove(PREF_CUSTOM_LIB);
        if (MODE_CUSTOM.equals(p.getString(PREF_MODE, MODE_SYSTEM))) {
            ed.putString(PREF_MODE, MODE_SYSTEM);
        }
        ed.apply();
    }

    static boolean ensureBuiltinExtracted(Context ctx) {
        if (!hasBuiltinAsset(ctx)) return false;
        File dst = builtinDir(ctx);
        dst.mkdirs();
        try {
            long apkTs = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
            File stamp = new File(dst, ".apk_ts_" + apkTs);
            File libFile = new File(dst, BUILTIN_LIB);
            if (stamp.isFile() && libFile.isFile() && libFile.length() > 0) return true;

            AssetManager am = ctx.getAssets();
            String[] names = am.list("adreno_builtin");
            if (names == null) return false;
            byte[] buf = new byte[65536];
            for (String n : names) {
                File out = new File(dst, n);
                try (InputStream in = am.open("adreno_builtin/" + n);
                     OutputStream os = new FileOutputStream(out)) {
                    int k;
                    while ((k = in.read(buf)) > 0) os.write(buf, 0, k);
                }
            }
            File[] old = dst.listFiles();
            if (old != null) {
                for (File f : old) {
                    if (f.getName().startsWith(".apk_ts_")) f.delete();
                }
            }
            try (FileOutputStream os = new FileOutputStream(stamp)) { os.write('1'); }
            return libFile.isFile() && libFile.length() > 0;
        } catch (Exception e) {
            Log.e(TAG, "ensureBuiltinExtracted failed: " + e.getMessage());
            return false;
        }
    }

    static DriverSelection resolveForLaunch(Context ctx) {
        String hookDir = ctx.getApplicationInfo().nativeLibraryDir;
        String mode = getMode(ctx);
        if (MODE_BUILTIN.equals(mode)) {
            if (ensureBuiltinExtracted(ctx)) {
                return new DriverSelection(MODE_BUILTIN, hookDir,
                        builtinDir(ctx).getAbsolutePath(), BUILTIN_LIB, "Built-in DD-Turnip v0.9.1");
            }
            Log.w(TAG, "Built-in DD-Turnip extraction failed, falling back to system Vulkan");
        } else if (MODE_CUSTOM.equals(mode) && hasCustomDriver(ctx)) {
            String lib = getCustomLibraryName(ctx);
            String name = getCustomDisplayName(ctx);
            return new DriverSelection(MODE_CUSTOM, hookDir,
                    customDir(ctx).getAbsolutePath(), lib, name.isEmpty() ? lib : name);
        }
        return new DriverSelection(MODE_SYSTEM, hookDir, "", "", "System Vulkan");
    }

    static String detectGpuRenderer(Context ctx) {
        SharedPreferences p = ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        String fp = Build.FINGERPRINT != null ? Build.FINGERPRINT : "";
        if (fp.equals(p.getString(PREF_GPU_FP, "")) && p.contains(PREF_GPU_RENDERER)) {
            return p.getString(PREF_GPU_RENDERER, "");
        }
        String renderer = probeEglRenderer();
        if (!renderer.isEmpty()) {
            p.edit().putString(PREF_GPU_FP, fp).putString(PREF_GPU_RENDERER, renderer).apply();
        }
        return renderer;
    }

    static boolean isAdrenoRenderer(String renderer) {
        return renderer != null && renderer.toLowerCase(Locale.ROOT).contains("adreno");
    }

    private static String probeEglRenderer() {
        EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
        EGLSurface surf = EGL14.EGL_NO_SURFACE;
        EGLContext eglCtx = EGL14.EGL_NO_CONTEXT;
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (dpy == EGL14.EGL_NO_DISPLAY) return "";
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return "";
            int[] cfgAttribs = {
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
            };
            EGLConfig[] cfgs = new EGLConfig[1];
            int[] num = new int[1];
            if (!EGL14.eglChooseConfig(dpy, cfgAttribs, 0, cfgs, 0, 1, num, 0) || num[0] <= 0) return "";
            int[] surfAttribs = { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE };
            surf = EGL14.eglCreatePbufferSurface(dpy, cfgs[0], surfAttribs, 0);
            if (surf == EGL14.EGL_NO_SURFACE) return "";
            int[] ctxAttribs = { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE };
            eglCtx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (eglCtx == EGL14.EGL_NO_CONTEXT) return "";
            if (!EGL14.eglMakeCurrent(dpy, surf, surf, eglCtx)) return "";
            String r = GLES20.glGetString(GLES20.GL_RENDERER);
            return r != null ? r : "";
        } catch (Throwable t) {
            Log.w(TAG, "EGL GPU probe failed: " + t.getMessage());
            return "";
        } finally {
            if (dpy != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
                if (eglCtx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, eglCtx);
                EGL14.eglTerminate(dpy);
            }
        }
    }

    static ImportResult importDriver(Context ctx, Uri uri, String displayHint) {
        File tmp = new File(ctx.getCacheDir(), "adreno_import.tmp");
        File stage = new File(ctx.getFilesDir(), "adreno_drivers/_staging");
        deleteTree(stage);
        stage.mkdirs();
        try {
            try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                 OutputStream os = new FileOutputStream(tmp)) {
                if (in == null) return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_unreadable));
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }

            if (tmp.length() < 64) {
                return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_invalid));
            }

            byte[] head = new byte[4];
            try (FileInputStream fis = new FileInputStream(tmp)) {
                if (fis.read(head) != 4) {
                    return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_invalid));
                }
            }

            String name;
            String libName;

            if (head[0] == 0x7f && head[1] == 'E' && head[2] == 'L' && head[3] == 'F') {
                if (!isElf64Aarch64(tmp)) {
                    return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_abi));
                }
                String fn = sanitizeFilename(displayHint);
                if (!fn.endsWith(".so")) fn = "libvulkan_custom.so";
                File dstLib = new File(stage, fn);
                copyFile(tmp, dstLib);
                libName = fn;
                name = fn;
            } else if (head[0] == 'P' && head[1] == 'K') {
                unzipSafe(tmp, stage);
                PackageMeta meta = resolveExtractedPackage(stage);
                if (meta == null || meta.libraryFile == null || !meta.libraryFile.isFile()) {
                    return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_no_meta));
                }
                if (!isElf64Aarch64(meta.libraryFile)) {
                    return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_abi));
                }
                libName = meta.libraryFile.getName();
                name = (meta.displayName != null && !meta.displayName.isEmpty()) ? meta.displayName : libName;
                if (meta.flattenFromDir != null && !meta.flattenFromDir.equals(stage)) {
                    flattenSubdir(meta.flattenFromDir, stage);
                }
            } else {
                return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_format));
            }

            File dest = customDir(ctx);
            deleteTree(dest);
            if (!stage.renameTo(dest)) {
                dest.mkdirs();
                copyDir(stage, dest);
                deleteTree(stage);
            }

            File verifiedLib = new File(dest, libName);
            if (!verifiedLib.isFile() || !isElf64Aarch64(verifiedLib)) {
                deleteTree(dest);
                return new ImportResult(false, "", "", ctx.getString(R.string.drv_err_invalid));
            }

            ctx.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE).edit()
                    .putString(PREF_MODE, MODE_CUSTOM)
                    .putString(PREF_CUSTOM_NAME, name)
                    .putString(PREF_CUSTOM_LIB, libName)
                    .apply();
            return new ImportResult(true, name, libName, "");
        } catch (Exception e) {
            Log.e(TAG, "importDriver failed", e);
            return new ImportResult(false, "", "", String.valueOf(e.getMessage()));
        } finally {
            tmp.delete();
            deleteTree(stage);
        }
    }

    private static final class PackageMeta {
        final String displayName;
        final File libraryFile;
        final File flattenFromDir;

        PackageMeta(String displayName, File libraryFile, File flattenFromDir) {
            this.displayName = displayName;
            this.libraryFile = libraryFile;
            this.flattenFromDir = flattenFromDir;
        }
    }

    private static PackageMeta resolveExtractedPackage(File root) throws Exception {
        File rootMeta = new File(root, "meta.json");
        if (rootMeta.isFile()) {
            return parseMetaJson(rootMeta, root, null);
        }

        File manifest = new File(root, "manifest.json");
        if (manifest.isFile()) {
            JSONObject obj = new JSONObject(readUtf8(manifest));
            JSONObject drivers = obj.optJSONObject("drivers");
            JSONObject androidObj = drivers != null ? drivers.optJSONObject("android") : null;
            if (androidObj != null) {
                String metaRel = androidObj.optString("meta", "");
                String libRel = androidObj.optString("library", "");
                if (!metaRel.isEmpty()) {
                    File mf = new File(root, metaRel);
                    if (mf.isFile()) {
                        return parseMetaJson(mf, mf.getParentFile(), mf.getParentFile());
                    }
                }
                if (!libRel.isEmpty()) {
                    File lf = new File(root, libRel);
                    if (lf.isFile()) {
                        String pkg = obj.optString("package", "");
                        String ver = obj.optString("version", "");
                        String dn = (!pkg.isEmpty() && !ver.isEmpty()) ? (pkg + " " + ver) : lf.getName();
                        return new PackageMeta(dn, lf, lf.getParentFile());
                    }
                }
            }
        }

        File androidMeta = new File(root, "android/meta.json");
        if (androidMeta.isFile()) {
            return parseMetaJson(androidMeta, androidMeta.getParentFile(), androidMeta.getParentFile());
        }

        // Fallback: search for a single Vulkan driver .so if the ZIP had no metadata JSON.
        List<File> sos = new ArrayList<>();
        collectSoFiles(root, sos);
        File best = null;
        for (File f : sos) {
            String lower = f.getName().toLowerCase(Locale.ROOT);
            if (lower.startsWith("libvulkan") || lower.startsWith("vulkan.")) {
                best = f;
                break;
            }
        }
        if (best == null && sos.size() == 1) best = sos.get(0);
        if (best != null) {
            File parent = best.getParentFile();
            return new PackageMeta(best.getName(), best, parent != null && !parent.equals(root) ? parent : null);
        }
        return null;
    }

    private static PackageMeta parseMetaJson(File metaFile, File baseDir, File flattenDir) throws Exception {
        JSONObject obj = new JSONObject(readUtf8(metaFile));
        String lib = obj.optString("libraryName", "");
        if (lib.isEmpty()) return null;
        File libFile = new File(baseDir, lib);
        if (!libFile.isFile()) return null;
        String name = obj.optString("name", "");
        String ver = obj.optString("driverVersion", "");
        String label = !name.isEmpty() ? name : lib;
        if (!ver.isEmpty() && !label.contains(ver)) label = label + " (" + ver + ")";
        return new PackageMeta(label, libFile, flattenDir);
    }

    private static void flattenSubdir(File srcSubdir, File destRoot) throws IOException {
        File tmpHold = new File(destRoot.getParentFile(), "_flatten");
        deleteTree(tmpHold);
        copyDir(srcSubdir, tmpHold);
        deleteTree(destRoot);
        if (!tmpHold.renameTo(destRoot)) {
            destRoot.mkdirs();
            copyDir(tmpHold, destRoot);
            deleteTree(tmpHold);
        }
    }

    private static void collectSoFiles(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collectSoFiles(f, out);
            else if (f.getName().endsWith(".so")) out.add(f);
        }
    }

    private static void unzipSafe(File zipFile, File destDir) throws IOException {
        String destCanon = destDir.getCanonicalPath();
        byte[] buf = new byte[65536];
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.isEmpty()) continue;
                File out = new File(destDir, name);
                String outCanon = out.getCanonicalPath();
                if (!outCanon.equals(destCanon) && !outCanon.startsWith(destCanon + File.separator)) {
                    throw new IOException("Unsafe ZIP path: " + name);
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (OutputStream os = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                    }
                }
                zis.closeEntry();
            }
        }
    }

    private static boolean isElf64Aarch64(File f) {
        byte[] hdr = new byte[20];
        try (FileInputStream fis = new FileInputStream(f)) {
            if (fis.read(hdr) < 20) return false;
        } catch (IOException e) {
            return false;
        }
        if (hdr[0] != 0x7f || hdr[1] != 'E' || hdr[2] != 'L' || hdr[3] != 'F') return false;
        if (hdr[4] != 2 || hdr[5] != 1) return false; // ELFCLASS64 + ELFDATA2LSB
        int eMachine = ByteBuffer.wrap(hdr, 18, 2).order(ByteOrder.LITTLE_ENDIAN).getShort() & 0xFFFF;
        return eMachine == 183; // EM_AARCH64
    }

    private static String sanitizeFilename(String hint) {
        if (hint == null) return "";
        String base = new File(hint).getName().replaceAll("[^A-Za-z0-9._-]", "_");
        return base;
    }

    private static String readUtf8(File f) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try (InputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) baos.write(buf, 0, n);
        }
        return baos.toString(StandardCharsets.UTF_8.name());
    }

    private static void copyFile(File src, File dst) throws IOException {
        byte[] buf = new byte[65536];
        try (InputStream in = new FileInputStream(src); OutputStream os = new FileOutputStream(dst)) {
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
    }

    private static void copyDir(File src, File dst) throws IOException {
        dst.mkdirs();
        File[] list = src.listFiles();
        if (list == null) return;
        for (File f : list) {
            File target = new File(dst, f.getName());
            if (f.isDirectory()) copyDir(f, target);
            else copyFile(f, target);
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteTree(c);
        f.delete();
    }
}
