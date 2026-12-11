package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.concurrent.Executors;

// Bad Bluetooth tab: BadBT keyboard server, presets and string injection.
public class BTBadBtFragment extends BTShared {
    private Context context;
    private String selected_badbtmode;
    private String selected_preset;
    private String selected_preset_uac;
    private String selected_prefix;
    private String selected_badbt_class;
    String prefixCMD = "";
    String uacCMD = "";
    final ShellExecuter exe = new ShellExecuter();

    // Register activity result launcher for picking text files
    private final ActivityResultLauncher<Intent> textPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && getView() != null) {
                    Intent data = result.getData();
                    Uri uri = data.getData();
                    if (uri != null) {
                        String filePath = uri.getPath();
                        if (filePath != null) {
                            filePath = filePath.replace("/document/primary:", NhPaths.SD_PATH);
                            // Read file content via existing shell approach
                            String fileContent = exe.RunAsRootOutput("cat " + filePath);
                            EditText badbtstring = getView().findViewById(R.id.editBadBT);
                            if (badbtstring != null) badbtstring.setText(fileContent);
                        }
                    }
                }
            });

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @Override
    public void onResume(){
        super.onResume();
        // Safely capture current view before dispatching to background
        final View root = getView();
        if (root != null) {
            Executors.newSingleThreadExecutor().execute(() -> refresh_badbt(root));
        }
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.bt_badbt, container, false);
        final Button badbtServerButton = rootView.findViewById(R.id.badbtserver_button);
        SharedPreferences sharedpreferences = context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        boolean iswatch = requireContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);

        // Watch optimisation
        final TextView BadBTdesc = rootView.findViewById(R.id.badbt_desc);
        if (iswatch) {
            BadBTdesc.setVisibility(View.GONE);
        }

        // Selected iface, name, bdaddr, class
        final EditText badbt_interface = rootView.findViewById(R.id.badbt_interface);
        final EditText badbt_name = rootView.findViewById(R.id.badbt_name);
        final EditText badbt_bdaddr = rootView.findViewById(R.id.badbt_address);
        final EditText badbt_class = rootView.findViewById(R.id.badbt_class);

        // Class spinner
        Spinner badbtclass = rootView.findViewById(R.id.badbt_class_spinner);
        final ArrayList<String> classes = new ArrayList<>();
        classes.add("Keyboard");
        classes.add("Headset");
        classes.add("Speaker");
        classes.add("Mouse");
        classes.add("Printer");
        classes.add("PC");
        classes.add("Mobile");
        classes.add("Custom");
        badbtclass.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, classes));
        badbtclass.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_prefix = parentView.getItemAtPosition(pos).toString();
                switch (selected_prefix) {
                    case "Keyboard":
                        badbt_class.setText("0x000540");
                        break;
                    case "Headset":
                        badbt_class.setText("0x000408");
                        break;
                    case "Speaker":
                        badbt_class.setText("0x240414");
                        break;
                    case "Mouse":
                        badbt_class.setText("0x002580");
                        break;
                    case "Printer":
                        badbt_class.setText("0x040680");
                        break;
                    case "PC":
                        badbt_class.setText("0x02010c");
                        break;
                    case "Mobile":
                        badbt_class.setText("0x000204");
                        break;
                    case "Custom":
                        badbt_class.setText("");
                        break;
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // Refresh
        refresh_badbt(rootView);
        String prevbadbtname = sharedpreferences.getString("badbt-name", "");
        if (!prevbadbtname.isEmpty()) badbt_name.setText(prevbadbtname);
        String prevbadbtiface = sharedpreferences.getString("badbt-iface", "");
        if (!prevbadbtiface.isEmpty()) badbt_interface.setText(prevbadbtiface);
        String prevbadbtaddr = sharedpreferences.getString("badbt-bdaddr", "");
        if (!prevbadbtaddr.isEmpty()) badbt_bdaddr.setText(prevbadbtaddr);
        String prevbadbtclass = sharedpreferences.getString("badbt-class", "");
        if (!prevbadbtclass.isEmpty()) badbt_class.setText(prevbadbtclass);

        // Refresh Status
        ImageButton RefreshBadBTStatus = rootView.findViewById(R.id.refreshBadBTStatus);
        RefreshBadBTStatus.setOnClickListener(v -> refresh_badbt(rootView));

        // String
        final EditText badbt_string = rootView.findViewById(R.id.editBadBT);

        // Services
        badbtServerButton.setOnClickListener( v -> {
            if (badbtServerButton.getText().equals("Start")) {
                String BadBT_name = badbt_name.getText().toString();
                String BadBT_iface = badbt_interface.getText().toString();
                String BadBT_bdaddr = badbt_bdaddr.getText().toString();
                String BadBT_class = badbt_class.getText().toString();
                String dbus_statusCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service dbus status | grep dbus");
                String bt_statusCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd service bluetooth status | grep bluetooth");
                String bt_ifaceCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep hci");
                sharedpreferences.edit().putString("badbt-name", BadBT_name).apply();
                sharedpreferences.edit().putString("badbt-iface", BadBT_iface).apply();
                sharedpreferences.edit().putString("badbt-bdaddr", BadBT_bdaddr).apply();
                sharedpreferences.edit().putString("badbt-class", BadBT_class).apply();

                if (dbus_statusCMD.equals("dbus is running.") && bt_statusCMD.equals("bluetooth is running.") && !bt_ifaceCMD.isEmpty()) {
                    if (!BadBT_name.isEmpty() && !BadBT_iface.isEmpty() && !BadBT_bdaddr.isEmpty()) {
                        Toast.makeText(requireActivity().getApplicationContext(), "Starting server...", Toast.LENGTH_SHORT).show();
                        run_cmd("echo -ne \"\\033]0;BadBT Server\\007\" && clear;python3 /root/badbt/btk_server.py -n '"
                                + BadBT_name + "' -i " + BadBT_iface + " -c " + BadBT_class + " -a " + BadBT_bdaddr + "&;sleep 1 && echo 'Starting agent...' && sleep 1 && bluetoothctl --agent NoInputNoOutput && exit");
                        refresh_badbt(rootView);
                    } else {
                        Toast.makeText(requireActivity().getApplicationContext(), "Please enter interface, keyboard name, and address!", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    Toast.makeText(requireActivity().getApplicationContext(), "Bluetooth interface or service not running!", Toast.LENGTH_LONG).show();
                }
            } else if (badbtServerButton.getText().equals("Stop")) {
                exe.RunAsRoot(new String[]{"kill `ps -ef | grep '[btk]_server' | awk {'print $2'}`"});
                exe.RunAsRoot(new String[]{"pkill bluetoothctl"});
                refresh_badbt(rootView);
            }
        });

        // Mode
        Spinner badbtmode = rootView.findViewById(R.id.badbtmode);
        View BadBTSettingsView = rootView.findViewById(R.id.badbtsettings_layout);
        final ArrayList<String> modes = new ArrayList<>();
        modes.add("Send strings");
        modes.add("Interactive");
        badbtmode.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, modes));
        badbtmode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_badbtmode = parentView.getItemAtPosition(pos).toString();
                if (selected_badbtmode.equals("Interactive")) {
                    BadBTSettingsView.setVisibility(View.GONE);
                } else if (selected_badbtmode.equals("Send strings")){
                    BadBTSettingsView.setVisibility(View.VISIBLE);
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // Prefix
        CheckBox uacCheckBox = rootView.findViewById(R.id.uac_bypass);
        View BadBTUACView = rootView.findViewById(R.id.badbtuac_layout);
        Spinner badbtprefix = rootView.findViewById(R.id.badbtprefix);
        Spinner badbtpresets_uac = rootView.findViewById(R.id.badbtpresets_uac);
        final ArrayList<String> presets_uac = new ArrayList<>();
        final ArrayList<String> prefixes = new ArrayList<>();
        prefixes.add("Mobile Home");
        prefixes.add("Mobile Browser");
        prefixes.add("Windows CMD");
        prefixes.add("Mac Terminal");
        prefixes.add("Linux Terminal");
        prefixes.add("None");
        badbtprefix.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, prefixes));
        badbtprefix.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_prefix = parentView.getItemAtPosition(pos).toString();
                switch (selected_prefix) {
                    case "Mobile Home":
                        BadBTUACView.setVisibility(View.GONE);
                        prefixCMD = "mobile";
                        uacCheckBox.setChecked(false);
                        presets_uac.clear();
                        presets_uac.add("None");
                        badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                        uacCMD = "-";
                        break;
                    case "Mobile Browser":
                        BadBTUACView.setVisibility(View.GONE);
                        prefixCMD = "mobilewww";
                        uacCheckBox.setChecked(false);
                        presets_uac.clear();
                        presets_uac.add("None");
                        badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                        uacCMD = "-";
                        break;
                    case "Windows CMD":
                        BadBTUACView.setVisibility(View.VISIBLE);
                        prefixCMD = "windows";
                        break;
                    case "Mac Terminal":
                        BadBTUACView.setVisibility(View.GONE);
                        prefixCMD = "mac";
                        uacCheckBox.setChecked(false);
                        presets_uac.clear();
                        presets_uac.add("None");
                        badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                        uacCMD = "-";
                        break;
                    case "Linux Terminal":
                        BadBTUACView.setVisibility(View.GONE);
                        prefixCMD = "linux";
                        uacCheckBox.setChecked(false);
                        presets_uac.clear();
                        presets_uac.add("None");
                        badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                        uacCMD = "-";
                        break;
                    case "None":
                        BadBTUACView.setVisibility(View.GONE);
                        uacCMD = "-";
                        uacCheckBox.setChecked(false);
                        presets_uac.clear();
                        presets_uac.add("None");
                        badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                        uacCMD = "-";
                        break;
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // Presets
        Spinner badbtpresets = rootView.findViewById(R.id.badbtpresets);
        // Removed duplicate lookup: use existing badbt_string instead of re-finding editBadBT
        final ArrayList<String> presets = new ArrayList<>();
        presets.add("Rickroll");
        presets.add("Fake Windows Update");
        presets.add("None");
        badbtpresets.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets));
        badbtpresets.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_preset = parentView.getItemAtPosition(pos).toString();
                switch (selected_preset) {
                    case "Rickroll":
                        badbt_string.setText(R.string.bt_badbt_string_rickroll);
                        break;
                    case "Fake Windows Update":
                        badbt_string.setText(R.string.bt_badbt_string_fakeupdate);
                        break;
                    case "None":
                        badbt_string.setText("");
                        break;
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // UAC
        uacCheckBox.setOnClickListener( v -> {
            if (uacCheckBox.isChecked()) {
                badbtpresets_uac.setVisibility(View.VISIBLE);
                presets_uac.clear();
                presets_uac.add("Windows 7");
                presets_uac.add("Windows 8");
                presets_uac.add("Windows 10");
                presets_uac.add("Windows 11");
                badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
            }
            else {
                presets_uac.clear();
                presets_uac.add("None");
                badbtpresets_uac.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, presets_uac));
                badbtpresets_uac.setVisibility(View.GONE);
                uacCMD = "-";
            }
        });
        badbtpresets_uac.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_preset_uac = parentView.getItemAtPosition(pos).toString();
                switch (selected_preset_uac) {
                    case "Windows 7":
                        uacCMD = "win7";
                        break;
                    case "Windows 8":
                        uacCMD = "win8";
                        break;
                    case "Windows 10":
                        uacCMD = "win10";
                        break;
                    case "Windows 11":
                        uacCMD = "win11";
                        break;
                    case "None":
                        uacCMD = "-";
                        break;
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // Load from file
        final Button injectStringButton = rootView.findViewById(R.id.injectstringbrowse);
        injectStringButton.setOnClickListener( v -> {
            Intent intent2 = new Intent();
            intent2.addCategory(Intent.CATEGORY_OPENABLE);
            intent2.setType("text/*");
            intent2.setAction(Intent.ACTION_GET_CONTENT);
            textPickerLauncher.launch(Intent.createChooser(intent2, "Select text file"));
        });

        // Start
        Button StartBadBtButton = rootView.findViewById(R.id.start_badbt);
        StartBadBtButton.setOnClickListener( v -> {
                if (selected_badbtmode.equals("Send strings")) {
                    String BadBT_string = badbt_string.getText().toString();
                    run_cmd("echo -ne \"\\033]0;BadBT Send Strings\\007\" && clear;python3 /root/badbt/send_string.py '" + BadBT_string + "' " + prefixCMD + " " + uacCMD + ";sleep 2 && echo 'Exiting..' && exit");
                    Toast.makeText(requireActivity().getApplicationContext(), "Sending strings..", Toast.LENGTH_SHORT).show();
                    } else if (selected_badbtmode.equals("Interactive")) {
                    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
                    builder.setTitle("Are you sure?");
                    builder.setMessage("Interactive mode will run in NetHunter terminal, but needs a physical keyboard connected as of now.");
                    builder.setPositiveButton("Ok", (dialog, which) -> {
                        run_cmd("echo -ne \"\\033]0;BadBT Client\\007\" && clear;python3 /root/badbt/kb_client.py");
                        Toast.makeText(requireActivity().getApplicationContext(), "Starting keyboard client..", Toast.LENGTH_SHORT).show();
                    });
                    builder.setNegativeButton("Cancel", (dialog, which) -> {
                    });
                    builder.show();
                }
    });

        return rootView;
    }

    // Refresh badbt
    private void refresh_badbt(View BTFragment) {

        final TextView BadBTServerStatus = BTFragment.findViewById(R.id.BadBTServerStatus);
        final Button badbtserverButton = BTFragment.findViewById(R.id.badbtserver_button);
        context.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        EXEC.execute(() -> {
            String badbtserver_statusCMD = exe.RunAsRootOutput("ps -ef | grep btk_server");
            boolean running = badbtserver_statusCMD.contains("btk_server.py");
            if (isAdded()) requireActivity().runOnUiThread(() -> {
                if (!running) {
                    BadBTServerStatus.setText(R.string.bt_stopped);
                    badbtserverButton.setText(R.string.bt_start);
                } else {
                    BadBTServerStatus.setText(R.string.bt_running);
                    badbtserverButton.setText(R.string.bt_stop);
                }
            });
        });
    }
}
