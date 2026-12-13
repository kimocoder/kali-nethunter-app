package com.offsec.nethunter;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.offsec.nethunter.databinding.WifiLogsBinding;
import com.offsec.nethunter.wifi.WifiSessionState;

/** Shared live log tab for the module and the dedicated session screen. */
public class WifiLogFragment extends Fragment {
    @Nullable
    private WifiLogsBinding binding;

    public static WifiLogFragment forSession(long generation) {
        WifiLogFragment fragment = new WifiLogFragment();
        Bundle args = new Bundle();
        args.putLong("generation", generation);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
        binding = WifiLogsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        WifiLogsBinding b = binding;
        b.wifiLogFollow.setChecked(state == null || state.getBoolean("follow", true));
        b.wifiLogFollow.setOnCheckedChangeListener((button, checked) -> { if (checked) b.wifiLogScroll.post(() -> b.wifiLogScroll.fullScroll(View.FOCUS_DOWN)); });
        b.wifiLogScroll.setOnScrollChangeListener((NestedScrollView.OnScrollChangeListener) (v, x, y, oldX, oldY) -> {
            if (y < oldY) b.wifiLogFollow.setChecked(false);
        });
        WifiSessionState.live().observe(getViewLifecycleOwner(), session -> {
            long generation = getArguments() == null ? -1 : requireArguments().getLong("generation", -1);
            boolean available = generation < 0 || generation == session.generation;
            b.wifiLogStatus.setText(!available ? getString(R.string.wifi_session_unavailable)
                    : session.status.isEmpty() ? getString(R.string.wifi_idle) : session.status);
            String log = !available || session.log.isEmpty() ? getString(R.string.wifi_log_empty) : session.log;
            if (!log.contentEquals(b.wifiLogOutput.getText())) {
                b.wifiLogOutput.setText(log);
                if (b.wifiLogFollow.isChecked()) b.wifiLogScroll.post(() -> b.wifiLogScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    @Override public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        if (binding != null) state.putBoolean("follow", binding.wifiLogFollow.isChecked());
    }
}
