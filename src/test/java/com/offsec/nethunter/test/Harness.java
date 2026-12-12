package com.offsec.nethunter.test;

import android.app.Activity;
import android.app.Application;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;

import com.offsec.nethunter.audio.AudioPlaybackService;
import com.offsec.nethunter.service.TerminalService;

import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowApplication;
import org.robolectric.shadows.ShadowLooper;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Shared machinery for the NetHunter Robolectric suite: resource-dir
 * discovery, hermetic prefs, looper settling, and real-pixel screenshots
 * (Robolectric native graphics) with a manifest for the vision pass.
 */
public final class Harness {

    /** Every PNG lands here; the manifest sits next to them. */
    public static final String SCREENSHOT_DIR = "/tmp/opencode/screens";
    public static final String MANIFEST_PATH = SCREENSHOT_DIR + "/manifest.tsv";

    /** Phone-ish portrait (Pixel-class): 411x914dp at 420dpi = 1078x2399px. */
    public static final String Q_PHONE = "w411dp-h914dp-420dpi";
    public static final String Q_PHONE_NIGHT = "w411dp-h914dp-night-420dpi";
    public static final String Q_PHONE_LAND = "w411dp-h914dp-land-420dpi";
    /** Round Wear-class square: 221dp at 320dpi = 442x442px. */
    public static final String Q_WATCH = "w221dp-h221dp-round-watch-320dpi";
    /** 10" tablet. */
    public static final String Q_TABLET = "sw600dp-w800dp-h1280dp-420dpi";

    private static final Object MANIFEST_LOCK = new Object();

    private Harness() {
    }

    // ---------- module / resource discovery ----------

    /** The module root (dir holding AndroidManifest.xml), from the test working dir. */
    public static File moduleRoot() {
        File dir = new File(System.getProperty("user.dir"));
        while (dir != null && !new File(dir, "AndroidManifest.xml").isFile()) {
            dir = dir.getParentFile();
        }
        if (dir == null) {
            throw new IllegalStateException("Could not locate module root from "
                    + System.getProperty("user.dir"));
        }
        return dir;
    }

    /** Basenames (without .xml) of every layout file in res/&lt;dirName&gt;, sorted. */
    public static List<String> layoutNames(String dirName) {
        File dir = new File(new File(moduleRoot(), "res"), dirName);
        File[] files = dir.listFiles();
        if (files == null) {
            throw new IllegalStateException("No such resource dir: " + dir);
        }
        List<String> names = new ArrayList<>();
        for (File file : files) {
            String name = file.getName();
            if (name.endsWith(".xml")) {
                names.add(name.substring(0, name.length() - 4));
            }
        }
        Collections.sort(names);
        return names;
    }

    /** Simple names of the app's top-level Java sources, sorted. */
    public static List<String> topLevelSourceNames() {
        List<String> names = new ArrayList<>();
        collectSources(new File(new File(moduleRoot(), "src"), "com/offsec/nethunter"), names);
        names.sort(Comparator.naturalOrder());
        return names;
    }

