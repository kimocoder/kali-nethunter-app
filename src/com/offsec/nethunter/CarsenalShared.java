package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import com.offsec.nethunter.utils.TechToast;

// Shared base of the CARsenal host and its tab fragments: the prefs handle,
// toast + command helpers and the spinner / root file browser utilities every tab uses.
public abstract class CarsenalShared extends Fragment {
    protected static final String TAG = "CANFragment";
    protected static SharedPreferences sharedpreferences;
    protected Activity activity;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        sharedpreferences = requireActivity().getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        super.onCreate(savedInstanceState);
        activity = getActivity();
    }

    // Simplified message helper: TechToast already replaces the previous bar.
    public void showToast(String message) {
        TechToast.show(requireActivity(), message, true);
    }

    ////
    // Bridge side functions
    ////
    public String run_cmd(String cmd) {
        @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        activity.startActivity(intent);
        intent.putExtra("output", cmd);
        return "Command executed: " + cmd;
    }

    // Helper: open TerminalFragment with an initial command; if not possible, fallback to legacy bridge
    public void run_cmd_inapp(@NonNull String cmd) {
        Activity act = getActivity();
        Boolean inappterm;
        inappterm = sharedpreferences.getBoolean("inapp_terminal_enabled", false);
        if (inappterm) {
            try {
                if (act instanceof androidx.appcompat.app.AppCompatActivity) {
                    androidx.appcompat.app.AppCompatActivity app = (androidx.appcompat.app.AppCompatActivity) act;
                    TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                    app.getSupportFragmentManager()
                            .beginTransaction()
                            .replace(R.id.container, tf)
                            .addToBackStack(null)
                            .commitAllowingStateLoss();
                    return;
                }
            } catch (Throwable t) {
                Log.d(TAG, "openTerminalWithCommand fallback due to: " + t.getMessage());
            }
        }
        // In-app preferred but the transaction was not possible (no AppCompatActivity
        // host, or the replace threw), or the pref is off: never leave the command
        // silently unrun — fall back to the NhTerm bridge.
        run_cmd(cmd);
    }

    public boolean isInAppTerminalAvailable() {
        Activity act = getActivity();
        return act instanceof androidx.appcompat.app.AppCompatActivity;
    }

    // Interfaces Spinner (CAN-USB usb device detection only) + Refresh button (ICSim WebView Include)
    public static class SpinnerUtils {
        // Sentinel first row of the device spinner. Other CARsenal tabs compare
        // against these literals — do not externalize or translate them.
        public static final String IFACE_HINT = "Interfaces";
        public static final String USB_HINT = "USB Devices";

        private static final int PROBE_SECONDS = 30;

        public interface SelectionCallback {
            void onInterfaceSelected(String iface);
        }

        public static void setupDeviceInterfaceSpinner(
                Context context,
                ExecutorService executorService,
                ShellExecuter exe,   // legacy parameter kept for signature compatibility
                Spinner spinner,
                View refreshButton,
                SharedPreferences sharedPreferences,
                String sharedPrefKey,
                boolean onlyUsbDevices,
                SelectionCallback callback
        ) {
            RootCommand.init(context);   // idempotent; the shared runner must exist before any probe

            Runnable loadInterfaces = () -> {
                String command = onlyUsbDevices
                        ? "ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$' | sed 's|^|/dev/|'"
                        : "ip -o link show | awk -F': ' '{print $2}' | grep -E '^(can|vcan|slcan)[0-9]+$';" +
                        "ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$' | sed 's|^|/dev/|'";

                CommandResult result = RootCommand.runChrootSync(PROBE_SECONDS, command);

                ArrayList<String> deviceIfaces = new ArrayList<>();
                deviceIfaces.add(onlyUsbDevices ? USB_HINT : IFACE_HINT);

                if (!result.stdout.trim().isEmpty()) {
                    deviceIfaces.addAll(Arrays.asList(result.stdout.split("\n")));
                }

                // Last non-CAN device note (dmesg): root read belongs on this worker,
                // not on the main thread inside the UI update below.
                String detected = null;
                if (!onlyUsbDevices && deviceIfaces.size() > 1) {
                    CommandResult dmesg = RootCommand.runChrootSync(PROBE_SECONDS,
                            "dmesg | grep \"now attached to\" | tail -1 | awk '{ $1=$2=$3=$4=\"\"; print substr($0, 5) }'");
                    detected = dmesg.stdout.trim();
                }
                final String detectedDevice = detected;

                new Handler(Looper.getMainLooper()).post(() -> {
                    ArrayAdapter<String> adapter = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, deviceIfaces) {
                        @Override
                        public boolean isEnabled(int position) { return position != 0; }

                        @NonNull
                        @Override
                        public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                            View view = super.getDropDownView(position, convertView, parent);
                            TextView tv = (TextView) view;
                            tv.setTextColor(position == 0
                                    ? ContextCompat.getColor(context, R.color.system_tab_text)
                                    : ContextCompat.getColor(context, R.color.md_theme_dark_onSurface));
                            return view;
                        }
                    };

                    spinner.setAdapter(adapter);

                    // Restore previous selection
                    String prevIface = sharedPreferences.getString(sharedPrefKey + "_name", null);
                    int selectionIndex = 0;
                    if (prevIface != null && deviceIfaces.contains(prevIface)) {
                        selectionIndex = deviceIfaces.indexOf(prevIface);
                    } else if (deviceIfaces.size() > 1) {
                        selectionIndex = 1;
                    }

                    spinner.setSelection(selectionIndex);
                    callback.onInterfaceSelected(deviceIfaces.get(selectionIndex));

                    spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                        @Override
                        public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                            if (pos != 0) {
                                String selected = parentView.getItemAtPosition(pos).toString();
                                sharedPreferences.edit().putString(sharedPrefKey + "_name", selected).apply();
                                callback.onInterfaceSelected(selected);
                            }
                        }
                        @Override
                        public void onNothingSelected(AdapterView<?> parentView) {
                            callback.onInterfaceSelected(deviceIfaces.get(0));
                        }
                    });

                    // Show last detected non-CAN device
                    if (detectedDevice != null && !detectedDevice.isEmpty() && !detectedDevice.matches("^(can|vcan|slcan)\\d+$")) {
                        TechToast.show(context, detectedDevice);
                    }
                });
            };

            // Refresh button reloads WebViews safely
            if (refreshButton != null) {
                refreshButton.setOnClickListener(v -> {
                    TechToast.show(context, R.string.nh_cancar_refresh_devices);
                    executorService.submit(loadInterfaces);
                    refreshIcsimDisplays(context, executorService);
                });
            }

            executorService.submit(loadInterfaces);
        }

        // Simulator tab only: re-parent the cached ICSim WebViews, then reload them
        // when the icsim process is actually running (ps check on a worker thread).
        private static void refreshIcsimDisplays(Context context, ExecutorService executorService) {
            if (!(context instanceof Activity)) return;
            Activity activity = (Activity) context;

            TabLayout tabLayout = activity.findViewById(R.id.tabLayoutCAN);
            if (tabLayout == null || tabLayout.getSelectedTabPosition() != 4) return;   // Simulator tab

            FrameLayout icsimContainer = activity.findViewById(R.id.icsim_container);
            FrameLayout controlsContainer = activity.findViewById(R.id.controls_container);
            FrameLayout udsimContainer = activity.findViewById(R.id.udsim_container);

            WebView icsimView = CarsenalSimFragment.ICSIMWebViewHolder.getICSIMWebView(context);
            WebView controlsView = CarsenalSimFragment.ICSIMWebViewHolder.getControlsWebView(context);
            WebView udsimView = CarsenalSimFragment.ICSIMWebViewHolder.getUDSIMWebView(context);

            // Remove from any old parent
            if (icsimView.getParent() != null) ((ViewGroup) icsimView.getParent()).removeView(icsimView);
            if (controlsView.getParent() != null) ((ViewGroup) controlsView.getParent()).removeView(controlsView);
            if (udsimView.getParent() != null) ((ViewGroup) udsimView.getParent()).removeView(udsimView);

            if (icsimContainer == null || controlsContainer == null || udsimContainer == null) return;

            // Re-add to containers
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

            TechToast.show(context, R.string.nh_cancar_refresh_icsim);

            // Reload only if ICSIM process is running; the ps check is root I/O,
            // so it runs on the caller's executor and posts the reloads back.
            executorService.execute(() -> {
                CommandResult running = RootCommand.runChrootSync(PROBE_SECONDS, "ps aux | pgrep 'icsim'");
                if (running.stdout.trim().isEmpty()) return;
                new Handler(Looper.getMainLooper()).post(() -> {
                    icsimView.loadUrl("http://localhost:6080/vnc.html?autoconnect=true&resize=scale&view_only=true");
                    controlsView.loadUrl("http://localhost:6081/vnc.html?autoconnect=true&resize=scale");
                    udsimView.loadUrl("http://localhost:6082/vnc.html?autoconnect=true&resize=scale");
                });
            });
        }
    }

    // Custom Browse Button : Chroot
    public static class RootFileBrowserDialog {
        private static final int BROWSE_SECONDS = 15;
        // One shared daemon: browsing taps must never run root I/O on the calling thread
        private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "nh-cancar-browse");
            thread.setDaemon(true);
            return thread;
        });

        private final Context context;
        private final OnFileSelectedListener listener;
        private final Handler main = new Handler(Looper.getMainLooper());
        private androidx.appcompat.app.AlertDialog dialog;
        private ArrayAdapter<String> adapter;
        private String currentPath = "/";
        private boolean loading;

        public interface OnFileSelectedListener {
            void onFileSelected(String filePath);
        }

        public RootFileBrowserDialog(Context context, OnFileSelectedListener listener) {
            this.context = context;
            this.listener = listener;
        }

        public void show() {
            RootCommand.init(context);   // idempotent
            adapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1);
            dialog = new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_cancar_browse_title)
                    .setNegativeButton(R.string.cancel, (d, which) -> d.dismiss())
                    // No builder click listener: AlertController dismisses after any
                    // non-single-choice item tap, which closed the browser on the first
                    // folder. Our own listener on the list keeps it open while navigating.
                    .setAdapter(adapter, null)
                    .create();
            dialog.show();
            dialog.getListView().setOnItemClickListener((parent, view, position, id) -> onItemSelected(position));
            loadDirectory("/");
        }

        private void onItemSelected(int position) {
            if (loading) return;   // still listing
            String selectedItem = adapter.getItem(position);
            if (selectedItem == null) return;
            if (selectedItem.equals("..")) {
                loadDirectory(goUp(currentPath));
            } else if (selectedItem.endsWith("/")) {
                loadDirectory(currentPath + selectedItem);
            } else {
                dialog.dismiss();
                listener.onFileSelected(currentPath + selectedItem);
            }
        }

        private void loadDirectory(String path) {
            currentPath = path;
            loading = true;
            adapter.clear();
            if (!path.equals("/")) {
                adapter.add("..");
            }
            adapter.add(context.getString(R.string.nh_cancar_browse_loading));
            adapter.notifyDataSetChanged();

            EXECUTOR.execute(() -> {
                ArrayList<String> items = new ArrayList<>();
                CommandResult result = RootCommand.runChrootSync(BROWSE_SECONDS,
                        "ls -p " + ShellExecuter.shellEscape(path));
                if (!result.stdout.isEmpty()) {
                    String[] lines = result.stdout.split("\n");
                    for (String line : lines) {
                        line = line.trim();
                        if (!line.isEmpty()) {
                            items.add(line);
                        }
                    }
                }
                main.post(() -> {
                    if (dialog == null || !dialog.isShowing()) return;
                    loading = false;
                    adapter.clear();
                    if (!path.equals("/")) {
                        adapter.add("..");
                    }
                    adapter.addAll(items);
                    adapter.notifyDataSetChanged();
                });
            });
        }

        private String goUp(String path) {
            if (path.equals("/")) return path;

            String newPath = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            int lastSlash = newPath.lastIndexOf('/');
            if (lastSlash >= 0) {
                newPath = newPath.substring(0, lastSlash + 1);
            } else {
                newPath = "/";
            }
            return newPath;
        }
    }
}
