package com.offsec.nethunter;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.utils.BootKali;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

public class CarsenalMainFragment extends CarsenalShared {
    final ShellExecuter exe = new ShellExecuter();
    private static final long SHORT_DELAY = 1000L;
    private Context context;
    private TextView SelectedIface;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.carsenal_main, container, false);

        // Common used variables
        SelectedIface = rootView.findViewById(R.id.can_iface);

        final EditText selected_vin = rootView.findViewById(R.id.vin_number);

        // First run
        boolean setupdone = sharedpreferences.getBoolean("carsenal_setup_done", false);
        if (!setupdone) {
            ((CARsenalFragment) getParentFragment()).SetupDialog();
        }

        // Attach and Daemon
        // ldattach
        Button LdAttachButton = rootView.findViewById(R.id.start_ldattach);

        // Access SharedPreferences
        SharedPreferences ldAttach_prefs = requireActivity().getSharedPreferences("ldAttach_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorLdAttach = ldAttach_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_ldAttach = ldAttach_prefs.getString("ldAttach_cmd", "ldattach --debug --speed 38400 --eightbits --noparity --onestopbit --iflag -ICRNL,INLCR,-IXOFF 29 /dev/rfcomm0");
        String[] ldAttachCmdHolder = {savedCmd_ldAttach};

        LdAttachButton.setOnClickListener(v -> {
            String ldAttachRun = ldAttachCmdHolder[0];

            if (!ldAttachRun.isEmpty()) {
                run_cmd(ldAttachRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your ldattach command!");
            }
        });

        // Long click lets user edit the command
        LdAttachButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_ldAttach = new AlertDialog.Builder(requireContext());
            builder_ldAttach.setTitle("Edit Command");

            final EditText input_ldAttach = new EditText(requireContext());
            input_ldAttach.setText(ldAttachCmdHolder[0]);
            builder_ldAttach.setView(input_ldAttach);

            builder_ldAttach.setPositiveButton("Save", (dialog, which) -> {
                String newLdAttachCmd = input_ldAttach.getText().toString();
                ldAttachCmdHolder[0] = newLdAttachCmd;

                // Save to SharedPreferences
                editorLdAttach.putString("ldAttach_cmd", newLdAttachCmd);
                editorLdAttach.apply();

                showToast("Command updated!");
            });

            builder_ldAttach.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_ldAttach.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // slcand
        Button SlcandButton = rootView.findViewById(R.id.start_slcand);

        // Access SharedPreferences
        SharedPreferences slcand_prefs = requireActivity().getSharedPreferences("slcand_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorSlcand = slcand_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_slcand = slcand_prefs.getString("slcand_cmd", "slcand -s6 -t sw -S 200000 /dev/ttyUSB0");
        String[] slcandCmdHolder = {savedCmd_slcand};

        SlcandButton.setOnClickListener(v -> {
            String slcandRun = slcandCmdHolder[0];

            if (!slcandRun.isEmpty()) {
                run_cmd(slcandRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your slcand command!");
            }
        });

        // Long click lets user edit the command
        SlcandButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_slcand = new AlertDialog.Builder(requireContext());
            builder_slcand.setTitle("Edit Command");

            final EditText input_slcand = new EditText(requireContext());
            input_slcand.setText(slcandCmdHolder[0]);
            builder_slcand.setView(input_slcand);

            builder_slcand.setPositiveButton("Save", (dialog, which) -> {
                String newSlcandCmd = input_slcand.getText().toString();
                slcandCmdHolder[0] = newSlcandCmd;

                // Save to SharedPreferences
                editorSlcand.putString("slcand_cmd", newSlcandCmd);
                editorSlcand.apply();

                showToast("Command updated!");
            });

            builder_slcand.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_slcand.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // slcan_attach
        Button SlcanAttachButton = rootView.findViewById(R.id.start_slcanattach);

        // Access SharedPreferences
        SharedPreferences slcanAttach_prefs = requireActivity().getSharedPreferences("slcanAttach_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorSlcanAttach = slcanAttach_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_slcanAttach = slcanAttach_prefs.getString("slcanAttach_cmd", "slcan_attach -s6 -o /dev/ttyUSB0");
        String[] slcanAttachCmdHolder = {savedCmd_slcanAttach};

        SlcanAttachButton.setOnClickListener(v -> {
            String slcanAttachRun = slcanAttachCmdHolder[0];

            if (!slcanAttachRun.isEmpty()) {
                run_cmd(slcanAttachRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your slcan_attach command!");
            }
        });

        // Long click lets user edit the command
        SlcanAttachButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_slcanAttach = new AlertDialog.Builder(requireContext());
            builder_slcanAttach.setTitle("Edit Command");

            final EditText input_slcanAttach = new EditText(requireContext());
            input_slcanAttach.setText(slcanAttachCmdHolder[0]);
            builder_slcanAttach.setView(input_slcanAttach);

            builder_slcanAttach.setPositiveButton("Save", (dialog, which) -> {
                String newSlcanAttachCmd = input_slcanAttach.getText().toString();
                slcanAttachCmdHolder[0] = newSlcanAttachCmd;

                // Save to SharedPreferences
                editorSlcanAttach.putString("slcanAttach_cmd", newSlcanAttachCmd);
                editorSlcanAttach.apply();

                showToast("Command updated!");
            });

            builder_slcanAttach.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_slcanAttach.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // hlcan
        Button hlcandButton = rootView.findViewById(R.id.start_hlcand);

        // Access SharedPreferences
        SharedPreferences hlcand_prefs = requireActivity().getSharedPreferences("hlcand_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorHlcand = hlcand_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_hlcand = hlcand_prefs.getString("hlcand_cmd", "hlcand -F -s 500000 /dev/ttyUSB0");
        String[] hlcandCmdHolder = {savedCmd_hlcand};

        hlcandButton.setOnClickListener(v -> {
            String hlcandRun = hlcandCmdHolder[0];

            if (!hlcandRun.isEmpty()) {
                run_cmd(hlcandRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your hlcand command!");
            }
        });

        // Long click lets user edit the command
        hlcandButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_hlcand = new AlertDialog.Builder(requireContext());
            builder_hlcand.setTitle("Edit Command");

            final EditText input_hlcand = new EditText(requireContext());
            input_hlcand.setText(hlcandCmdHolder[0]);
            builder_hlcand.setView(input_hlcand);

            builder_hlcand.setPositiveButton("Save", (dialog, which) -> {
                String newHlcandCmd = input_hlcand.getText().toString();
                hlcandCmdHolder[0] = newHlcandCmd;

                // Save to SharedPreferences
                editorHlcand.putString("hlcand_cmd", newHlcandCmd);
                editorHlcand.apply();

                showToast("Command updated!");
            });

            builder_hlcand.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_hlcand.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // Rfcomm Binder
        Button RfcommBinderButton = rootView.findViewById(R.id.start_rfcommbinder);

        // Access SharedPreferences
        SharedPreferences rfcommBinder_prefs = requireActivity().getSharedPreferences("rfcommBinder_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorRfcommBinder = rfcommBinder_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_rfcomm_binder = rfcommBinder_prefs.getString("rfcommBinder_cmd", "rfcomm bind vcan0 00:AA:BB:CC:DD:EE:FF");
        String[] rfcommBinderCmdHolder = {savedCmd_rfcomm_binder};

        RfcommBinderButton.setOnClickListener(v -> {
            String rfcommBinderRun = rfcommBinderCmdHolder[0];

            if (!rfcommBinderRun.isEmpty()) {
                run_cmd(rfcommBinderRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your rfcomm binder command!");
            }
        });

        // Long click lets user edit the command
        RfcommBinderButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_rfcommBinder = new AlertDialog.Builder(requireContext());
            builder_rfcommBinder.setTitle("Edit Command");

            final EditText input_rfcomm_binder = new EditText(requireContext());
            input_rfcomm_binder.setText(rfcommBinderCmdHolder[0]);
            builder_rfcommBinder.setView(input_rfcomm_binder);

            builder_rfcommBinder.setPositiveButton("Save", (dialog, which) -> {
                String newRfcommBinderCmd = input_rfcomm_binder.getText().toString();
                rfcommBinderCmdHolder[0] = newRfcommBinderCmd;

                // Save to SharedPreferences
                editorRfcommBinder.putString("rfcommBinder_cmd", newRfcommBinderCmd);
                editorRfcommBinder.apply();

                showToast("Command updated!");
            });

            builder_rfcommBinder.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_rfcommBinder.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // Rfcomm Connect
        Button RfcommConnectButton = rootView.findViewById(R.id.start_rfcommconnect);

        // Access SharedPreferences
        SharedPreferences rfcommConnect_prefs = requireActivity().getSharedPreferences("rfcommConnect_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorRfcommConnect = rfcommConnect_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_rfcomm_connect = rfcommConnect_prefs.getString("rfcommConnect_cmd", "rfcomm connect /dev/ttyS0 00:AA:BB:CC:DD:EE:FF");
        String[] rfcommConnectCmdHolder = {savedCmd_rfcomm_connect};

        RfcommConnectButton.setOnClickListener(v -> {
            String rfcommConnectRun = rfcommConnectCmdHolder[0];

            if (!rfcommConnectRun.isEmpty()) {
                run_cmd(rfcommConnectRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your rfcomm connect command!");
            }
        });

        // Long click lets user edit the command
        RfcommConnectButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_rfcommConnect = new AlertDialog.Builder(requireContext());
            builder_rfcommConnect.setTitle("Edit Command");

            final EditText input_rfcomm_connect = new EditText(requireContext());
            input_rfcomm_connect.setText(rfcommConnectCmdHolder[0]);
            builder_rfcommConnect.setView(input_rfcomm_connect);

            builder_rfcommConnect.setPositiveButton("Save", (dialog, which) -> {
                String newRfcommConnectCmd = input_rfcomm_connect.getText().toString();
                rfcommConnectCmdHolder[0] = newRfcommConnectCmd;

                // Save to SharedPreferences
                editorRfcommConnect.putString("rfcommConnect_cmd", newRfcommConnectCmd);
                editorRfcommConnect.apply();

                showToast("Command updated!");
            });

            builder_rfcommConnect.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_rfcommConnect.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // Socketcand
        Button SocketcandButton = rootView.findViewById(R.id.start_socketcand);

        // Access SharedPreferences
        SharedPreferences socketcand_prefs = requireActivity().getSharedPreferences("socketcand_prefs", Context.MODE_PRIVATE);
        SharedPreferences.Editor editorSocketcand = socketcand_prefs.edit();

        // Load the saved command or use a default
        String savedCmd_socketcand = socketcand_prefs.getString("socketcand_cmd", "socketcand -v -l wlan0 -i vcan0");
        String[] socketcandCmdHolder = {savedCmd_socketcand};

        SocketcandButton.setOnClickListener(v -> {
            String socketcandRun = socketcandCmdHolder[0];

            if (!socketcandRun.isEmpty()) {
                run_cmd(socketcandRun);
                showToast("Press CTRL+C to stop.");
            } else {
                showToast("Please set your rfcomm connect command!");
            }
        });

        // Long click lets user edit the command
        SocketcandButton.setOnLongClickListener(v -> {
            AlertDialog.Builder builder_socketcand = new AlertDialog.Builder(requireContext());
            builder_socketcand.setTitle("Edit Command");

            final EditText input_socketcand = new EditText(requireContext());
            input_socketcand.setText(socketcandCmdHolder[0]);
            builder_socketcand.setView(input_socketcand);

            builder_socketcand.setPositiveButton("Save", (dialog, which) -> {
                String newsocketcandCmd = input_socketcand.getText().toString();
                socketcandCmdHolder[0] = newsocketcandCmd;

                // Save to SharedPreferences
                editorSocketcand.putString("socketcand_cmd", newsocketcandCmd);
                editorSocketcand.apply();

                showToast("Command updated!");
            });

            builder_socketcand.setNegativeButton("Cancel", (dialog, which) -> dialog.cancel());

            AlertDialog dialog = builder_socketcand.create();
            dialog.setOnShowListener(d -> {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(Color.WHITE);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(Color.WHITE);
            });
            dialog.show();
            return true; // long click handled
        });

        // Interfaces
        // Can Type Spinner
        final Spinner canTypeList = rootView.findViewById(R.id.cantype_spinner);
        ArrayAdapter<String> adapter = getStringArrayAdapter();
        canTypeList.setAdapter(adapter);
        canTypeList.setSelection(0);  // Set initial selection to "Type"

        canTypeList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                if (pos != 0) { // Ignore "Type" hint
                    String cantype_selected = parentView.getItemAtPosition(pos).toString();
                    sharedpreferences.edit().putString("cantype_selected", cantype_selected).apply();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
                // Do nothing
            }
        });

        // Start CAN interface
        Button StartCanButton = rootView.findViewById(R.id.start_caniface);
        StartCanButton.setOnClickListener(v -> {
            String selected_caniface = SelectedIface.getText().toString().trim();
            String interface_type = sharedpreferences.getString("cantype_selected", "").trim();

            // Read MTU and Txqueuelen values from SharedPreferences
            SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);
            String selected_mtu = prefs.getString("mtu_value", "").trim();
            String selected_txqueuelen = prefs.getString("txq_value", "").trim();

            // Basic validation
            if (selected_caniface.isEmpty()) {
                showToast("Please set a CAN interface!");
                return;
            }
            if (!selected_caniface.matches("^(can|vcan|slcan)[0-9]$")) {
                showToast("CAN Interface should be named \"^(can|vcan|slcan)[0-9]$\"");
                return;
            }
            if (interface_type.isEmpty()) {
                showToast("Please, set interface type!");
                return;
            }

            try {
                // ----------- vcan -----------
                if ("vcan".equals(interface_type)) {
                    String addVcanIface = exe.RunAsChrootOutput(
                            "sudo ip link add " + selected_caniface + " type vcan && echo Success || echo Failed"
                    );
                    if (addVcanIface.contains("FATAL:") || addVcanIface.contains("Failed")) {
                        showToast("Failed to add " + selected_caniface + "! Interface may already exist.");
                        return;
                    }

                    // Set MTU
                    if (!selected_mtu.isEmpty()) {
                        int mtuValue = Integer.parseInt(selected_mtu);
                        exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " mtu " + mtuValue + " && echo Success || echo Failed");
                    }

                    // Set TX queue length if requested
                    if (!selected_txqueuelen.isEmpty()) {
                        int txqValue = Integer.parseInt(selected_txqueuelen);
                        exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " txqueuelen " + txqValue + " && echo Success || echo Failed");
                    }

                    // Bring up interface
                    exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " up && echo Success || echo Failed");

                    showToast("Interface " + selected_caniface + " (vcan) started!");
                    return;
                }

                // ----------- can / slcan -----------
                if ("can".equals(interface_type) || "slcan".equals(interface_type)) {
                    String usbDevice = exe.RunAsChrootOutput("ls /dev | grep -E '^(ttyUSB|rfcomm|ttyACM|ttyS)[0-9]+$'");
                    if (usbDevice.isEmpty()) {
                        showToast("No CAN hardware detected, please connect adapter and try again.");
                        return;
                    }

                    // Set MTU if requested
                    if (!selected_mtu.isEmpty()) {
                        int mtuValue = Integer.parseInt(selected_mtu);
                        exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " mtu " + mtuValue + " && echo Success || echo Failed");
                    }

                    // Set TX queue length if requested
                    if (!selected_txqueuelen.isEmpty()) {
                        int txqValue = Integer.parseInt(selected_txqueuelen);
                        exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " txqueuelen " + txqValue + " && echo Success || echo Failed");
                    }

                    // Bring up interface
                    String startCanIface = exe.RunAsChrootOutput("sudo ip link set " + selected_caniface + " up && echo Success || echo Failed");
                    if (startCanIface.contains("FATAL:") || startCanIface.contains("Failed")) {
                        showToast("Failed to start " + selected_caniface + " interface!");
                    } else {
                        showToast("Interface " + selected_caniface + " (" + interface_type + ") started!");
                    }
                }

            } catch (NumberFormatException e) {
                showToast("Invalid numeric value for MTU or TX queue length.");
            } catch (Exception e) {
                showToast("Error starting interface: " + e.getMessage());
            }
        });

        // Button Reset Interface
        Button ResetIfaceButton = rootView.findViewById(R.id.reset_iface);

        ResetIfaceButton.setOnClickListener(v -> {
            exe.RunAsChrootOutput("/opt/car_hacking/can_reset.sh");
            showToast("Interface reset!");
        });

        // VIN Info
        final EditText term = rootView.findViewById(R.id.TerminalOutputVINInfo);
        // Show
        Button VINShowButton = rootView.findViewById(R.id.vin_show);

        VINShowButton.setOnClickListener(v -> {
            String vinNumber = selected_vin.getText().toString();
            if (vinNumber.length() != 17) {
                Toast.makeText(context, "VIN must be exactly 17 characters long.", Toast.LENGTH_SHORT).show();
                return;
            }

            String cmd_show = "sudo mkdir -p /sdcard/nh_files/carsenal;/opt/car_hacking/car_venv/bin/vininfo show " + vinNumber + " | tr -s [:space:] > /sdcard/nh_files" + "/carsenal/output.txt";
            new BootKali(cmd_show).run_bg();
            try {
                Thread.sleep(SHORT_DELAY);
                String output = exe.RunAsRootOutput("cat " + NhPaths.APP_SD_FILES_PATH + "/carsenal/output.txt");
                term.setText(output);
            } catch (Exception e) {
                Log.e("VINShowError", "Exception while reading VIN info", e);
                term.setText(String.format("Error: %s - %s", e.getClass().getSimpleName(), e.getMessage()));
            }
        });

        // Check
        Button VINCheckButton = rootView.findViewById(R.id.vin_check);

        VINCheckButton.setOnClickListener(v -> {
            String vinNumber = selected_vin.getText().toString();
            if (vinNumber.length() != 17) {
                Toast.makeText(context, "VIN must be exactly 17 characters long.", Toast.LENGTH_SHORT).show();
                return;
            }

            String cmd_check = "sudo mkdir -p /sdcard/nh_files/carsenal;/opt/car_hacking/car_venv/bin/vininfo check " + vinNumber + " | tr -s [:space:] > /sdcard/nh_files/carsenal/output.txt";
            new BootKali(cmd_check).run_bg();
            try {
                Thread.sleep(SHORT_DELAY);
                String output = exe.RunAsRootOutput("cat " + NhPaths.APP_SD_FILES_PATH + "/carsenal/output.txt");
                term.setText(output);
            } catch (Exception e) {
                Log.e("VINCheckError", "Exception while reading VIN info", e);
                term.setText(String.format("Error: %s - %s", e.getClass().getSimpleName(), e.getMessage()));
            }
        });
        return rootView;
    }

    // Type spinner
    @NonNull
    private ArrayAdapter<String> getStringArrayAdapter() {
        final String[] interfaceTypeOptions = {"Type", "can", "vcan", "slcan"};

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item, interfaceTypeOptions) {
            @Override
            public boolean isEnabled(int position) {
                // Disable "Type" item
                return position != 0;
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                TextView tv = (TextView) view;
                if (position == 0) {
                    tv.setTextColor(Color.GRAY);  // Hint text color
                } else {
                    tv.setTextColor(Color.WHITE); // Normal text
                }
                return view;
            }
        };

        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    public void showMainConfig() {
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        View dialogView = inflater.inflate(R.layout.carsenal_main_dialog, null);

        TextInputEditText mtuEditText = dialogView.findViewById(R.id.mtu_value);
        TextInputEditText txqEditText = dialogView.findViewById(R.id.txq_value);

        // Load saved values
        SharedPreferences prefs = requireContext().getSharedPreferences("carsenal_prefs", Context.MODE_PRIVATE);
        mtuEditText.setText(prefs.getString("mtu_value", ""));
        txqEditText.setText(prefs.getString("txq_value", ""));

        // Build dialog
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle("Interface Settings")
                .setView(dialogView)
                .setPositiveButton("Apply", (dialog, which) -> {
                    // Save values
                    prefs.edit()
                            .putString("mtu_value", String.valueOf(mtuEditText.getText()))
                            .putString("txq_value", String.valueOf(txqEditText.getText()))
                            .apply();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
