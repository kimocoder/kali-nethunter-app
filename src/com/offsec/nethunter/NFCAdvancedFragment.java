package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.offsec.nethunter.bridge.Bridge;

/* ========================================================= */
/* Advanced Attacks Fragment                                 */
/* ========================================================= */
public class NFCAdvancedFragment extends Fragment {

    @Override
    public View onCreateView(LayoutInflater i, ViewGroup c, Bundle b) {
        View v = i.inflate(R.layout.nfc_advanced, c, false);

        configureAdvanced(v);

        v.findViewById(R.id.advRefreshHardware).setOnClickListener(x -> {
            NfcCapabilityEngine.invalidate();
            configureAdvanced(v);
        });
        v.findViewById(R.id.readerDiagnostics).setOnClickListener(x -> runDiagnostics());
        v.findViewById(R.id.hfSearch).setOnClickListener(x -> runHfSearch());
        v.findViewById(R.id.mfClassicDump).setOnClickListener(x -> runClassicDump());
        v.findViewById(R.id.mfKeyRecovery).setOnClickListener(x -> runKeyRecovery());
        v.findViewById(R.id.uidSpoof).setOnClickListener(x -> runUidSpoof());
        v.findViewById(R.id.replayAttack).setOnClickListener(x -> runReplay());
        v.findViewById(R.id.relayAttack).setOnClickListener(x ->
                showRelayWarning(NfcCapabilityEngine.get(requireContext(), true)));

        return v;
    }

    private void configureAdvanced(View v) {
        TextView status = v.findViewById(R.id.hwStatus);
        TextView matrix = v.findViewById(R.id.advCapabilityMatrix);
        Button diagnostics = v.findViewById(R.id.readerDiagnostics);
        Button search = v.findViewById(R.id.hfSearch);
        Button dump = v.findViewById(R.id.mfClassicDump);
        Button recovery = v.findViewById(R.id.mfKeyRecovery);
        Button uid = v.findViewById(R.id.uidSpoof);
        Button replay = v.findViewById(R.id.replayAttack);
        Button relay = v.findViewById(R.id.relayAttack);

        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);

        boolean proxmarkReady = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                && cap.proxmarkInstalled;
        boolean libnfcReady = cap.externalAvailable && cap.libnfcInstalled;
        boolean mfocReady = cap.externalAvailable && cap.mfocInstalled;
        boolean canSearch = proxmarkReady || libnfcReady;
        boolean canDump = proxmarkReady || mfocReady;

        diagnostics.setEnabled(canSearch);
        search.setEnabled(canSearch);
        dump.setEnabled(canDump);
        recovery.setEnabled(canDump);
        uid.setEnabled(cap.canSpoofUID());
        replay.setEnabled(cap.canReplayRF());
        relay.setEnabled(cap.canRelay());

        if (!cap.externalAvailable) {
            status.setText(
                    "External NFC adapter required\n\n" +
                            "Onboard Android NFC supports tag reads/writes, but advanced workflows require USB hardware."
            );
        } else {
            status.setText("External adapter detected\n\n" + cap.describeExternal());
        }

        matrix.setText(
                "Diagnostics : " + yesNo(canSearch) + "\n" +
                        "HF search   : " + yesNo(canSearch) + "\n" +
                        "MIFARE dump : " + yesNo(canDump) + "\n" +
                        "Key recovery: " + yesNo(canDump) + "\n" +
                        "UID spoof   : " + yesNo(cap.canSpoofUID()) + "\n" +
                        "RF replay   : " + yesNo(cap.canReplayRF()) + "\n" +
                        "Relay plan  : " + yesNo(cap.canRelay())
        );
    }

    private void runDiagnostics() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hw status'");
        } else if (cap.libnfcInstalled) {
            run("nfc-list -v");
        } else {
            toast("Install NFC tools first");
        }
    }

    private void runHfSearch() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hf search'");
        } else if (cap.libnfcInstalled) {
            run("nfc-list");
        } else {
            toast("No external scan tool available");
        }
    }

    private void runClassicDump() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run("mkdir -p /sdcard/nh_files/NFC; proxmark3" +
                    cap.proxmarkDeviceArg() +
                    " -c 'hf mf autopwn; hf mf dump'");
        } else if (cap.mfocInstalled) {
            run("mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_$(date +%Y%m%d_%H%M%S).mfd");
        } else {
            toast("No MIFARE dump tool available");
        }
    }

    private void runKeyRecovery() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3 && cap.proxmarkInstalled) {
            run("mkdir -p /sdcard/nh_files/NFC; proxmark3" +
                    cap.proxmarkDeviceArg() +
                    " -c 'hf mf autopwn'");
        } else if (cap.mfocInstalled) {
            run("mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_keys_$(date +%Y%m%d_%H%M%S).mfd");
        } else {
            toast("No key recovery tool available");
        }
    }

    private void runUidSpoof() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (!cap.canSpoofUID()) {
            toast("UID spoofing requires Proxmark3");
            return;
        }
        run("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hf 14a sim'");
    }

    private void runReplay() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);
        if (!cap.canReplayRF()) {
            toast("RF replay requires Proxmark3");
            return;
        }
        run("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hf 14a replay'");
    }

    private void run(String cmd) {
        startActivity(Bridge.createExecuteIntent(
                "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                cmd
        ));
    }

    private void showRelayWarning(NfcCapabilityEngine.Capability cap) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Relay Attack")
                .setMessage(
                        "Relay attacks require:\n\n" +
                                "• Two NFC readers\n" +
                                "• One near the victim card\n" +
                                "• One near the reader terminal\n\n" +
                                "Detected adapter: " + cap.adapterLabel() + "\n\n" +
                                "Android internal NFC cannot perform this by itself."
                )
                .setPositiveButton("OK", null)
                .show();
    }

    private String yesNo(boolean value) {
        return value ? "available" : "unavailable";
    }

    private void toast(String message) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
    }
}
