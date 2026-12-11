package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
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
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.view.ViewCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.utils.ShellExecuter;

import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalSimFragment extends CarsenalShared {
    private final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private static final String ICSIM_SCRIPT_PATH = "/opt/car_hacking/icsim_service.sh";
    private static final String UDSIM_SCRIPT_PATH = "/opt/car_hacking/udsim_service.sh";
    private static final long SHORT_DELAY = 1000;
    private static final long LONG_DELAY = 2000;
    private FrameLayout floatingContainer;
    private String selected_caniface = "";
    private TextInputEditText udsimConfigEdit;

    @RequiresApi(api = Build.VERSION_CODES.O)
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.carsenal_sim, container, false);

        Spinner spinner = rootView.findViewById(R.id.device_interface);
        ImageButton refreshBtn = rootView.findViewById(R.id.refreshUSB);

        // Setup device interface spinner
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                spinner,
                refreshBtn,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> selected_caniface = iface
        );

        // Level Spinner
        Spinner levelList = rootView.findViewById(R.id.level_spinner);
        levelList.setAdapter(getStringArrayAdapter());
        levelList.setSelection(0);
        levelList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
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

        // Todo : Move perm to PermissionCheck
        if (!Settings.canDrawOverlays(requireContext())) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + requireContext().getPackageName()));
            startActivity(intent);
        }

        udsimConfigEdit = rootView.findViewById(R.id.udsim_config_path);
        ImageButton udsimBrowseBtn = rootView.findViewById(R.id.udsim_config_browse);

        udsimBrowseBtn.setOnClickListener(v -> {
            RootFileBrowserDialog browser = new RootFileBrowserDialog(requireContext(), udsimConfigEdit::setText);
            browser.show();
        });

        WebView icsimView = ICSIMWebViewHolder.getICSIMWebView(requireContext());
        WebView controlsView = ICSIMWebViewHolder.getControlsWebView(requireContext());
        WebView udsimView = ICSIMWebViewHolder.getUDSIMWebView(requireContext());

        Button floatICSIM = rootView.findViewById(R.id.floating_icsim);
        floatICSIM.setOnClickListener(v -> toggleFloatingICSIM(icsimView, udsimView));

        FrameLayout icsimContainer = rootView.findViewById(R.id.icsim_container);
        FrameLayout controlsContainer = rootView.findViewById(R.id.controls_container);
        controlsContainer.setVisibility(View.GONE);
        FrameLayout udsimContainer = rootView.findViewById(R.id.udsim_container);

        // Remove from previous parent if needed
        if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
        if (controlsView.getParent() != null) ((ViewGroup) controlsView.getParent()).removeView(controlsView);
        if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);

        // Attach WebViews once
        icsimContainer.addView(icsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        controlsContainer.addView(controlsView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));
        udsimContainer.addView(udsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Buttons
        rootView.findViewById(R.id.run_icsim).setOnClickListener(v -> runICSIM(icsimView, controlsView, levelList, udsimView));
        rootView.findViewById(R.id.stop_icsim).setOnClickListener(v -> stopICSIM(icsimView, controlsView, udsimView));

        // Auto-restore ICSim session if running
        executorService.submit(() -> {
            if (isICSIMRunning()) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    // Remove from floating if present
                    if (floatingContainer != null) removeFloatingWebViews(icsimView, udsimView);

                    icsimContainer.removeAllViews();
                    controlsContainer.removeAllViews();
                    udsimContainer.removeAllViews();

                    icsimContainer.addView(icsimView, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                    ));
                    controlsContainer.addView(controlsView, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                    ));
                    udsimContainer.addView(udsimView, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                    ));

                    icsimView.loadUrl("http://localhost:6080/vnc.html?autoconnect=true&resize=scale&view_only=true");
                    controlsView.loadUrl("http://localhost:6081/vnc.html?autoconnect=true&resize=scale");
                    udsimView.loadUrl("http://localhost:6082/vnc.html?autoconnect=true&resize=scale");

                    Toast.makeText(requireContext(), "Restored ICSim and UDSim sessions...", Toast.LENGTH_SHORT).show();
                });
            }
        });

        return rootView;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        // Ensure floating overlay is removed and WebViews are cleaned up
        try {
            if (floatingContainer != null) {
                WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
                wm.removeViewImmediate(floatingContainer);
                floatingContainer = null;
            }
        } catch (Exception ignored) {}
        ICSIMWebViewHolder.release();
    }

    private void runICSIM(WebView icsimView, WebView controlsView, Spinner levelList, WebView udsimView) {
        if (!selected_caniface.isEmpty() && !selected_caniface.equals("Interfaces")) {

            String udsimConfig = (udsimConfigEdit != null && udsimConfigEdit.getText() != null)
                    ? udsimConfigEdit.getText().toString().trim()
                    : "";
            String combinedCmd = "su -c 'sh " + ICSIM_SCRIPT_PATH + " " + selected_caniface;
            String levelValue = getVisibleParam(levelList);

            if (!levelValue.isEmpty()) {
                combinedCmd += levelValue;
            }
            combinedCmd += " && sh " + UDSIM_SCRIPT_PATH + " " + selected_caniface;
            if (!udsimConfig.isEmpty()) {
                combinedCmd += " -c \"" + udsimConfig + "\"";
            }
            combinedCmd += "'";
            run_cmd_inapp(combinedCmd);
            showToast("Running ICSim and UDSim...");

            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                icsimView.loadUrl("http://localhost:6080/vnc.html?autoconnect=true&resize=scale&view_only=true");
                controlsView.loadUrl("http://localhost:6081/vnc.html?autoconnect=true&resize=scale");
                udsimView.loadUrl("http://localhost:6082/vnc.html?autoconnect=true&resize=scale");
            }, SHORT_DELAY + LONG_DELAY);

        } else {
            showToast("Please set a CAN interface!");
        }
    }

    private void stopICSIM(WebView icsimView, WebView controlsView, WebView udsimView) {
        run_cmd_inapp("su -c 'sh " + ICSIM_SCRIPT_PATH + " stop;sh " + UDSIM_SCRIPT_PATH + " stop'");
        showToast("Stopping ICSim and UDSim...");
        icsimView.setBackgroundColor(Color.BLACK);
        icsimView.loadUrl("about:blank");
        controlsView.setBackgroundColor(Color.BLACK);
        controlsView.loadUrl("about:blank");
        udsimView.setBackgroundColor(Color.BLACK);
        udsimView.loadUrl("about:blank");
    }

    @RequiresApi(api = Build.VERSION_CODES.O)
    private void toggleFloatingICSIM(WebView icsimView, WebView udsimView) {
        if (floatingContainer == null) {
            // Show both inside floating window
            showFloatingWebView(icsimView, udsimView);
        } else {
            // Restore both back to their containers
            removeFloatingWebViews(icsimView, udsimView);
        }
    }

    // Remove floating container and restore BOTH WebViews
    private void removeFloatingWebViews(WebView icsimView, WebView udsimView) {
        if (floatingContainer != null) {
            WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
            try {
                wm.removeView(floatingContainer);
            } catch (IllegalArgumentException ignored) {}
            floatingContainer = null;

            // Restore ICSIM WebView
            FrameLayout icsimContainer = requireView().findViewById(R.id.icsim_container);
            if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
            icsimContainer.addView(icsimView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
            ));

            // Restore UDSIM WebView
            FrameLayout udsimContainer = requireView().findViewById(R.id.udsim_container);
            if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);
            udsimContainer.addView(udsimView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
            ));
        }
    }

    // Show BOTH ICSIM + UDSIM WebViews in floating overlay
    @RequiresApi(api = Build.VERSION_CODES.O)
    private void showFloatingWebView(WebView icsimView, WebView udsimView) {
        if (floatingContainer != null) return;

        final WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);

        // Detach WebViews if they already have a parent
        if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
        if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);

        floatingContainer = new FrameLayout(requireContext());
        int floatingInitialWidth = 800;
        int floatingInitialHeight = 600;
        floatingContainer.setLayoutParams(new FrameLayout.LayoutParams(floatingInitialWidth, floatingInitialHeight));

        MaterialCardView cardView = new MaterialCardView(requireContext());
        FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        );
        cardParams.setMargins(20, 0, 20, 10);
        cardView.setLayoutParams(cardParams);
        cardView.setRadius(16f);
        cardView.setCardElevation(8f);
        cardView.setStrokeWidth(4);
        cardView.setPreventCornerOverlap(false);

        // 🔹 Vertical layout wrapper for ICSIM + UDSIM
        LinearLayout verticalWrapper = new LinearLayout(requireContext());
        verticalWrapper.setOrientation(LinearLayout.VERTICAL);
        verticalWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT
        ));

        // Inner wrapper for ICSIM
        FrameLayout icsimWrapper = new FrameLayout(requireContext());
        icsimWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));
        icsimWrapper.addView(icsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Inner wrapper for UDSIM
        FrameLayout udsimWrapper = new FrameLayout(requireContext());
        udsimWrapper.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ));
        udsimWrapper.addView(udsimView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));

        // Add both wrappers to vertical layout
        verticalWrapper.addView(icsimWrapper);
        verticalWrapper.addView(udsimWrapper);

        // Transparent overlay for touch handling
        View overlay = new View(requireContext());
        overlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));
        overlay.setBackgroundColor(Color.TRANSPARENT);

        // Add everything inside card
        cardView.addView(verticalWrapper);
        cardView.addView(overlay);
        floatingContainer.addView(cardView);

        // Close button
        ImageButton closeBtn = new ImageButton(requireContext());
        closeBtn.setImageResource(R.drawable.ic_close_red);
        FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(80, 80);
        closeParams.gravity = Gravity.TOP | Gravity.END;
        closeBtn.setLayoutParams(closeParams);
        floatingContainer.addView(closeBtn);
        ViewCompat.setElevation(closeBtn, 16f);

        closeBtn.setOnClickListener(v -> removeFloatingWebViews(icsimView, udsimView));

        final WindowManager.LayoutParams layoutParams = new WindowManager.LayoutParams(
                floatingInitialWidth, floatingInitialHeight,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = 100;
        layoutParams.y = 100;

        wm.addView(floatingContainer, layoutParams);

        // Touch for move/resize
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

    private boolean isICSIMRunning() {
        String output = exe.RunAsChrootOutput("pgrep -f icsim_service.sh");
        return output != null && !output.trim().isEmpty();
    }

    @NonNull
    private ArrayAdapter<String> getStringArrayAdapter() {
        final String[] levelOptions = {"Level", "0", "1", "2"};

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                android.R.layout.simple_spinner_item, levelOptions) {
            @Override
            public boolean isEnabled(int position) { return position != 0; }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                TextView tv = (TextView) view;
                tv.setTextColor(position == 0 ? Color.GRAY : Color.WHITE);
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private String getVisibleParam(View view) {
        if (view.getVisibility() == View.VISIBLE && view instanceof Spinner) {
            String selected = ((Spinner) view).getSelectedItem().toString().trim();
            if (!selected.isEmpty() && !selected.equals("Level")) return " -l " + selected;
        }
        return "";
    }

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
