package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.tabs.TabLayout;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;

// Shared base of the CARsenal host and its tab fragments: the prefs handle,
// toast + command helpers and the spinner / root file browser utilities every tab uses.
public abstract class CarsenalShared extends Fragment {
    protected static final String TAG = "CANFragment";
    protected static SharedPreferences sharedpreferences;
    protected Activity activity;
    private Toast currentToast;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        sharedpreferences = requireActivity().getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        super.onCreate(savedInstanceState);
        activity = getActivity();
    }

    // Simplified Toast function
    public void showToast(String message) {
        if (currentToast != null) {
            currentToast.cancel();
        }
        currentToast = Toast.makeText(requireActivity().getApplicationContext(), message, Toast.LENGTH_LONG);
        currentToast.show();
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
        } else {
            // Fallback to previous behavior using NhTerm bridge
            run_cmd(cmd);
        }

    }

    public boolean isInAppTerminalAvailable() {
        Activity act = getActivity();
        return act instanceof androidx.appcompat.app.AppCompatActivity;
    }

    // Interfaces Spinner (CAN-USB usb device detection only) + Refresh button (ICSim WebView Include)
    public static class SpinnerUtils {
        public interface SelectionCallback {
            void onInterfaceSelected(String iface);
        }

        public static void setupDeviceInterfaceSpinner(
                Context context,
                ExecutorService executorService,
                ShellExecuter exe,
                Spinner spinner,
                View refreshButton,
                SharedPreferences sharedPreferences,
                String sharedPrefKey,
                boolean onlyUsbDevices,
                SelectionCallback callback
        ) {
            Runnable loadInterfaces = () -> {
                String command = onlyUsbDevices
                        ? "ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$' | sed 's|^|/dev/|'"
                        : "ip -o link show | awk -F': ' '{print $2}' | grep -E '^(can|vcan|slcan)[0-9]+$';" +
                        "ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$' | sed 's|^|/dev/|'";

                String result = exe.RunAsChrootOutput(command);

                ArrayList<String> deviceIfaces = new ArrayList<>();
                deviceIfaces.add(onlyUsbDevices ? "USB Devices" : "Interfaces");

                if (result != null && !result.trim().isEmpty()) {
                    deviceIfaces.addAll(Arrays.asList(result.split("\n")));
                }

                new Handler(Looper.getMainLooper()).post(() -> {
                    ArrayAdapter<String> adapter = new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, deviceIfaces) {
                        @Override
                        public boolean isEnabled(int position) { return position != 0; }

                        @NonNull
                        @Override
                        public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                            View view = super.getDropDownView(position, convertView, parent);
                            TextView tv = (TextView) view;
                            tv.setTextColor(position == 0 ? Color.GRAY : Color.WHITE);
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
                    if (!onlyUsbDevices && deviceIfaces.size() > 1) {
                        String detected = exe.RunAsChrootOutput(
                                "dmesg | grep \"now attached to\" | tail -1 | awk '{ $1=$2=$3=$4=\"\"; print substr($0, 5) }'"
                        );
                        if (detected != null && !detected.isEmpty() && !detected.matches("^(can|vcan|slcan)\\d+$")) {
                            Toast.makeText(context, detected, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            };

            // Refresh button reloads WebViews safely
            if (refreshButton != null) {
                refreshButton.setOnClickListener(v -> {
                    Toast.makeText(context, "Refreshing Devices...", Toast.LENGTH_SHORT).show();
                    executorService.submit(loadInterfaces);

                    if (context instanceof Activity) {
                        Activity activity = (Activity) context;

                        TabLayout tabLayout = activity.findViewById(R.id.tabLayoutCAN);
                        int selectedTabIndex = tabLayout.getSelectedTabPosition();

                        if (selectedTabIndex == 4) { // Only run ICSim refresh on Simulator tab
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

                            // Re-add to containers
                            if (icsimContainer != null && controlsContainer != null && udsimContainer != null) {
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

                                // Reload only if ICSIM process is running
                                String output = exe.RunAsChrootOutput("ps aux | pgrep 'icsim'");
                                if (output != null && !output.isEmpty()) {
                                    icsimView.loadUrl("http://localhost:6080/vnc.html?autoconnect=true&resize=scale&view_only=true");
                                    controlsView.loadUrl("http://localhost:6081/vnc.html?autoconnect=true&resize=scale");
                                    udsimView.loadUrl("http://localhost:6082/vnc.html?autoconnect=true&resize=scale");
                                }

                                Toast.makeText(context, "Refreshing ICSim and UDSim display...", Toast.LENGTH_SHORT).show();
                            }
                        }
                    }
                });
            }

            executorService.submit(loadInterfaces);
        }
    }

    // Custom Browse Button : Chroot
    public static class RootFileBrowserDialog {
        private final Context context;
        private final ShellExecuter exe = new ShellExecuter();
        private final OnFileSelectedListener listener;

        public interface OnFileSelectedListener {
            void onFileSelected(String filePath);
        }

        public RootFileBrowserDialog(Context context, OnFileSelectedListener listener) {
            this.context = context;
            this.listener = listener;
        }

        public void show() {
            String currentPath = "/";
            showDirectory(currentPath);
        }

        private void showDirectory(String path) {
            ArrayList<String> items = loadDirectory(path);

            if (!path.equals("/")) {
                items.add(0, "..");
            }

            String[] itemArray = items.toArray(new String[0]);

            AlertDialog.Builder builder = new AlertDialog.Builder(context);
            builder.setTitle("Select File");
            builder.setItems(itemArray, (dialog, which) -> {
                String selectedItem = itemArray[which];
                if (selectedItem.equals("..")) {
                    String parentPath = goUp(path);
                    showDirectory(parentPath);
                } else if (selectedItem.endsWith("/")) {
                    showDirectory(path + selectedItem);
                } else {
                    listener.onFileSelected(path + selectedItem);
                }
            });
            builder.setNegativeButton("Cancel", (dialog, which) -> dialog.dismiss());

            AlertDialog dialog = builder.create();

            dialog.setOnShowListener(d -> {
                Button cancelButton = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
                if (cancelButton != null) {
                    cancelButton.setTextColor(Color.WHITE);
                }
            });

            dialog.show();
        }

        private ArrayList<String> loadDirectory(String path) {
            ArrayList<String> result = new ArrayList<>();
            String output = exe.RunAsChrootOutput("ls -p " + path);

            if (output != null && !output.isEmpty()) {
                String[] lines = output.split("\n");
                for (String line : lines) {
                    line = line.trim();
                    if (!line.isEmpty()) {
                        result.add(line);
                    }
                }
            }
            return result;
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
