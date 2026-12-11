package com.offsec.nethunter;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

// Spoof tab of the Bluetooth arsenal: spooftooph address/class/name spoofing.
public class BTSpoofFragment extends BTShared {
    private Context context;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.bt_spoof, container, false);

        // Selected iface
        final EditText spoof_interface = rootView.findViewById(R.id.spoof_interface);

        // Target address
        final EditText targetAddress = rootView.findViewById(R.id.targetAddress);

        // Target Class
        final EditText targetClass = rootView.findViewById(R.id.targetClass);

        // Target Name
        final EditText targetName = rootView.findViewById(R.id.targetName);

        // Set target
        Button SetTarget = rootView.findViewById(R.id.set_target);

        SetTarget.setOnClickListener(v -> {
            String selected_address = PreferencesData.getString(context, "selected_address", "");
            String selected_class = PreferencesData.getString(context, "selected_class", "");
            String selected_name = PreferencesData.getString(context, "selected_name", "");
            targetAddress.setText(selected_address);
            targetClass.setText(selected_class);
            targetName.setText(selected_name);
        });

        // Refresh
        Button RefreshStatus = rootView.findViewById(R.id.refreshSpoof);
        RefreshStatus.setOnClickListener(v -> refreshSpoof(rootView));

        // Apply
        Button ApplySpoof = rootView.findViewById(R.id.apply_spoof);

        ApplySpoof.setOnClickListener(v -> {
            String target_interface = spoof_interface.getText().toString();
            String target_address = " -a " + targetAddress.getText().toString();
            String target_class = " -c " + targetClass.getText().toString();
            String target_name = " -n \"" + targetName.getText().toString() + "\"";
            if (target_class.equals(" -c ")) target_class = "";
            if (target_name.equals(" -n \"\"")) target_name = "";
            if (target_address.equals(" -a ") && target_name.isEmpty() && target_class.isEmpty()) {
                Toast.makeText(requireActivity().getApplicationContext(), "Please enter at least one parameter!", Toast.LENGTH_SHORT).show();
            } else {
                final String target_classname = target_class + target_name;
                if (!target_address.equals(" -a ")) {
                    run_cmd("echo -ne \"\\033]0;Spoofing Bluetooth\\007\" && clear;echo 'Spooftooph started..';spooftooph -i " + target_interface + target_address +
                            "; sleep 2 && hciconfig " + target_interface + " up && spooftooph -i " + target_interface + target_classname + " && echo '\nBringing interface up with hciconfig..\n\nClass/Name changed.");
                } else {
                    run_cmd("echo -ne \"\\033]0;Spoofing Bluetooth\\007\" && clear;echo 'Spooftooph started..';spooftooph -i " + target_interface + target_classname + " && echo '\nClass/Name changed.");
                }
            }
        });
        return rootView;
    }

    private void refreshSpoof(View BTFragment) {
        ShellExecuter exe = new ShellExecuter();
        final EditText spoof_interface = BTFragment.findViewById(R.id.spoof_interface);
        final TextView currentAddress = BTFragment.findViewById(R.id.currentAddress);
        final TextView currentClass = BTFragment.findViewById(R.id.currentClass);
        final TextView currentClassType = BTFragment.findViewById(R.id.currentClassType);
        final TextView currentName = BTFragment.findViewById(R.id.currentName);

        String selectedIface = spoof_interface.getText().toString().trim();
        if (selectedIface.isEmpty()) {
            Toast.makeText(requireActivity().getApplicationContext(), "No interface set!", Toast.LENGTH_SHORT).show();
            return;
        }
        EXEC.execute(() -> {
            // Ensure iface exists
            String present = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig | grep '^" + selectedIface + ":'");
            if (present.isEmpty()) {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Selected interface not present", Toast.LENGTH_SHORT).show());
                return;
            }
            String currentAddress_CMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selectedIface + " | awk '/Address/ { print $3 }'");
            if (!currentAddress_CMD.isEmpty()) {
                String currentClassCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selectedIface + " -a | awk '/Class:/ { print $2 }' | sed '/^Class:/d'");
                String currentClassTypeCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selectedIface + " -a | awk '/Device Class:/ { print $3, $4, $5 }'");
                String currentNameCMD = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd hciconfig " + selectedIface + " -a | grep Name | cut -d\\' -f2");
                if (isAdded()) requireActivity().runOnUiThread(() -> {
                    currentAddress.setText(currentAddress_CMD);
                    currentClass.setText(currentClassCMD);
                    currentClassType.setText(currentClassTypeCMD);
                    currentName.setText(currentNameCMD);
                });
            } else {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "Interface is down!", Toast.LENGTH_SHORT).show());
            }
        });
    }
}
