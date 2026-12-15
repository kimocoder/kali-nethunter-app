package com.offsec.nethunter;

import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;

import com.offsec.nethunter.databinding.WifiSessionOptionsBinding;
import com.offsec.nethunter.wifi.WifiCommands;
import com.offsec.nethunter.wifi.WifiNetwork;
import com.offsec.nethunter.wifi.WifiSessionRequest;
import com.offsec.nethunter.wifi.WifiViewModel;

import java.util.ArrayList;
import java.util.List;

/** Target details and session options, kept together with a persistent action footer. */
public class WifiTargetDialog extends DialogFragment {
    public static final String TAG = "wifi_target";
    private WifiNetwork network;
    private String iface, selectedClient = "";
    private WifiSessionRequest.Mode actionMode = WifiSessionRequest.Mode.CAPTURE;
    private WifiSessionOptionsBinding binding;
    private WifiViewModel model;

    public static WifiTargetDialog newInstance(WifiNetwork network, String iface) {
        Bundle args = new Bundle();
        args.putString("iface", iface);
        args.putString("bssid", network.bssid);
        args.putString("ssid", network.ssid);
        args.putString("security", network.security);
        args.putInt("channel", network.channel);
        args.putInt("signal", network.signal);
        args.putLong("beacons", network.beacons);
        args.putStringArrayList("clients", new ArrayList<>(network.clients));
        WifiTargetDialog dialog = new WifiTargetDialog();
        dialog.setArguments(args);
        return dialog;
    }

    @NonNull @Override public Dialog onCreateDialog(@Nullable Bundle state) {
        Bundle args = requireArguments();
        iface = args.getString("iface");
        network = new WifiNetwork(args.getString("bssid"), args.getString("ssid"), args.getInt("channel"),
                args.getInt("signal"), args.getString("security"), args.getLong("beacons"), args.getStringArrayList("clients"));
        model = new ViewModelProvider(requireParentFragment()).get(WifiViewModel.class);
        if (state != null) {
            actionMode = state.getBoolean("capture", true) ? WifiSessionRequest.Mode.CAPTURE : WifiSessionRequest.Mode.DEAUTH;
            String savedMode = state.getString("action_mode", actionMode.name());
            if (savedMode.equals(WifiSessionRequest.Mode.PMKID_CAPTURE.name())) actionMode = WifiSessionRequest.Mode.PMKID_CAPTURE;
            else if (savedMode.equals(WifiSessionRequest.Mode.DEAUTH.name())) actionMode = WifiSessionRequest.Mode.DEAUTH;
        }
        selectedClient = state == null ? "" : state.getString("client", "");
        AppCompatDialog dialog = new AppCompatDialog(requireContext());
        dialog.supportRequestWindowFeature(Window.FEATURE_NO_TITLE);
        binding = WifiSessionOptionsBinding.inflate(LayoutInflater.from(requireContext()));
        dialog.setContentView(binding.getRoot());
        dialog.setTitle(network.ssid.isEmpty() ? getString(R.string.wifi_hidden_network) : network.ssid);

        String ssid = network.ssid.isEmpty() ? getString(R.string.wifi_hidden_network) : network.ssid;
        binding.wifiTargetSsid.setText(ssid);
        binding.wifiTargetBssid.setText(network.bssid);
        binding.wifiTargetSecurity.setText(network.security);
        binding.wifiTargetChannelMetric.setText(getString(R.string.wifi_target_channel_value, network.channel));
        binding.wifiTargetSignalMetric.setText(getString(R.string.wifi_target_signal_value, network.signal));
        binding.wifiTargetClientsMetric.setText(getResources().getQuantityString(R.plurals.wifi_client_count, network.clients.size(), network.clients.size()));
        binding.wifiTargetAdapter.setText(getString(R.string.wifi_target_adapter, iface));
        binding.wifiTargetFooterNetwork.setText(ssid);
        binding.wifiTargetClientHelp.setText(network.clients.isEmpty() ? getString(R.string.wifi_target_client_empty)
                : getResources().getQuantityString(R.plurals.wifi_target_client_help, network.clients.size(), network.clients.size()));

        binding.wifiTargetChannel.setText(state == null ? String.valueOf(network.channel) : state.getString("channel"));
        binding.wifiTargetDuration.setText(state == null ? "120" : state.getString("duration"));
        binding.wifiTargetAssist.setChecked(state != null && state.getBoolean("assist"));

        List<String> choices = new ArrayList<>();
        choices.add(getString(R.string.wifi_all_clients_short));
        choices.addAll(network.clients);
        binding.wifiTargetClient.setSimpleItems(choices.toArray(new String[0]));
        selectClient(network.clients.indexOf(selectedClient) + 1);
        binding.wifiTargetClient.setOnItemClickListener((parent, view, position, id) -> selectClient(position));
        binding.wifiTargetCaptureMode.setEnabled(network.supportsWpaCapture());
        binding.wifiTargetCaptureMode.setAlpha(network.supportsWpaCapture() ? 1f : 0.5f);
        binding.wifiTargetCaptureMode.setOnClickListener(v -> selectMode(WifiSessionRequest.Mode.CAPTURE));
        binding.wifiTargetDeauthMode.setOnClickListener(v -> selectMode(WifiSessionRequest.Mode.DEAUTH));
        binding.wifiTargetPmkidMode.setEnabled(network.supportsPmkidCapture());
        binding.wifiTargetPmkidMode.setAlpha(network.supportsPmkidCapture() ? 1f : 0.5f);
        binding.wifiTargetPmkidMode.setOnClickListener(v -> selectMode(WifiSessionRequest.Mode.PMKID_CAPTURE));
        binding.wifiTargetCancel.setOnClickListener(v -> dismiss());
        binding.wifiTargetScanClients.setText(getString(R.string.wifi_discover_clients, WifiSessionRequest.DEFAULT_SCAN_SECONDS));
        binding.wifiTargetScanClients.setOnClickListener(v -> discoverClients());
        updateMode();
        binding.wifiTargetStart.setOnClickListener(v -> startSession());
        return dialog;
    }

