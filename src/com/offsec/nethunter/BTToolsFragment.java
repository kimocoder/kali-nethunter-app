package com.offsec.nethunter;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.concurrent.Executors;

// Tools tab of the Bluetooth arsenal: l2ping, rfcomm_scan, redfang, blueranger
// and sdptool.
public class BTToolsFragment extends BTShared {
    private Context context;
    final ShellExecuter exe = new ShellExecuter();
    private String reverse = "";
    private String flood = "";

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
        getActivity();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.bt_tools, container, false);
        final EditText hci_interface = rootView.findViewById(R.id.hci_interface);
        CheckBox floodCheckBox = rootView.findViewById(R.id.l2ping_flood);
        CheckBox reverseCheckBox = rootView.findViewById(R.id.l2ping_reverse);

        // Target address
        final EditText sdp_address = rootView.findViewById(R.id.sdp_address);

        // Set target
        Button SetTarget = rootView.findViewById(R.id.set_target);

        SetTarget.setOnClickListener( v -> {
            String selected_addr = PreferencesData.getString(context, "selected_address", "");
            sdp_address.setText(selected_addr);
        });

        // L2ping
        Button StartL2ping = rootView.findViewById(R.id.start_l2ping);
        final EditText l2ping_Size = rootView.findViewById(R.id.l2ping_size);
        final EditText l2ping_Count = rootView.findViewById(R.id.l2ping_count);
        final EditText redfang_Range = rootView.findViewById(R.id.redfang_range);
        final EditText redfang_Log = rootView.findViewById(R.id.redfang_log);

        // Checkbox for flood and reverse ping
        floodCheckBox.setOnClickListener( v -> {
            if (floodCheckBox.isChecked())
                flood = " -f ";
            else
                flood = "";
        });
        reverseCheckBox.setOnClickListener( v -> {
            if (reverseCheckBox.isChecked())
                reverse = " -r ";
            else
                reverse = "";
        });

        StartL2ping.setOnClickListener( v -> {
            String l2ping_target = sdp_address.getText().toString();
            if (!l2ping_target.isEmpty()) {
                String l2ping_size = l2ping_Size.getText().toString();
                String l2ping_count = l2ping_Count.getText().toString();
                String l2ping_interface = hci_interface.getText().toString();
                run_cmd("echo -ne \"\\033]0;Pinging BT device\\007\" && clear;l2ping -i " + l2ping_interface + " -s " + l2ping_size + " -c " + l2ping_count + flood + reverse + " " + l2ping_target + " && echo \"\nPinging done.\"");
            } else {
                Toast.makeText(requireActivity().getApplicationContext(), "No target address!", Toast.LENGTH_SHORT).show();
            }
        });

        // RFComm_scan
        Button StartRFCommscan = rootView.findViewById(R.id.start_rfcommscan);

        StartRFCommscan.setOnClickListener( v -> {
            String sdp_target = sdp_address.getText().toString();
            if (!sdp_target.isEmpty())
                run_cmd("echo -ne \"\\033]0;RFComm Scan\\007\" && clear;rfcomm_scan " + sdp_target);
            else
                Toast.makeText(requireActivity().getApplicationContext(), "No target address!", Toast.LENGTH_SHORT).show();
        });

        // Redfang
        Button StartRedfang = rootView.findViewById(R.id.start_redfang);

        StartRedfang.setOnClickListener( v -> {
            String redfang_range = redfang_Range.getText().toString();
            String redfang_logfile = redfang_Log.getText().toString();
            if (!redfang_range.isEmpty())
                run_cmd("echo -ne \"\\033]0;Redfang\\007\" && clear;fang -r " + redfang_range + " -o " + redfang_logfile);
            else
                Toast.makeText(requireActivity().getApplicationContext(), "No target range!", Toast.LENGTH_SHORT).show();
        });

        // Blueranger
        Button StartBlueranger = rootView.findViewById(R.id.start_blueranger);
        StartBlueranger.setOnClickListener( v -> {
            String blueranger_target = sdp_address.getText().toString();
            String blueranger_interface = hci_interface.getText().toString();
            if (!blueranger_target.isEmpty())
                run_cmd("echo -ne \"\\033]0;Blueranger\\007\" && clear;blueranger " + blueranger_interface + " " + blueranger_target);
            else
                Toast.makeText(requireActivity().getApplicationContext(), "No target address!", Toast.LENGTH_SHORT).show();
        });

        // Start SDP Tool
        Button StartSDPButton = rootView.findViewById(R.id.start_sdp);
        StartSDPButton.setOnClickListener( v -> {
            Toast.makeText(getContext(), "Discovery started..\nCheck the output below", Toast.LENGTH_SHORT).show();
            Executors.newSingleThreadExecutor().execute(() -> startSDPtool(rootView));
        });
        return rootView;
    }

    private void startSDPtool(View BTFragment) {
        final EditText sdp_address = BTFragment.findViewById(R.id.sdp_address);
        final EditText hci_interface = BTFragment.findViewById(R.id.hci_interface);
        final TextView output = BTFragment.findViewById(R.id.SDPoutput);
        ShellExecuter exe = new ShellExecuter();
        String sdp_target = sdp_address.getText().toString();
        String sdp_interface = hci_interface.getText().toString();

        EXEC.execute(() -> {
            if (!sdp_target.isEmpty()) {
                String CMDout = exe.RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd sdptool -i " + sdp_interface + " browse " + sdp_target + " | sed '/^\\[/d' | sed '/^Linux/d'");
                if (isAdded()) requireActivity().runOnUiThread(() -> output.setText(CMDout));
            } else {
                if (isAdded()) requireActivity().runOnUiThread(() -> Toast.makeText(requireActivity().getApplicationContext(), "No target address!", Toast.LENGTH_SHORT).show());
            }
        });
    }
}
