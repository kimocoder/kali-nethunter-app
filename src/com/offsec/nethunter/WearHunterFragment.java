package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.text.HtmlCompat;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechConsoleBuffer;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.WearhunterAboutDialogBinding;
import com.offsec.nethunter.databinding.WearhunterBinding;
import com.offsec.nethunter.databinding.WearhunterMainBinding;
import com.offsec.nethunter.utils.TechToast;

/**
 * WearHunter: phone-side ADB control of a paired NetHunter watch (issue #415
 * rebuild). One-shot ADB actions run on the shared RootCommand runner with
 * output mirrored into the in-app console and state on the status card; the
 * interactive watch shell keeps a real terminal (in-app TerminalFragment per
 * the preference, NhTerm bridge fallback). Run/stop labels on the run bar come
 * from the runner's LiveData, never from button text.
 */
public class WearHunterFragment extends Fragment {

    public static final String TAG = "WearHunterFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String PREFS_FILE = "com.offsec.nethunter";
    private static final String PREF_SETUP_DONE = "wearhunter_setup_done";
    private static final String PREF_INAPP_TERMINAL = "inapp_terminal_enabled";
    private static final String KALI_BIN = "/data/data/com.offsec.nhterm/files/usr/bin/kali";

    protected SharedPreferences sharedpreferences;

    public static WearHunterFragment newInstance(int sectionNumber) {
        WearHunterFragment fragment = new WearHunterFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sharedpreferences = requireContext().getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
        RootCommand.init(requireContext());
    }