    private void selectClient(int position) {
        selectedClient = position > 0 && position <= network.clients.size() ? network.clients.get(position - 1) : "";
        binding.wifiTargetClient.setText(selectedClient.isEmpty() ? getString(R.string.wifi_all_clients_short) : selectedClient, false);
        binding.wifiTargetFooterClient.setText(actionMode == WifiSessionRequest.Mode.PMKID_CAPTURE ? getString(R.string.wifi_clientless)
                : selectedClient.isEmpty() ? getString(R.string.wifi_all_clients)
                : getString(R.string.wifi_target_client_selected, selectedClient));
    }

    private void selectMode(WifiSessionRequest.Mode mode) {
        if (actionMode == mode) return;
        String previousDefault = actionMode == WifiSessionRequest.Mode.DEAUTH ? "30" : "120";
        actionMode = mode;
        if (binding.wifiTargetDuration.getText().toString().equals(previousDefault)) {
            binding.wifiTargetDuration.setText(mode == WifiSessionRequest.Mode.DEAUTH ? "30" : "120");
        }
        updateMode();
    }

    private void updateMode() {
        int accent = ContextCompat.getColor(requireContext(), R.color.system_accent);
        int outline = ContextCompat.getColor(requireContext(), R.color.md_theme_dark_outlineVariant);
        boolean capture = actionMode == WifiSessionRequest.Mode.CAPTURE;
        boolean deauth = actionMode == WifiSessionRequest.Mode.DEAUTH;
        boolean pmkid = actionMode == WifiSessionRequest.Mode.PMKID_CAPTURE;
        binding.wifiTargetCaptureMode.setChecked(capture);
        binding.wifiTargetDeauthMode.setChecked(deauth);
        binding.wifiTargetPmkidMode.setChecked(pmkid);
        binding.wifiTargetCaptureMode.setStrokeColor(capture ? accent : outline);
        binding.wifiTargetDeauthMode.setStrokeColor(deauth ? accent : outline);
        binding.wifiTargetPmkidMode.setStrokeColor(pmkid ? accent : outline);
        binding.wifiTargetModeHelp.setText(pmkid ? (network.supportsPmkidCapture() ? R.string.wifi_pmkid_mode_help : R.string.wifi_unsupported_pmkid)
                : capture ? (network.supportsWpaCapture() ? R.string.wifi_capture_mode_help : R.string.wifi_unsupported_capture)
                : R.string.wifi_deauth_mode_help);
        binding.wifiTargetAssist.setVisibility(capture ? View.VISIBLE : View.GONE);
        binding.wifiTargetClientField.setVisibility(pmkid ? View.GONE : View.VISIBLE);
        binding.wifiTargetClientHelp.setVisibility(pmkid ? View.GONE : View.VISIBLE);
        binding.wifiTargetScanClients.setVisibility(pmkid ? View.GONE : View.VISIBLE);
        binding.wifiTargetFooterClient.setText(pmkid ? getString(R.string.wifi_clientless) : selectedClient.isEmpty()
                ? getString(R.string.wifi_all_clients) : getString(R.string.wifi_target_client_selected, selectedClient));
        binding.wifiTargetStart.setText(pmkid ? R.string.wifi_start_pmkid : capture ? R.string.wifi_start_capture : R.string.wifi_start_deauth);
        binding.wifiTargetStart.setEnabled(deauth || (pmkid ? network.supportsPmkidCapture() : network.supportsWpaCapture()));
    }