    private static void collectSources(File dir, List<String> out) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                collectSources(file, out);
            } else if (file.getName().endsWith(".java")) {
                out.add(file.getName().substring(0, file.getName().length() - 5));
            }
        }
    }

    // ---------- prefs ----------

    /**
     * Sane defaults for the app's shared prefs file. Everything seeded here is
     * read with getBoolean(key, default) by the fragments, so the types match;
     * everything else keeps the fragment-side defaults by staying unset.
     */
    public static void seedPrefs(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean("inapp_terminal_enabled", true)
                .putBoolean("running_on_wearos", false)
                .putBoolean("verbose_enabled", false)
                .putBoolean("usb_debug_enabled", false)
                .putBoolean("disable_loopback", false)
                .putBoolean("interactive_enabled", false)
                .putBoolean("chroot_autostart", false)
                .apply();
    }

    // ---------- looper settling ----------

    /**
     * Drains the (paused) main looper for at least {@code millis} of wall time,
     * in small slices so work posted by background threads (RootCommand probes
     * against the su stub) lands and gets executed too.
     */
    public static void settle(long millis) {
        ShadowLooper main = shadowMain();
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            main.idle();
            sleepQuietly(120);
        }
        main.idle();
    }

    /** Settles until {@code done} is true (polled off the main thread), or the timeout. */
    public static void settleUntil(long timeoutMillis, java.util.function.BooleanSupplier done) {
        ShadowLooper main = shadowMain();
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            main.idle();
            if (done.getAsBoolean()) {
                main.idle();
                sleepQuietly(100);
                main.idle();
                return;
            }
            sleepQuietly(100);
        }
        main.idle();
    }

    private static ShadowLooper shadowMain() {
        return Shadows.shadowOf(Looper.getMainLooper());
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- fragment hosting ----------

    /**
     * Robolectric's bindService hands the app a null binder by default, which
     * no real Android would do; wire every service the screens bind at
     * lifecycle time to a real, onCreate-run service instance delivering its
     * own LocalBinder.
     */
    public static void stubBoundServices() {
        Application app = ApplicationProvider.getApplicationContext();
        ShadowApplication shadow = Shadows.shadowOf(app);
        stubBoundService(shadow, app, TerminalService.class);
        stubBoundService(shadow, app, AudioPlaybackService.class);
    }

    private static void stubBoundService(ShadowApplication shadow, Application app,
                                         Class<? extends Service> serviceClass) {
        Service service = Robolectric.buildService(serviceClass).create().get();
        Intent intent = new Intent(app, serviceClass);
        IBinder binder = service.onBind(intent);
        ComponentName component = new ComponentName(app, serviceClass);
        if (binder == null) {
            return;
        }
        shadow.setComponentNameAndServiceForBindServiceForIntent(intent, component, binder);
        shadow.setComponentNameAndServiceForBindService(component, binder);
    }

    /** Creates a HostActivity driven to onCreate, with prefs pre-seeded. */
    public static ActivityController<HostActivity> launchHost() {
        seedPrefs(ApplicationProvider.getApplicationContext());
        stubBoundServices();
        ActivityController<HostActivity> controller = Robolectric.buildActivity(HostActivity.class);
        controller.create();
        return controller;
    }

    // ---------- screenshots ----------

    /**
     * Renders the activity's decor view into a real pixel bitmap via native
     * graphics, downscales 50% to keep files small, writes the PNG and appends
     * it to the manifest. Returns the PNG path.
     */
    public static File capture(Activity activity, String screen, String config) {
        View decor = activity.getWindow().getDecorView();
        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int w = Math.max(1, dm.widthPixels);
        int h = Math.max(1, dm.heightPixels);

        decor.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, w, h);

        Bitmap full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(full);
        decor.draw(canvas);

        Bitmap half = Bitmap.createScaledBitmap(full, Math.max(1, w / 2), Math.max(1, h / 2), true);
        return writePng(half, screen, config, w, h);
    }

    private static File writePng(Bitmap bitmap, String screen, String config, int fullW, int fullH) {
        try {
            Path dir = Paths.get(SCREENSHOT_DIR);
            Files.createDirectories(dir);
            String name = screen + "_" + config + ".png";
            File file = dir.resolve(name).toFile();
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IOException("PNG encoder refused " + name);
                }
            }
            appendManifest(name, file.getAbsolutePath(), screen, config,
                    bitmap.getWidth() + "x" + bitmap.getHeight(), fullW + "x" + fullH);
            return file;
        } catch (IOException e) {
            throw new IllegalStateException("Screenshot failed for " + screen + "/" + config, e);
        }
    }

    private static void appendManifest(String name, String path, String screen, String config,
                                        String scaled, String full) {
        synchronized (MANIFEST_LOCK) {
            try {
                Path manifest = Paths.get(MANIFEST_PATH);
                if (Files.notExists(manifest)) {
                    Files.createDirectories(manifest.getParent());
                    try (BufferedWriter writer = Files.newBufferedWriter(manifest, StandardCharsets.UTF_8)) {
                        writer.write("# name\tpng_path\tscreen\tconfig\tscaled_px\trender_px");
                        writer.newLine();
                    }
                }
                try (BufferedWriter writer = Files.newBufferedWriter(manifest, StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.APPEND)) {
                    writer.write(name + "\t" + path + "\t" + screen + "\t" + config
                            + "\t" + scaled + "\t" + full);
                    writer.newLine();
                }
            } catch (IOException e) {
                throw new IllegalStateException("Could not update screenshot manifest", e);
            }
        }
    }
}
