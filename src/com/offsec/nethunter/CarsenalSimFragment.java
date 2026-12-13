package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import com.google.android.material.card.MaterialCardView;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CarsenalSimBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * CARsenal Simulator tab: ICSim + UDSim over noVNC. Run state comes from the
 * pgrep ServiceProbe monitors (never button text); the noVNC panes load only
 * after the probe confirms the service is up, with backoff instead of the old
 * blind 3s delay. Start/stop commands keep their terminal routing.
 */
public class CarsenalSimFragment extends CarsenalShared {
    private static final String ICSIM_SCRIPT_PATH = "/opt/car_hacking/icsim_service.sh";
    private static final String UDSIM_SCRIPT_PATH = "/opt/car_hacking/udsim_service.sh";
    private static final String ICSIM_URL = "http://localhost:6080/vnc.html?autoconnect=true&resize=scale&view_only=true";
    private static final String CONTROLS_URL = "http://localhost:6081/vnc.html?autoconnect=true&resize=scale";
    private static final String UDSIM_URL = "http://localhost:6082/vnc.html?autoconnect=true&resize=scale";

    // how long a start/stop keeps polling before admitting failure
    private static final long FIRST_WAIT_MS = 1500;
    private static final long MAX_WAIT_MS = 10000;
    private static final int WAIT_ATTEMPTS = 6;

    private final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private CarsenalSimBinding binding;
    private ServiceProbe.Monitor icsimMonitor;
    private ServiceProbe.Monitor udsimMonitor;
    private FrameLayout floatingContainer;
    private String selected_caniface = "";

