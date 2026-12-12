package com.offsec.nethunter;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.Manifest;
import android.content.pm.PackageManager;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.audio.AudioPlayState;
import com.offsec.nethunter.audio.AudioPlaybackService;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.AudioBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class AudioFragment extends Fragment {
    public final static String TAG = "AudioFragment";
    public static final int DEFAULT_INDEX_BUFFER_HEADROOM = 4;
    public static final int DEFAULT_INDEX_TARGET_LATENCY = 6;
    private static final List<Long> VALUES_BUFFER_HEADROOM = Arrays.asList(0L, 15625L, 31250L, 62500L, 125000L, 250000L, 500000L, 1000000L, 2000000L);
    private static final List<Long> VALUES_TARGET_LATENCY = Arrays.asList(0L, 15625L, 31250L, 62500L, 125000L, 250000L, 500000L, 1000000L, 2000000L, 5000000L, 10000000L, -1L);

    private ActivityResultLauncher<String> audioPermissionLauncher;
    private ActivityResultLauncher<String> notificationPermissionLauncher;
    @Nullable
    private AudioBinding binding;
    @Nullable
    private AudioPlaybackService boundService;
    private boolean isServiceBound = false;
    private boolean bindRequested = false;
    @Nullable
    private Throwable lastLoggedError;

    private final ServiceConnection mConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder service) {
            boundService = ((AudioPlaybackService.LocalBinder) service).getService();
            isServiceBound = boundService != null;
            if (boundService == null) return;
            if (binding == null) return; // view already gone; nothing to drive
            updateServiceState();
            boundService.playState().observe(getViewLifecycleOwner(), AudioFragment.this::updatePlayState);
            boundService.showNotification();
            updatePrefs(boundService);

            if (boundService.getAutostartPref() && boundService.isStartable()) {
                play();
            }
        }

        public void onServiceDisconnected(ComponentName className) {
            boundService = null;
            isServiceBound = false;
            updateServiceState();
        }
    };

    // Echo guard for the buffer spinners: programmatic syncs from the service's
    // prefs already match its state, so only real user picks reach
    // setBufferUsec. Same idea as TechToggleRow.setCheckedQuietly.
    private final AdapterView.OnItemSelectedListener spinnerListener = new AdapterView.OnItemSelectedListener() {
        @Override
        public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            AudioPlaybackService service = boundService;
            if (binding == null || service == null) return;
            int headroomIndex = binding.bufferHeadroomSpinner.getSelectedItemPosition();
            int latencyIndex = binding.targetLatencySpinner.getSelectedItemPosition();
            if (headroomIndex < 0 || latencyIndex < 0) return;
            long headroomUsec = VALUES_BUFFER_HEADROOM.get(headroomIndex);
            long latencyUsec = VALUES_TARGET_LATENCY.get(latencyIndex);
            if (headroomUsec == service.getBufferHeadroom() && latencyUsec == service.getTargetLatency()) {
                return; // probe echo, not a user pick
            }
            service.setBufferUsec(headroomUsec, latencyUsec);
        }

        @Override
        public void onNothingSelected(AdapterView<?> parent) {}
    };

    // Add the newInstance method
    public static AudioFragment newInstance(int itemId) {
        AudioFragment fragment = new AudioFragment();
        Bundle args = new Bundle();
        args.putInt("ITEM_ID", itemId);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        audioPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (isGranted) {
                        play();
                    } else {
                        // denial lands in the status area + console, not a toast
                        showStatusError(getString(R.string.audio_permission_denied_cannot_start_playback));
                    }
                }
        );
        notificationPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (!isGranted) {
                        // We still try to play, but Android 13+ may block FGS without notifications allowed
                        showStatusError(getString(R.string.notification_permission_denied));
                    }
                }
        );
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = AudioBinding.inflate(inflater, container, false);

        // Play/Stop rides the run bar; label, status and enabled state all
        // follow the bound service's real play state, never the button text.
        binding.audioRunbar.setOnRunListener(this::onRunTapped);
        binding.audioRunbar.setRunEnabled(false);
        binding.audioRunbar.setBusy(false);
        binding.audioRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_audio_service_waiting));
        binding.audioRunbar.setSecondaryListener(this::onClearLogs);

        binding.bufferHeadroomSpinner.setAdapter(new ArrayAdapter<>(requireContext(),
                R.layout.nh_audio_spinner_item, formatValuesAsSeconds(VALUES_BUFFER_HEADROOM)));
        binding.bufferHeadroomSpinner.setSelection(DEFAULT_INDEX_BUFFER_HEADROOM);
        binding.bufferHeadroomSpinner.setOnItemSelectedListener(spinnerListener);
        binding.targetLatencySpinner.setAdapter(new ArrayAdapter<>(requireContext(),
                R.layout.nh_audio_spinner_item, formatValuesAsSeconds(VALUES_TARGET_LATENCY)));
        binding.targetLatencySpinner.setSelection(DEFAULT_INDEX_TARGET_LATENCY);
        binding.targetLatencySpinner.setOnItemSelectedListener(spinnerListener);

        binding.audioEmpty.setIcon(R.drawable.ic_action_play);
        binding.audioEmpty.setRetryListener(this::onRetryServiceBinding);
        updateServiceState();

        return binding.getRoot();
    }

    private boolean checkAndRequestAudioPermission() {
        String permission = Manifest.permission.RECORD_AUDIO;
        if (ContextCompat.checkSelfPermission(requireContext(), permission)
                != PackageManager.PERMISSION_GRANTED) {
            audioPermissionLauncher.launch(permission);
            return true;
        }
        return false;
    }

    private boolean checkAndRequestNotificationPermission() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            String permission = Manifest.permission.POST_NOTIFICATIONS;
            if (ContextCompat.checkSelfPermission(requireContext(), permission)
                    != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(permission);
                return true;
            }
        }
        return false;
    }

    @Override
    public void onStart() {
        super.onStart();
        bindToService();
    }

    private void bindToService() {
        if (bindRequested) return;
        bindRequested = requireActivity().bindService(
                new Intent(requireActivity(), AudioPlaybackService.class),
                mConnection, Context.BIND_AUTO_CREATE);
    }

    private void onRetryServiceBinding() {
        if (!isServiceBound) bindToService();
    }

    @Override
    public void onStop() {
        unbindFromService();
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        unbindFromService();
        boundService = null;
        binding = null;
    }

    private void unbindFromService() {
        if (isServiceBound || bindRequested) {
            try {
                requireActivity().unbindService(mConnection);
            } catch (IllegalArgumentException ignored) {
                // bindService never registered the connection; nothing to release
            }
            isServiceBound = false;
            bindRequested = false;
        }
    }

    // Helper method to format values as seconds
    private List<String> formatValuesAsSeconds(List<Long> values) {
        List<String> formattedValues = new ArrayList<>();
        for (Long value : values) {
            if (value >= 0) {
                formattedValues.add(String.format(Locale.getDefault(), "%.3fs", value / 1000000.0));
            } else {
                formattedValues.add(getString(R.string.nh_audio_buffer_default));
            }
        }
        return formattedValues;
    }

    private void updatePrefs(AudioPlaybackService service) {
        if (binding == null || service == null) {
            return;
        }

        String serverPref = service.getServerPref();
        if (serverPref != null && !serverPref.isEmpty()) {
            binding.serverInput.setText(serverPref);
        }

        int portPref = service.getPortPref();
        if (portPref > 0) {
            binding.portInput.setText(String.valueOf(portPref));
        }

        // probe-style sync: no listener fires, no spinner echo writes back
        binding.autoStart.setCheckedQuietly(service.getAutostartPref());
        setSpinnerSelection(binding.bufferHeadroomSpinner, VALUES_BUFFER_HEADROOM,
                service.getBufferHeadroom(), DEFAULT_INDEX_BUFFER_HEADROOM);
        setSpinnerSelection(binding.targetLatencySpinner, VALUES_TARGET_LATENCY,
                service.getTargetLatency(), DEFAULT_INDEX_TARGET_LATENCY);
    }

    private void setSpinnerSelection(Spinner spinner, List<Long> values, long value, int defaultIndex) {
        int pos = values.indexOf(value);
        spinner.setSelection(pos >= 0 ? pos : defaultIndex);
    }

    // Service connection state drives the status row, run bar and empty view;
    // playback visuals come from updatePlayState.
    private void updateServiceState() {
        if (binding == null) return;
        binding.statusService.setStatus(isServiceBound ? TechStatus.ON : TechStatus.OFF,
                getString(isServiceBound
                        ? R.string.nh_audio_service_connected
                        : R.string.nh_audio_service_waiting));
        if (!isServiceBound) {
            binding.audioRunbar.setRunEnabled(false);
            binding.audioRunbar.setBusy(false);
            binding.audioRunbar.setRunLabel(R.string.btn_waiting);
            binding.audioRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_audio_service_waiting));
        }
        updateEmptyState();
    }

    // Single source of truth for the run bar: the bound service's play state.
    // Labels and status follow it; the button text is never read back.
    private void updatePlayState(@NonNull AudioPlayState playState) {
        if (binding == null) return;

        boolean active = playState.isActive();
        boolean inFlight = playState == AudioPlayState.STARTING
                || playState == AudioPlayState.BUFFERING
                || playState == AudioPlayState.STOPPING;
        binding.audioRunbar.setRunLabel(playState == AudioPlayState.STOPPING
                ? R.string.btn_stopping
                : (active ? R.string.btn_stop : R.string.btn_play));
        binding.audioRunbar.setRunEnabled(playState != AudioPlayState.STOPPING);
        binding.audioRunbar.setBusy(inFlight);

        TechStatus status = playState == AudioPlayState.STARTED ? TechStatus.ON
                : (playState == AudioPlayState.STOPPED ? TechStatus.OFF : TechStatus.RUNNING);
        String word = getString(stateWordRes(playState));
        binding.audioRunbar.setStatus(status, word);
        binding.statusPlayback.setStatus(status, word);

        logState(playState);

        AudioPlaybackService service = boundService;
        if (service != null && service.getError() != null && service.getError() != lastLoggedError) {
            // a new error object means a new failure; don't replay stale ones
            lastLoggedError = service.getError();
            String message = service.getError().getMessage();
            binding.audioConsole.appendLine(getString(R.string.nh_audio_log_error,
                    message == null ? service.getError().getClass().getSimpleName() : message));
            binding.statusPlayback.setStatus(TechStatus.ERROR);
            binding.audioRunbar.setStatus(TechStatus.ERROR);
        }
        updateEmptyState();
    }

    private int stateWordRes(@NonNull AudioPlayState playState) {
        switch (playState) {
            case STARTING:
                return R.string.playback_status_starting;
            case BUFFERING:
                return R.string.playback_status_buffering;
            case STARTED:
                return R.string.playback_status_playing;
            case STOPPING:
                return R.string.playback_status_stopping;
            case STOPPED:
            default:
                return R.string.playback_status_stopped;
        }
    }

    private void logState(@NonNull AudioPlayState playState) {
        if (binding == null) return;
        String line;
        AudioPlaybackService service = boundService;
        switch (playState) {
            case STARTING:
                String server = service != null ? service.getServerPref() : null;
                int port = service != null ? service.getPortPref() : -1;
                if (server != null && !server.isEmpty() && port > 0) {
                    line = getString(R.string.nh_audio_log_connecting, server, port);
                } else {
                    line = getString(R.string.playback_status_starting);
                }
                break;
            case BUFFERING:
                line = getString(R.string.playback_status_buffering);
                break;
            case STARTED:
                line = getString(R.string.playback_status_playing);
                break;
            case STOPPING:
                line = getString(R.string.nh_audio_log_stopping);
                break;
            case STOPPED:
            default:
                line = getString(R.string.nh_audio_log_disconnected);
                break;
        }
        binding.audioConsole.appendLine(line);
    }

    // Denials and pre-flight failures land in the status area (run bar +
    // status row) and the console instead of a toast.
    private void showStatusError(String message) {
        if (binding == null) return;
        binding.audioConsole.appendLine(message);
        binding.statusPlayback.setStatus(TechStatus.ERROR);
        binding.audioRunbar.setStatus(TechStatus.ERROR, message);
        updateEmptyState();
    }

    private void updateEmptyState() {
        if (binding == null) return;
        boolean showEmpty = !isServiceBound || binding.audioConsole.getLines().isEmpty();
        binding.audioEmpty.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        binding.audioConsole.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
        if (!isServiceBound) {
            binding.audioEmpty.setTone(TechEmptyView.TONE_EMPTY);
            binding.audioEmpty.setTitle(getString(R.string.nh_audio_empty_service_title));
            binding.audioEmpty.setDetail(getString(R.string.audio_service_not_connected));
            binding.audioEmpty.setRetryListener(this::onRetryServiceBinding);
        } else {
            // cleared console: plain empty state until the next line lands
            binding.audioEmpty.setTitle(getString(R.string.nh_ui_empty_title));
            binding.audioEmpty.setDetail(getString(R.string.nh_ui_empty_detail));
            binding.audioEmpty.setRetryListener(null);
        }
    }

    private void onRunTapped() {
        AudioPlaybackService service = boundService;
        if (service == null) {
            showStatusError(getString(R.string.audio_service_not_connected));
            return;
        }
        AudioPlayState state = service.getPlayState();
        if (state == AudioPlayState.STOPPING) return; // button is disabled; belt
        if (state.isActive()) {
            stop();
        } else {
            play();
        }
    }

    private void onClearLogs() {
        if (binding == null) return;
        binding.audioConsole.clear();
        updateEmptyState();
        NhPaths.showMessage(requireContext(), getString(R.string.nh_ui_console_cleared));
    }

    public void play() {
        if (binding == null) {
            return;
        }
        if (checkAndRequestNotificationPermission()) return;
        if (checkAndRequestAudioPermission()) return;
        String server = binding.serverInput.getText() == null
                ? "" : binding.serverInput.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(binding.portInput.getText().toString());
        } catch (NumberFormatException e) {
            binding.portField.setError(getString(R.string.nh_audio_port_invalid));
            return;
        }
        // Clear any previous error messages
        binding.portField.setError(null);

        if (server.isEmpty()) {
            binding.serverField.setError(getString(R.string.nh_audio_server_empty));
            return;
        }
        binding.serverField.setError(null);

        AudioPlaybackService service = boundService;
        if (service == null) {
            showStatusError(getString(R.string.audio_service_not_bound));
            return;
        }
        if (!service.isStartable()) {
            return; // state moved on; the observer already relabeled the button
        }
        Log.d(TAG, "Attempting to play on server: " + server + " port: " + port);

        // Set preferences and start playback
        service.setPrefs(server, port, binding.autoStart.isChecked());
        service.play(server, port);
    }

    public void stop() {
        AudioPlaybackService service = boundService;
        if (service != null) {
            service.stop();
        }
    }
}
