package com.offsec.nethunter;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.databinding.WifiSessionActivityBinding;
import com.offsec.nethunter.databinding.WifiSessionProgressBinding;
import com.offsec.nethunter.service.WifiSessionService;
import com.offsec.nethunter.wifi.WifiSessionRequest;
import com.offsec.nethunter.wifi.WifiSessionState;

/** Observes a reserved session. Opening, rotating, or closing this screen never starts radio work. */
public class WifiSessionActivity extends AppCompatActivity {
    private static final String GENERATION = "session_generation";
    private long generation;
    private WifiSessionRequest request;
    private WifiSessionActivityBinding binding;
    private TabLayoutMediator mediator;

    public static Intent intent(Context context) {
        WifiSessionState.Snapshot session = WifiSessionState.current();
        Intent intent = new Intent(context, WifiSessionActivity.class)
                .putExtra(GENERATION, session.generation)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return session.request == null ? intent : session.request.write(intent);
    }

    @Override protected void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        generation = getIntent().getLongExtra(GENERATION, -1);
        try { request = WifiSessionRequest.read(getIntent()); }
        catch (IllegalArgumentException | NullPointerException ignored) { request = null; }
        binding = WifiSessionActivityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        com.offsec.nethunter.utils.TechSystemUi.apply(this);
        if (getResources().getConfiguration().screenHeightDp < 480) {
            // The current stage is also in each tab; reserve short windows for their content.
            binding.wifiSessionFooterStatus.setVisibility(View.GONE);
            int horizontal = Math.round(16 * getResources().getDisplayMetrics().density);
            int vertical = Math.round(4 * getResources().getDisplayMetrics().density);
            binding.wifiSessionFooter.setPadding(horizontal, vertical, horizontal, vertical);
        }
        setTitle(request != null && request.mode == WifiSessionRequest.Mode.PMKID_CAPTURE ? R.string.wifi_pmkid_session
                : request != null && request.mode == WifiSessionRequest.Mode.DEAUTH
                ? R.string.wifi_deauth_session : R.string.wifi_capture_session);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            if (request != null && getResources().getConfiguration().fontScale <= 1.3f) {
                getSupportActionBar().setSubtitle(request.ssid.isEmpty() ? request.bssid : request.ssid);
            }
        }
        binding.wifiSessionPager.setAdapter(new FragmentStateAdapter(this) {
            @NonNull @Override public Fragment createFragment(int position) {
                return position == 0 ? new ProgressTab() : WifiLogFragment.forSession(generation);
            }
            @Override public int getItemCount() { return 2; }
        });
        mediator = new TabLayoutMediator(binding.wifiSessionTabs, binding.wifiSessionPager,
                (tab, position) -> tab.setText(position == 0 ? R.string.wifi_progress : R.string.wifi_logs));
        mediator.attach();
        binding.wifiSessionBack.setOnClickListener(v -> returnToModule(-1));
        binding.wifiSessionCaptures.setOnClickListener(v -> returnToModule(1));
        binding.wifiSessionStop.setOnClickListener(v -> {
            WifiSessionService.stop(this, generation);
            renderControls(WifiSessionState.current());
        });
        WifiSessionState.live().observe(this, this::renderControls);
    }

    private boolean matches(WifiSessionState.Snapshot session) {
        return request != null && session.generation == generation && session.request != null;
    }

    private void renderControls(WifiSessionState.Snapshot session) {
        boolean available = matches(session);
        boolean active = available && session.active;
        if (available && !active) WifiSessionState.markCompletedSessionViewed(generation);
        binding.wifiSessionFooterStatus.setText(!available ? R.string.wifi_session_unavailable : active
                ? (session.stopRequested ? R.string.wifi_stage_stopping : R.string.wifi_session_running)
                : (session.error ? R.string.wifi_session_failed : R.string.wifi_session_finished));
        MaterialButton stop = binding.wifiSessionStop;
        stop.setVisibility(active ? View.VISIBLE : View.GONE);
        stop.setEnabled(active && session.cancellable && !session.stopRequested);
        stop.setAlpha(stop.isEnabled() ? 1f : 0.45f);
        stop.setText(session.stopRequested ? R.string.wifi_stage_stopping : R.string.wifi_stop);
        binding.wifiSessionBack.setText(active
                ? R.string.wifi_session_background : R.string.wifi_session_back);
        binding.wifiSessionCaptures.setVisibility(available && !active && !session.captureId.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void returnToModule(int tab) {
        WifiSessionState.markCompletedSessionViewed(generation);
        Intent intent = new Intent(this, AppNavHomeActivity.class).putExtra("open_wifi", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (tab >= 0) intent.putExtra("wifi_tab", tab);
        startActivity(intent);
        finish();
    }

    @Override public boolean onSupportNavigateUp() { returnToModule(-1); return true; }

    @Override protected void onStop() {
        WifiSessionState.markCompletedSessionViewed(generation);
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getLongExtra(GENERATION, -1) != generation) { setIntent(intent); recreate(); }
    }

    @Override protected void onDestroy() {
        if (mediator != null) mediator.detach();
        if (binding != null) binding.wifiSessionPager.setAdapter(null);
        super.onDestroy();
    }

    public static class ProgressTab extends Fragment {
        @Nullable
        private WifiSessionProgressBinding binding;

        @Nullable @Override public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle state) {
            binding = WifiSessionProgressBinding.inflate(inflater, container, false);
            return binding.getRoot();
        }

        @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
            WifiSessionProgressBinding b = binding;
            WifiSessionActivity activity = (WifiSessionActivity) requireActivity();
            WifiSessionRequest request = activity.request;
            b.wifiSessionTarget.setVisibility(request == null ? View.GONE : View.VISIBLE);
            if (request != null) {
                b.wifiSessionSsid.setText(request.ssid.isEmpty() ? getString(R.string.wifi_hidden_network) : request.ssid);
                b.wifiSessionBssid.setText(request.bssid);
                b.wifiSessionClient.setText(request.mode == WifiSessionRequest.Mode.PMKID_CAPTURE
                        ? getString(R.string.wifi_clientless) : request.client.isEmpty() ? getString(R.string.wifi_all_clients) : request.client);
                b.wifiSessionAdapter.setText(getString(R.string.wifi_session_adapter_channel, request.iface, request.channel));
                b.wifiSessionMode.setText(request.mode == WifiSessionRequest.Mode.PMKID_CAPTURE
                        ? R.string.wifi_pmkid_mode : request.mode == WifiSessionRequest.Mode.DEAUTH
                        ? R.string.wifi_deauth_action : request.assist ? R.string.wifi_session_assisted : R.string.wifi_session_passive);
                b.wifiSessionLimitLabel.setText(request.mode == WifiSessionRequest.Mode.DEAUTH
                        ? R.string.wifi_deauth_limit : R.string.wifi_session_limit);
                b.wifiSessionLimit.setText(getString(R.string.wifi_time_seconds, request.seconds));
            }
            WifiSessionState.live().observe(getViewLifecycleOwner(), session -> {
                boolean available = activity.matches(session);
                boolean active = available && session.active;
                b.wifiSessionPhase.setText(!available ? getString(R.string.wifi_session_unavailable_help)
                        : session.status.isEmpty() ? getString(R.string.wifi_stage_preparing) : session.status);
                b.wifiSessionPhase.setTextColor(ContextCompat.getColor(requireContext(), available && session.error
                        ? R.color.system_status_error : R.color.md_theme_dark_onSurface));
                b.wifiSessionElapsed.setText(DateUtils.formatElapsedTime(available ? session.elapsed : 0));
                b.wifiSessionBusy.setVisibility(active ? View.VISIBLE : View.GONE);
                b.wifiSessionHelp.setVisibility(active ? View.VISIBLE : View.GONE);
                b.wifiSessionResult.setVisibility(available && !active && !session.captureId.isEmpty() ? View.VISIBLE : View.GONE);
                if (available) b.wifiSessionResult.setText(WifiFragment.captureState(requireContext(), session.captureValidation));
            });
        }

        @Override public void onDestroyView() {
            binding = null;
            super.onDestroyView();
        }
    }
}