    private void startSession() {
        int ch, seconds;
        try { ch = WifiCommands.channel(Integer.parseInt(binding.wifiTargetChannel.getText().toString())); }
        catch (IllegalArgumentException e) { binding.wifiTargetChannel.setError(getString(R.string.wifi_invalid_channel)); binding.wifiTargetChannel.requestFocus(); return; }
        try { seconds = WifiCommands.duration(Integer.parseInt(binding.wifiTargetDuration.getText().toString())); }
        catch (IllegalArgumentException e) { binding.wifiTargetDuration.setError(getString(R.string.wifi_invalid_duration)); binding.wifiTargetDuration.requestFocus(); return; }
        WifiSessionRequest request;
        try {
            request = new WifiSessionRequest(actionMode, iface, network.bssid,
                    actionMode == WifiSessionRequest.Mode.PMKID_CAPTURE ? "" : selectedClient, network.ssid, ch, seconds,
                    actionMode == WifiSessionRequest.Mode.CAPTURE && binding.wifiTargetAssist.isChecked());
        } catch (IllegalArgumentException e) {
            // Scan data is untrusted (crafted frames); refuse the row instead of crashing.
            com.offsec.nethunter.utils.TechToast.show(requireContext(), String.valueOf(e.getMessage()));
            return;
        }
        if (model.start(request)) {
            startActivity(WifiSessionActivity.intent(requireContext()));
            dismiss();
        }
    }

    private void discoverClients() {
        int ch;
        try { ch = WifiCommands.channel(Integer.parseInt(binding.wifiTargetChannel.getText().toString())); }
        catch (IllegalArgumentException e) { binding.wifiTargetChannel.setError(getString(R.string.wifi_invalid_channel)); binding.wifiTargetChannel.requestFocus(); return; }
        if (model.start(new WifiSessionRequest(WifiSessionRequest.Mode.CLIENT_SCAN,
                iface, network.bssid, "", network.ssid, ch, WifiSessionRequest.DEFAULT_SCAN_SECONDS, false))) {
            dismiss();
        }
    }

    @Override public void onStart() {
        super.onStart();
        resizeWindow();
    }

    @Override public void onConfigurationChanged(@NonNull Configuration configuration) {
        super.onConfigurationChanged(configuration);
        // AppNavHomeActivity handles orientation itself, so its dialogs also resize here.
        resizeWindow();
    }

    // SOFT_INPUT_ADJUST_RESIZE is deprecated (API 30) in favour of an edge-to-edge
    // WindowInsets rework; that would change the dialog layout on every API level,
    // so the resize behaviour is deliberately kept as-is.
    @SuppressWarnings("deprecation")
    private void resizeWindow() {
        Window window = getDialog() == null ? null : getDialog().getWindow();
        if (window == null) return;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        int width = Math.min(metrics.widthPixels - dp(32), dp(560));
        int height = Math.min(metrics.heightPixels - dp(64), dp(760));
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(width, height);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }

    @Override public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("capture", actionMode != WifiSessionRequest.Mode.DEAUTH);
        state.putString("action_mode", actionMode.name());
        state.putString("client", selectedClient);
        if (binding != null) {
            state.putString("channel", binding.wifiTargetChannel.getText().toString());
            state.putString("duration", binding.wifiTargetDuration.getText().toString());
            state.putBoolean("assist", binding.wifiTargetAssist.isChecked());
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