    private boolean busy;                 // a start/stop transition is in flight
    private CharSequence busyText;        // "Starting..." / "Stopping..." while busy
    private CharSequence statusNotice;    // honest result line shown when idle
    private TechStatus statusTone = TechStatus.UNKNOWN;
    private boolean icsimSessionLoaded;   // noVNC URLs live in the panes
    private boolean udsimSessionLoaded;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalSimBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext());

        // Device interface spinner + refresh (shared util keeps the ids load-bearing)
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                binding.deviceInterface,
                binding.refreshUSB,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> selected_caniface = iface
        );

        // Level spinner: header entry is a prompt, not a choice
        binding.levelSpinner.setAdapter(getLevelAdapter());
        binding.levelSpinner.setSelection(0);
        binding.levelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos != 0) {
                    sharedpreferences.edit()
                            .putString("level_selected", parent.getItemAtPosition(pos).toString())
                            .apply();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        // UDSim config file: manual path or root file browser
        binding.udsimConfigBrowse.setOnClickListener(v -> {
            RootFileBrowserDialog browser =
                    new RootFileBrowserDialog(requireContext(), binding.udsimConfigPath::setText);
            browser.show();
        });

        attachSessionViews();

        // Run state is real: pgrep probes, not button text
        icsimMonitor = ServiceProbe.monitor(icsimCheck());
        udsimMonitor = ServiceProbe.monitor(udsimCheck());
        icsimMonitor.live().observe(getViewLifecycleOwner(), this::renderIcsim);
        udsimMonitor.live().observe(getViewLifecycleOwner(), this::renderUdsim);

        binding.runbar.setOnRunListener(this::onRunBarAction);
        binding.runbar.setSecondaryListener(this::onFloatingAction);
        // host menu (Play/Stop/Floating) forwards clicks to these stub ids
        binding.runIcsim.setOnClickListener(v -> guardedStart());
        binding.stopIcsim.setOnClickListener(v -> guardedStop());
        binding.floatingIcsim.setOnClickListener(v -> onFloatingAction());
        binding.icsimEmpty.setDetail(getString(R.string.nh_cansim_pane_empty_detail));
        binding.udsimEmpty.setDetail(getString(R.string.nh_cansim_pane_empty_detail));
        updateRunBar();

        // replaces the old blind isICSIMRunning() restore check
        icsimMonitor.refresh();
        udsimMonitor.refresh();

        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        icsimSessionLoaded = false;
        udsimSessionLoaded = false;
        try {
            if (floatingContainer != null) {
                WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) wm.removeViewImmediate(floatingContainer);
                floatingContainer = null;
            }
        } catch (Exception ignored) {}
        ICSIMWebViewHolder.release();
        binding = null;
    }

    @Override
    public void onDestroy() {
        executorService.shutdown();
        super.onDestroy();
    }

    ////
    //// Probes + run bar state
    ////

    /**
     * Check command for the ServiceProbe 1/0 contract. pgrep reads /proc, which
     * sees chroot processes too; plain ps covers hosts without pgrep. The [dot]
     * trick keeps the wrapper shells from matching their own command line.
     */
    private static String serviceCheck(String scriptToken) {
        String pattern = scriptToken + "[.]s";
        return "pgrep -f " + pattern + " >/dev/null 2>&1 && echo 1"
                + " || { ps 2>/dev/null | grep -v grep | grep -q " + pattern
                + " && echo 1 || echo 0; }";
    }

    private static String icsimCheck() { return serviceCheck("icsim_service"); }

    private static String udsimCheck() { return serviceCheck("udsim_service"); }

    private static TechStatus techStatus(ServiceStatus status) {
        switch (status) {
            case ON: return TechStatus.ON;
            case OFF: return TechStatus.OFF;
            case RUNNING: return TechStatus.RUNNING;
            case ERROR: return TechStatus.ERROR;
            default: return TechStatus.UNKNOWN;
        }
    }

    private static boolean isOnOrRunning(ServiceStatus status) {
        return status == ServiceStatus.ON || status == ServiceStatus.RUNNING;
    }

    private boolean isSimulatorRunning() {
        return isOnOrRunning(icsimMonitor.live().getValue())
                || isOnOrRunning(udsimMonitor.live().getValue());
    }

    private void renderIcsim(ServiceStatus status) {
        CarsenalSimBinding b = binding;
        if (b == null) return;
        b.statusIcsim.setStatus(techStatus(status));
        if (status.isOn()) {
            if (!icsimSessionLoaded) {
                boolean restored = !busy;
                loadIcsimSession();
                if (restored) setStatusNotice(getString(R.string.nh_cansim_restored), TechStatus.ON);
            }
            b.icsimEmpty.setVisibility(View.GONE);
        } else if (status == ServiceStatus.OFF || status == ServiceStatus.ERROR) {
            if (status == ServiceStatus.OFF) icsimSessionLoaded = false;
            renderSimPane(b.icsimEmpty, status, () -> icsimMonitor.refresh());
        }
        updateRunBar();
    }

    private void renderUdsim(ServiceStatus status) {
        CarsenalSimBinding b = binding;
        if (b == null) return;
        b.statusUdsim.setStatus(techStatus(status));
        if (status.isOn()) {
            if (!udsimSessionLoaded) {
                loadUdsimSession();
            }
            b.udsimEmpty.setVisibility(View.GONE);
        } else if (status == ServiceStatus.OFF || status == ServiceStatus.ERROR) {
            if (status == ServiceStatus.OFF) udsimSessionLoaded = false;
            renderSimPane(b.udsimEmpty, status, () -> udsimMonitor.refresh());
        }
        updateRunBar();
    }

    /**
     * The pane copy follows the probe honestly: OFF is the true "not running"
     * card, ERROR is a failed probe — we do not know whether the simulator
     * runs, so the pane gets the error tone plus a re-probe button (the
     * macchanger idiom). UNKNOWN (pre-first-probe) keeps the layout's default.
     */
    private void renderSimPane(TechEmptyView empty, ServiceStatus status, Runnable reprobe) {
        if (status == ServiceStatus.ERROR) {
            empty.setTone(TechEmptyView.TONE_ERROR);
            empty.setTitle(getString(R.string.nh_cansim_probe_failed));
            empty.setDetail(getString(R.string.nh_cansim_probe_failed_detail));
            empty.setRetryListener(reprobe);
        } else {
            empty.setTone(TechEmptyView.TONE_EMPTY);
            empty.setTitle(getString(R.string.nh_cansim_pane_empty_title));
            empty.setDetail(getString(R.string.nh_cansim_pane_empty_detail));
            empty.setRetryListener(null);
        }
        empty.setVisibility(View.VISIBLE);
    }

    /** Single writer for the run bar: label from real state, busy spinner, honest notices. */
    private void updateRunBar() {
        CarsenalSimBinding b = binding;
        if (b == null) return;
        boolean running = isSimulatorRunning();
        b.runbar.setRunLabel(running
                ? getText(R.string.nh_cansim_stop) : getText(R.string.nh_cansim_start));
        b.runbar.setBusy(busy);
        b.runbar.setRunEnabled(!busy);
        if (busy) {
            b.runbar.setStatus(TechStatus.RUNNING, busyText);
        } else if (statusNotice != null) {
            b.runbar.setStatus(statusTone, statusNotice);
        } else {
            b.runbar.setStatus(running ? TechStatus.ON : TechStatus.OFF);
        }
    }

    private void setStatusNotice(CharSequence notice, TechStatus tone) {
        statusNotice = notice;
        statusTone = tone;
    }

    ////
    //// Start / stop
    ////

    private void onRunBarAction() {
        if (busy) return;
        if (isSimulatorRunning()) {
            guardedStop();
        } else {
            guardedStart();
        }
    }

    /** Menu Play: start, or say so honestly when it already runs. */
    private void guardedStart() {
        if (busy) return;
        if (isSimulatorRunning()) {
            setStatusNotice(getString(R.string.nh_cansim_already_running), TechStatus.ON);
            updateRunBar();
            return;
        }
        startSimulators();
    }

    /** Menu Stop: stop, or say so honestly when nothing runs. */
    private void guardedStop() {
        if (busy) return;
        if (!isSimulatorRunning()) {
            setStatusNotice(getString(R.string.nh_cansim_not_running), TechStatus.OFF);
            updateRunBar();
            return;
        }
        stopSimulators();
    }

    /** Spinner slot 0 is the shared util's header entry, not a device. */
    private boolean hasInterfaceSelected() {
        return selected_caniface != null && !selected_caniface.isEmpty()
                && binding.deviceInterface.getSelectedItemPosition() != 0;
    }

    private void startSimulators() {
        if (!hasInterfaceSelected()) {
            setStatusNotice(getString(R.string.nh_cansim_select_iface), TechStatus.ERROR);
            updateRunBar();
            return;
        }

        String udsimConfig = binding.udsimConfigPath.getText() != null
                ? binding.udsimConfigPath.getText().toString().trim() : "";
        String combinedCmd = "su -c 'sh " + ICSIM_SCRIPT_PATH + " " + selected_caniface;
        String levelValue = getLevelArg();
        if (!levelValue.isEmpty()) {
            combinedCmd += levelValue;
        }
        combinedCmd += " && sh " + UDSIM_SCRIPT_PATH + " " + selected_caniface;
        if (!udsimConfig.isEmpty()) {
            combinedCmd += " -c \"" + udsimConfig + "\"";
        }
        combinedCmd += "'";

        busy = true;
        busyText = getString(R.string.nh_cansim_starting);
        statusNotice = null;
        icsimMonitor.override(ServiceStatus.RUNNING);
        udsimMonitor.override(ServiceStatus.RUNNING);
        updateRunBar();

        run_cmd_inapp(combinedCmd);
        executorService.submit(this::waitForSimulatorStart);
    }

    private void stopSimulators() {
        busy = true;
        busyText = getString(R.string.nh_cansim_stopping);
        statusNotice = null;
        updateRunBar();

        run_cmd_inapp("su -c 'sh " + ICSIM_SCRIPT_PATH + " stop;sh " + UDSIM_SCRIPT_PATH + " stop'");
        executorService.submit(this::waitForSimulatorStop);
    }

    /** Polls the probes with backoff; loads the noVNC panes only once a service is really up. */
    private void waitForSimulatorStart() {
        boolean icsim = false;
        boolean udsim = false;
        long waitMs = FIRST_WAIT_MS;
        for (int attempt = 0; attempt < WAIT_ATTEMPTS; attempt++) {
            if (!icsim) icsim = ServiceProbe.probe(icsimCheck()).isOn();
            if (!udsim) udsim = ServiceProbe.probe(udsimCheck()).isOn();
            if (icsim && udsim) break;
            if (attempt < WAIT_ATTEMPTS - 1) sleepQuietly(waitMs);
            waitMs = Math.min(waitMs * 2, MAX_WAIT_MS);
        }
        final boolean icsimUp = icsim;
        final boolean udsimUp = udsim;
        // runs even when the view is away (terminal swap): the state transition
        // must always finish; every UI write below is binding-guarded
        mainHandler.post(() -> {
            busy = false;
            busyText = null;
            if (icsimUp) loadIcsimSession();
            if (udsimUp) loadUdsimSession();
            if (!icsimUp && !udsimUp) {
                setStatusNotice(getString(R.string.nh_cansim_start_failed), TechStatus.ERROR);
            }
            updateRunBar();
            icsimMonitor.refresh();
            udsimMonitor.refresh();
        });
    }

    private void waitForSimulatorStop() {
        boolean down = false;
        long waitMs = FIRST_WAIT_MS;
        for (int attempt = 0; attempt < WAIT_ATTEMPTS; attempt++) {
            boolean anyUp = ServiceProbe.probe(icsimCheck()).isOn()
                    || ServiceProbe.probe(udsimCheck()).isOn();
            if (!anyUp) {
                down = true;
                break;
            }
            if (attempt < WAIT_ATTEMPTS - 1) sleepQuietly(waitMs);
            waitMs = Math.min(waitMs * 2, MAX_WAIT_MS);
        }
        final boolean stopped = down;
        mainHandler.post(() -> {
            busy = false;
            busyText = null;
            if (stopped) {
                statusNotice = null;
                blankPanes();
            } else {
                setStatusNotice(getString(R.string.nh_cansim_stop_failed), TechStatus.ERROR);
            }
            updateRunBar();
            icsimMonitor.refresh();
            udsimMonitor.refresh();
        });
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    ////
    //// noVNC session panes
    ////

    private void attachSessionViews() {
        WebView icsimView = ICSIMWebViewHolder.getICSIMWebView(requireContext());
        WebView controlsView = ICSIMWebViewHolder.getControlsWebView(requireContext());
        WebView udsimView = ICSIMWebViewHolder.getUDSIMWebView(requireContext());

        // WebViews outlive this view; detach from a previous parent first
        if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
        if (controlsView.getParent() != null) ((ViewGroup) controlsView.getParent()).removeView(controlsView);
        if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);

        binding.icsimContainer.addView(icsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        binding.controlsContainer.addView(controlsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        binding.udsimContainer.addView(udsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /** Main thread only. Panes load from the holder so a recreated view gets fresh WebViews. */
    private void loadIcsimSession() {
        if (binding == null) return;
        Context context = getContext();
        if (context == null) return;
        icsimSessionLoaded = true;
        binding.icsimEmpty.setVisibility(View.GONE);
        ICSIMWebViewHolder.getICSIMWebView(context).loadUrl(ICSIM_URL);
        ICSIMWebViewHolder.getControlsWebView(context).loadUrl(CONTROLS_URL);
    }

    private void loadUdsimSession() {
        if (binding == null) return;
        Context context = getContext();
        if (context == null) return;
        udsimSessionLoaded = true;
        binding.udsimEmpty.setVisibility(View.GONE);
        ICSIMWebViewHolder.getUDSIMWebView(context).loadUrl(UDSIM_URL);
    }

    private void blankPanes() {
        if (binding == null) return;
        Context context = getContext();
        if (context == null) return;
        icsimSessionLoaded = false;
        udsimSessionLoaded = false;
        binding.icsimEmpty.setVisibility(View.VISIBLE);
        binding.udsimEmpty.setVisibility(View.VISIBLE);
        ICSIMWebViewHolder.getICSIMWebView(context).loadUrl("about:blank");
        ICSIMWebViewHolder.getControlsWebView(context).loadUrl("about:blank");
        ICSIMWebViewHolder.getUDSIMWebView(context).loadUrl("about:blank");
    }

    ////
    //// Floating overlay
    ////

    private void onFloatingAction() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            setStatusNotice(getString(R.string.nh_cansim_floating_needs_o), TechStatus.ERROR);
            updateRunBar();
            return;
        }
        if (!Settings.canDrawOverlays(requireContext())) {
            setStatusNotice(getString(R.string.nh_cansim_floating_needs_perm), TechStatus.ERROR);
            updateRunBar();
            // Ask only when the user wants the window, not on every tab visit
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + requireContext().getPackageName())));
            return;
        }
        WebView icsimView = ICSIMWebViewHolder.getICSIMWebView(requireContext());
        WebView udsimView = ICSIMWebViewHolder.getUDSIMWebView(requireContext());
        if (floatingContainer == null) {
            showFloatingWebView(icsimView, udsimView);
        } else {
            removeFloatingWebViews(icsimView, udsimView);
        }
    }

    /** Detach the overlay and restore both panes to their containers. */
    private void removeFloatingWebViews(WebView icsimView, WebView udsimView) {
        if (floatingContainer == null) return;
        WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
        try {
            if (wm != null) wm.removeView(floatingContainer);
        } catch (IllegalArgumentException ignored) {}
        floatingContainer = null;

        CarsenalSimBinding b = binding;
        if (b == null) return;   // screen gone; the next attach picks the panes up

        if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
        b.icsimContainer.addView(icsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);
        b.udsimContainer.addView(udsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    /** Both panes in a movable, pinch-resizable overlay window. */
    @RequiresApi(api = Build.VERSION_CODES.O)
    private void showFloatingWebView(WebView icsimView, WebView udsimView) {
        if (floatingContainer != null) return;

        final WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return;
        Resources res = getResources();
        int floatingWidth = res.getDimensionPixelSize(R.dimen.nh_cansim_floating_width);
        int floatingHeight = res.getDimensionPixelSize(R.dimen.nh_cansim_floating_height);
        int touchTarget = res.getDimensionPixelSize(R.dimen.system_touch_target);
        int spaceSm = res.getDimensionPixelSize(R.dimen.system_space_sm);

        // Detach from the screen containers first
        if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
        if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);

        floatingContainer = new FrameLayout(requireContext());
        floatingContainer.setLayoutParams(new FrameLayout.LayoutParams(floatingWidth, floatingHeight));

        MaterialCardView cardView = new MaterialCardView(requireContext());
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        );
        cardParams.setMargins(spaceSm, 0, spaceSm, spaceSm);
        cardView.setLayoutParams(cardParams);
        cardView.setRadius(res.getDimensionPixelSize(R.dimen.system_radius_card));
        cardView.setCardElevation(0f);
        cardView.setCardBackgroundColor(ContextCompat.getColor(requireContext(), R.color.hightech_card));
        // the overlay is this screen's one emphasized surface: accent hairline
        cardView.setStrokeColor(ContextCompat.getColor(requireContext(), R.color.system_accent));
        cardView.setStrokeWidth(res.getDimensionPixelSize(R.dimen.system_stroke) * 2);
        cardView.setPreventCornerOverlap(false);

        LinearLayout verticalWrapper = new LinearLayout(requireContext());
        verticalWrapper.setOrientation(LinearLayout.VERTICAL);
        verticalWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
        ));

        FrameLayout icsimWrapper = new FrameLayout(requireContext());
        icsimWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));
        icsimWrapper.addView(icsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        FrameLayout udsimWrapper = new FrameLayout(requireContext());
        udsimWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));
        udsimWrapper.addView(udsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        verticalWrapper.addView(icsimWrapper);
        verticalWrapper.addView(udsimWrapper);

        // Transparent layer that owns the drag / pinch gestures
        View overlay = new View(requireContext());
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        cardView.addView(verticalWrapper);
        cardView.addView(overlay);
        floatingContainer.addView(cardView);

        ImageButton closeBtn = new ImageButton(requireContext());
        closeBtn.setImageResource(R.drawable.ic_close_red);
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(touchTarget, touchTarget);
        closeParams.gravity = Gravity.TOP | Gravity.END;
        closeBtn.setLayoutParams(closeParams);
        closeBtn.setContentDescription(getString(R.string.nh_cansim_close_floating));
        // z-order above the panes inside this window only
        ViewCompat.setElevation(closeBtn, spaceSm);
        closeBtn.setOnClickListener(v -> removeFloatingWebViews(icsimView, udsimView));
        floatingContainer.addView(closeBtn);

        final WindowManager.LayoutParams layoutParams = new WindowManager.LayoutParams(
                floatingWidth, floatingHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = res.getDimensionPixelSize(R.dimen.system_space_xl);
        layoutParams.y = res.getDimensionPixelSize(R.dimen.system_space_xl);

        wm.addView(floatingContainer, layoutParams);

        overlay.setOnTouchListener(new View.OnTouchListener() {
            private float offsetX, offsetY;
            private float startTouchX, startTouchY;
            private int startWidth, startHeight;
            private float startDist = 0;
            private boolean isResizing = false;

            private float distance(MotionEvent e) {
                float dx = e.getX(0) - e.getX(1);
                float dy = e.getY(0) - e.getY(1);
                return (float) Math.sqrt(dx * dx + dy * dy);
            }

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                final int CLICK_THRESHOLD = 10; // pixels

                if (event.getPointerCount() == 2) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_POINTER_DOWN:
                            startDist = distance(event);
                            startWidth = layoutParams.width;
                            startHeight = layoutParams.height;
                            isResizing = true;
                            break;
                        case MotionEvent.ACTION_MOVE:
                            if (isResizing) {
                                float scale = distance(event) / startDist;
                                layoutParams.width = (int) (startWidth * scale);
                                layoutParams.height = (int) (startHeight * scale);
                                wm.updateViewLayout(floatingContainer, layoutParams);
                            }
                            break;
                        case MotionEvent.ACTION_POINTER_UP:
                            isResizing = false;
                            break;
                    }
                    return true;
                } else if (event.getPointerCount() == 1) {
                    switch (event.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            offsetX = event.getRawX() - layoutParams.x;
                            offsetY = event.getRawY() - layoutParams.y;
                            startTouchX = event.getRawX();
                            startTouchY = event.getRawY();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            layoutParams.x = (int) (event.getRawX() - offsetX);
                            layoutParams.y = (int) (event.getRawY() - offsetY);
                            wm.updateViewLayout(floatingContainer, layoutParams);
                            return true;
                        case MotionEvent.ACTION_UP:
                            float dx = Math.abs(event.getRawX() - startTouchX);
                            float dy = Math.abs(event.getRawY() - startTouchY);
                            if (dx < CLICK_THRESHOLD && dy < CLICK_THRESHOLD) {
                                v.performClick();
                            }
                            return true;
                    }
                }
                return false;
            }
        });
    }

    ////
    //// Level spinner
    ////

    @NonNull
    private ArrayAdapter<String> getLevelAdapter() {
        String[] levelOptions = getResources().getStringArray(R.array.nh_cansim_level_options);

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                android.R.layout.simple_spinner_item, levelOptions) {
            @Override
            public boolean isEnabled(int position) { return position != 0; }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                TextView tv = (TextView) view;
                tv.setTextColor(ContextCompat.getColor(getContext(),
                        position == 0 ? R.color.system_tab_text : R.color.md_theme_dark_onSurface));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    /** " -l N" when a level is picked, "" for the header entry. */
    private String getLevelArg() {
        Object selected = binding.levelSpinner.getSelectedItem();
        if (selected == null) return "";
        String level = selected.toString().trim();
        if (level.isEmpty() || binding.levelSpinner.getSelectedItemPosition() == 0) return "";
        return " -l " + level;
    }

    ////
    //// WebView holder: panes outlive the fragment view (rotation, tab swaps)
    ////

    public static class ICSIMWebViewHolder {
        private static WeakReference<WebView> icsimWebViewRef;
        private static WeakReference<WebView> controlsWebViewRef;
        private static WeakReference<WebView> udsimWebViewRef;

        public static WebView getICSIMWebView(Context context) {
            WebView w = icsimWebViewRef != null ? icsimWebViewRef.get() : null;
            if (w == null) {
                w = new WebView(context.getApplicationContext());
                setupWebView(w);
                icsimWebViewRef = new WeakReference<>(w);
            }
            return w;
        }

        public static WebView getControlsWebView(Context context) {
            WebView w = controlsWebViewRef != null ? controlsWebViewRef.get() : null;
            if (w == null) {
                w = new WebView(context.getApplicationContext());
                setupWebView(w);
                controlsWebViewRef = new WeakReference<>(w);
            }
            return w;
        }

        public static WebView getUDSIMWebView(Context context) {
            WebView w = udsimWebViewRef != null ? udsimWebViewRef.get() : null;
            if (w == null) {
                w = new WebView(context.getApplicationContext());
                setupWebView(w);
                udsimWebViewRef = new WeakReference<>(w);
            }
            return w;
        }

        public static void release() {
            destroyRef(icsimWebViewRef);
            destroyRef(controlsWebViewRef);
            destroyRef(udsimWebViewRef);
            icsimWebViewRef = null;
            controlsWebViewRef = null;
            udsimWebViewRef = null;
        }

        private static void destroyRef(WeakReference<WebView> ref) {
            if (ref != null) {
                WebView w = ref.get();
                if (w != null) {
                    try {
                        w.loadUrl("about:blank");
                        w.stopLoading();
                        w.clearHistory();
                        w.removeAllViews();
                        w.destroy();
                    } catch (Exception ignored) {}
                }
                ref.clear();
            }
        }

        @SuppressLint("SetJavaScriptEnabled")
        private static void setupWebView(WebView webView) {
            webView.getSettings().setJavaScriptEnabled(true);
            webView.getSettings().setDomStorageEnabled(true);
            webView.getSettings().setLoadWithOverviewMode(true);
            webView.getSettings().setUseWideViewPort(true);
            webView.getSettings().setBuiltInZoomControls(true);
            webView.getSettings().setDisplayZoomControls(false);
            webView.setWebViewClient(new WebViewClient());
            webView.setBackgroundColor(Color.BLACK);
        }
    }
}