    // ---- pager host -------------------------------------------------------------------------

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        WearhunterBinding binding = WearhunterBinding.inflate(inflater, container, false);
        WearHunterFragment.TabsPagerAdapter tabsPagerAdapter = new WearHunterFragment.TabsPagerAdapter(this);
        binding.pagerWearHunter.setAdapter(tabsPagerAdapter);
        binding.pagerWearHunter.setOffscreenPageLimit(3);
        binding.pagerWearHunter.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                if (isAdded()) {
                    requireActivity().invalidateOptionsMenu();
                }
            }
        });
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (!(this instanceof WearHunterFragment.MainFragment)) {
            MenuHost menuHost = requireActivity();
            menuHost.addMenuProvider(new MenuProvider() {
                @Override
                public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                    menuInflater.inflate(R.menu.wearhunter, menu);
                }

                @Override
                public boolean onMenuItemSelected(@NonNull MenuItem item) {
                    int id = item.getItemId();
                    if (id == R.id.documentation) { RunDocumentation(); return true; }
                    if (id == R.id.setup) { RunSetup(); return true; }
                    if (id == R.id.update) { RunUpdate(); return true; }
                    if (id == R.id.about) { RunAbout(); return true; }
                    if (id == R.id.adbd_start) { RunADBDStart(); return true; }
                    if (id == R.id.adbd_stop) { RunADBDStop(); return true; }
                    if (id == R.id.adb_start) { RunADBStart(); return true; }
                    if (id == R.id.adb_kill) { RunADBKill(); return true; }

                    return false;
                }
            }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        }
    }

    // ---- menu actions -----------------------------------------------------------------------

    public void RunDocumentation() {
        String url = "https://www.kali.org/docs/nethunter/nethunter-wearhunter/";
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    public void RunSetup() {
        // adb lives in the Kali chroot, hence the apt install during setup
        runOnPage("sudo apt update && sudo apt -y install adb", this::markSetupDone);
    }

    public void RunUpdate() {
        runOnPage("sudo apt update && apt --only-upgrade -y install adb", this::markSetupDone);
    }

    public void RunADBDStart() {
        runOnPageHost("start adbd");
    }

    public void RunADBDStop() {
        runOnPageHost("stop adbd");
    }

    public void RunADBStart() {
        MainFragment page = mainPage();
        if (page != null) {
            page.executeDetached("adb start-server");
        } else {
            runInExternalTerminal("adb start-server");
        }
    }

    public void RunADBKill() {
        runOnPage("adb kill-server", null);
    }

    private void markSetupDone() {
        sharedpreferences.edit().putBoolean(PREF_SETUP_DONE, true).apply();
    }

    /** The pager's single content page, wherever this is called from. */
    @Nullable
    private MainFragment mainPage() {
        if (this instanceof MainFragment) return (MainFragment) this;
        for (Fragment page : getChildFragmentManager().getFragments()) {
            if (page instanceof MainFragment) return (MainFragment) page;
        }
        return null;
    }

    /** Kali-side command with console output; legacy bridge only if the page is somehow gone. */
    private void runOnPage(String cmd, @Nullable Runnable onSuccess) {
        MainFragment page = mainPage();
        if (page != null) {
            page.execute(cmd, true, onSuccess);
            return;
        }
        if (onSuccess != null) onSuccess.run();
        runInExternalTerminal(cmd);
    }

    /** Android-host command (adbd control); still runs without a page, just without the console. */
    private void runOnPageHost(String cmd) {
        MainFragment page = mainPage();
        if (page != null) page.execute(cmd, false, null);
        else RootCommand.run(cmd);
    }

    @SuppressLint("SdcardPath")
    void runInExternalTerminal(String cmd) {
        if (!isAdded()) return;
        startActivity(Bridge.createExecuteIntent(KALI_BIN, cmd));
    }

    // ---- dialogs ----------------------------------------------------------------------------

    public void SetupDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_wh_setup_dialog_title);
        builder.setMessage(R.string.nh_wh_setup_dialog_message);
        builder.setPositiveButton(R.string.nh_wh_setup_dialog_action, (dialog, which) -> RunSetup());
        builder.show();
    }

    public void RunAbout() {
        Context context = requireContext();
        WearhunterAboutDialogBinding dialogBinding =
                WearhunterAboutDialogBinding.inflate(LayoutInflater.from(context));

        dialogBinding.aboutText.setText(HtmlCompat.fromHtml(
                getString(R.string.about_text), HtmlCompat.FROM_HTML_MODE_LEGACY));
        dialogBinding.aboutText.setMovementMethod(LinkMovementMethod.getInstance());

        // Easter egg (kept from the original): 3 taps tease, 7 play the alarm
        MediaPlayer mediaPlayer = MediaPlayer.create(context, R.raw.secret_alarm);
        final int[] clickCount = {0};
        dialogBinding.easterEggButton.setOnClickListener(v -> {
            clickCount[0]++;
            if (clickCount[0] == 3) {
                showToast(getString(R.string.nh_wh_easter_egg_hint));
            }
            if (clickCount[0] == 7) {
                if (mediaPlayer != null && !mediaPlayer.isPlaying()) mediaPlayer.start();
                clickCount[0] = 0; // reset after playing sound
            }
        });

        Dialog dialog = new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.about_wearhunter)
                .setView(dialogBinding.getRoot())
                .setNegativeButton(R.string.nh_wh_about_close, null)
                .show();
        // release on any dismiss, not only on the Close button
        if (mediaPlayer != null) {
            dialog.setOnDismissListener(d -> {
                if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                mediaPlayer.release();
            });
        }
    }

    // Simplified message helper: TechToast already replaces the previous bar.
    public void showToast(String message) {
        TechToast.show(requireActivity(), message, true);
    }

    public static class TabsPagerAdapter extends FragmentStateAdapter {
        TabsPagerAdapter(@NonNull Fragment fragment) { super(fragment); }
        @NonNull @Override public Fragment createFragment(int position) { return new WearHunterFragment.MainFragment(); }
        @Override public int getItemCount() { return 1; }
    }

    // ---- the content page -------------------------------------------------------------------

    public static class MainFragment extends WearHunterFragment {

        private static final String KEY_SAVED_FIELDS = "wearhunter_saved_fields";
        private static final String ADBD_CHECK = "adbd";   // kaliservices probe contract
        private static final int PROBE_SECONDS = 20;

        @Nullable
        private WearhunterMainBinding binding;
        @Nullable
        private CommandConsoleBuffer buffer;
        @Nullable
        private LiveData<CommandState> currentRun;
        @Nullable
        private ServiceProbe.Monitor adbdMonitor;

        private final TechConsoleBuffer.Listener consoleListener = new TechConsoleBuffer.Listener() {
            @Override
            public void onConsoleLine(String line) { updateConsoleEmpty(); }

            @Override
            public void onConsoleCleared() { updateConsoleEmpty(); }
        };

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container,
                                 Bundle savedInstanceState) {
            binding = WearhunterMainBinding.inflate(inflater, container, false);
            return binding.getRoot();
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            if (binding == null) return;

            buffer = new CommandConsoleBuffer();
            binding.console.attachTo(buffer);
            buffer.addConsoleListener(consoleListener);
            binding.consoleEmpty.setIcon(R.drawable.ic_action_terminal);
            binding.consoleEmpty.setDetail(getString(R.string.nh_wh_console_empty_detail));

            binding.runbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));

            adbdMonitor = ServiceProbe.monitor(ADBD_CHECK);
            adbdMonitor.live().observe(getViewLifecycleOwner(), this::onAdbdStatus);
            adbdMonitor.refresh();

            wireButtons();
            restoreSavedFields(savedInstanceState);
            updateConsoleEmpty();
            probeWatch();

            // First run: offer the setup check once
            if (!sharedpreferences.getBoolean(PREF_SETUP_DONE, false)) {
                SetupDialog();
            }
        }

        @Override
        public void onDestroyView() {
            binding = null;
            buffer = null;
            currentRun = null;
            adbdMonitor = null;   // the monitor itself is shared; only drop our reference
            super.onDestroyView();
        }

        private void wireButtons() {
            // Connection
            binding.buttonAdbConnect.setOnClickListener(v -> {
                String target = requireTarget();
                if (target != null) executeChroot("adb connect " + target);
            });
            binding.buttonAdbDisconnect.setOnClickListener(v -> {
                String target = requireTarget();
                if (target != null) executeChroot("adb disconnect " + target);
            });
            binding.buttonAdbTcpip.setOnClickListener(v -> {
                String port = requirePort();
                if (port != null) executeChroot("adb tcpip " + port);
            });
            binding.buttonAdbForwardAdbhub.setOnClickListener(v -> {
                String port = requirePort();
                if (port != null) {
                    executeChroot("adb forward tcp:" + port + " localabstract:/adb-hub");
                }
            });
            binding.buttonAdbSetprop.setOnClickListener(v -> {
                String port = requirePort();
                if (port != null) executeHost("setprop service.adb.tcp.port " + port);
            });
            binding.buttonAdbDevices.setOnClickListener(v -> executeChroot("adb devices -l"));

            // Shell: plain Run lives on the sticky run bar
            binding.interactiveBootkali.setOnClickListener(v -> {
                String target = requireTarget();
                if (target == null) return;
                openInteractive("adb -s " + target
                        + " shell -t su -c '/data/data/com.offsec.nethunter/scripts/bootkali'");
            });
            binding.runAsRootAdb.setOnClickListener(v -> runShellCommand(true));

            // Input
            binding.launchNhApp.setOnClickListener(v ->
                    launchOnWatch("com.offsec.nethunter/.AppNavHomeActivity"));
            binding.launchNhTerm.setOnClickListener(v ->
                    launchOnWatch("com.offsec.nhterm/.ui.term.NeoTermActivity"));
            binding.buttonWriteText.setOnClickListener(v -> {
                String target = requireTarget();
                if (target == null) return;
                String text = fieldText(binding.watchText);
                if (text.isEmpty()) {
                    binding.watchTextLayout.setError(getString(R.string.nh_wh_err_text));
                    return;
                }
                // adb input text takes %s as the space escape
                executeChroot("adb -s " + target + " shell input text \"" + text.replace(" ", "%s") + "\"");
            });
            binding.buttonEnterKeyEvent.setOnClickListener(v -> {
                String target = requireTarget();
                if (target != null) {
                    executeChroot("adb -s " + target + " shell input keyevent 66");
                }
            });

            // Install
            binding.adbInstallApk.setOnClickListener(v -> {
                String target = requireTarget();
                if (target == null) return;
                String apk = fieldText(binding.apkPathText);
                if (apk.isEmpty()) {
                    binding.apkPathLayout.setError(getString(R.string.nh_wh_err_apk));
                    return;
                }
                executeChroot("adb -s " + target + " install " + apk);
            });

            // Run bar: Run executes the shell command; Stop cancels what is in flight
            binding.runbar.setOnRunListener(this::onRunTapped);
            binding.runbar.setSecondaryListener(() -> {
                if (buffer != null) buffer.clear();
            });
        }

        private void onRunTapped() {
            CommandState state = currentRun != null ? currentRun.getValue() : null;
            if (state instanceof CommandState.Running) {
                ((CommandState.Running) state).cancel();
                return;
            }
            runShellCommand(false);
        }

        private void runShellCommand(boolean root) {
            String target = requireTarget();
            if (target == null) return;
            String cmd = fieldText(binding.adbShellCmd);
            if (cmd.isEmpty()) {
                binding.adbShellCmdLayout.setError(getString(R.string.nh_wh_err_cmd));
                return;
            }
            executeChroot("adb -s " + target + " shell " + (root ? "su -c " : "") + cmd);
        }

        private void launchOnWatch(String component) {
            String target = requireTarget();
            if (target != null) {
                executeChroot("adb -s " + target + " shell am start -n " + component);
            }
        }

        /** Interactive session: a console cannot take stdin, so it needs a real terminal. */
        @SuppressLint("SdcardPath")
        private void openInteractive(String cmd) {
            if (sharedpreferences.getBoolean(PREF_INAPP_TERMINAL, false)) {
                Activity activity = getActivity();
                if (activity instanceof AppCompatActivity) {
                    try {
                        AppCompatActivity app = (AppCompatActivity) activity;
                        TerminalFragment terminal = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                        app.getSupportFragmentManager()
                                .beginTransaction()
                                .replace(R.id.container, terminal)
                                .addToBackStack(null)
                                .commitAllowingStateLoss();
                        return;
                    } catch (Throwable t) {
                        Log.d(TAG, "in-app terminal fallback: " + t.getMessage());
                    }
                }
            }
            runInExternalTerminal(cmd);
        }

        // ---- command plumbing ---------------------------------------------------------------

        void executeChroot(String cmd) { execute(cmd, true, true, null); }

        void executeHost(String cmd) { execute(cmd, false, true, null); }

        void executeDetached(String cmd) { execute(cmd, true, false, null); }

        void execute(String cmd, boolean chroot, @Nullable Runnable onSuccess) {
            execute(cmd, chroot, true, onSuccess);
        }

        private void execute(String cmd, boolean chroot, boolean supervised, @Nullable Runnable onSuccess) {
            CommandConsoleBuffer consoleBuffer = buffer;
            if (binding == null || consoleBuffer == null) return;
            consoleBuffer.append(getString(R.string.nh_wh_console_cmd, cmd));
            // Page commands (apt install/upgrade of adb, sideloads) used to run in a terminal
            // with no deadline; give them the runner's longest — the run bar can cancel.
            int t = RootCommand.MAX_SECONDS;
            LiveData<CommandState> run = chroot
                    ? (supervised ? RootCommand.runChroot(t, consoleBuffer, cmd)
                            : RootCommand.runChrootDetached(t, consoleBuffer, cmd))
                    : (supervised ? RootCommand.run(t, consoleBuffer, cmd)
                            : RootCommand.runDetached(t, consoleBuffer, cmd));
            currentRun = run;
            run.observe(getViewLifecycleOwner(), state -> onCommandState(state, onSuccess));
        }

        private void onCommandState(CommandState state, @Nullable Runnable onSuccess) {
            if (binding == null) return;
            if (state.isRunning()) {
                binding.runbar.setBusy(true);
                binding.runbar.setRunLabel(R.string.btn_stop);
                binding.runbar.setRunEnabled(true);
                binding.runbar.setStatus(TechStatus.RUNNING);
                return;
            }
            binding.runbar.setBusy(false);
            binding.runbar.setRunLabel(R.string.run);
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded) {
                binding.runbar.setStatus(TechStatus.ON, getString(R.string.nh_wh_status_done));
                if (onSuccess != null) onSuccess.run();
            } else {
                binding.runbar.setStatus(TechStatus.ERROR, getString(R.string.nh_wh_status_failed));
                if (result != null && buffer != null) {
                    buffer.append(result.describeFailure());   // one line + stderr tail
                }
            }
            // whatever ran may have changed adb state: read it back for real
            if (adbdMonitor != null) adbdMonitor.refresh();
            probeWatch();
        }

        // ---- real state ---------------------------------------------------------------------

        private void onAdbdStatus(ServiceStatus status) {
            if (binding == null) return;
            switch (status) {
                case ON:
                    binding.statusAdbd.setStatus(TechStatus.ON, getString(R.string.nh_wh_adbd_running));
                    break;
                case OFF:
                    binding.statusAdbd.setStatus(TechStatus.OFF, getString(R.string.nh_wh_adbd_stopped));
                    break;
                case ERROR:
                    binding.statusAdbd.setStatus(TechStatus.ERROR);
                    break;
                default:
                    binding.statusAdbd.setStatus(TechStatus.UNKNOWN);
                    break;
            }
        }

        /** Asks the chroot adb whether the target from the fields is connected. */
        private void probeWatch() {
            if (binding == null) return;
            String target = currentTarget();
            if (target == null || !target.matches("[A-Za-z0-9.:-]+")) {
                binding.statusWatch.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_wh_status_no_target));
                return;
            }
            binding.statusWatch.setStatus(TechStatus.RUNNING, getString(R.string.nh_wh_status_checking));
            RootCommand.runChroot(PROBE_SECONDS, null,
                            "adb devices | grep -F '" + target + "' | grep -c 'device$' || true")
                    .observe(getViewLifecycleOwner(), this::onProbeState);
        }

        private void onProbeState(CommandState state) {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded && result != null
                    && result.stdout.trim().endsWith("1")) {
                binding.statusWatch.setStatus(TechStatus.ON, getString(R.string.nh_wh_status_connected));
            } else if (state instanceof CommandState.Succeeded) {
                binding.statusWatch.setStatus(TechStatus.OFF, getString(R.string.nh_wh_status_disconnected));
            } else {
                binding.statusWatch.setStatus(TechStatus.ERROR);
            }
        }

        // ---- fields -------------------------------------------------------------------------

        @Nullable
        private String requireTarget() {
            if (binding == null) return null;
            String ip = fieldText(binding.watchIp);
            String port = fieldText(binding.watchPort);
            boolean ok = true;
            if (ip.isEmpty()) {
                binding.watchIpLayout.setError(getString(R.string.nh_wh_err_ip));
                ok = false;
            }
            if (port.isEmpty()) {
                binding.watchPortLayout.setError(getString(R.string.nh_wh_err_port));
                ok = false;
            }
            return ok ? ip + ":" + port : null;
        }

        @Nullable
        private String requirePort() {
            if (binding == null) return null;
            String port = fieldText(binding.watchPort);
            if (port.isEmpty()) {
                binding.watchPortLayout.setError(getString(R.string.nh_wh_err_port));
                return null;
            }
            return port;
        }

        @Nullable
        private String currentTarget() {
            if (binding == null) return null;
            String ip = fieldText(binding.watchIp);
            String port = fieldText(binding.watchPort);
            if (ip.isEmpty() || port.isEmpty()) return null;
            return ip + ":" + port;
        }

        private static String fieldText(TextInputEditText field) {
            return field.getText() == null ? "" : field.getText().toString().trim();
        }

        /** Rotation used to wipe typed values back to the XML defaults; keep what was typed. */
        @Override
        public void onSaveInstanceState(@NonNull Bundle outState) {
            super.onSaveInstanceState(outState);
            if (binding != null) {
                outState.putStringArray(KEY_SAVED_FIELDS, new String[] {
                        fieldText(binding.watchIp), fieldText(binding.watchPort),
                        fieldText(binding.adbShellCmd), fieldText(binding.watchText),
                        fieldText(binding.apkPathText) });
            }
        }

        private void restoreSavedFields(@Nullable Bundle savedInstanceState) {
            if (savedInstanceState == null || binding == null) return;
            String[] fields = savedInstanceState.getStringArray(KEY_SAVED_FIELDS);
            if (fields == null || fields.length != 5) return;
            binding.watchIp.setText(fields[0]);
            binding.watchPort.setText(fields[1]);
            binding.adbShellCmd.setText(fields[2]);
            binding.watchText.setText(fields[3]);
            binding.apkPathText.setText(fields[4]);
        }

        private void updateConsoleEmpty() {
            if (binding == null) return;
            boolean empty = binding.console.getLines().isEmpty();
            binding.consoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
    }
}
