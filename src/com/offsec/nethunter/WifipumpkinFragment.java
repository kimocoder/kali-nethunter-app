package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.ManaHostapdWpeBinding;
import com.offsec.nethunter.databinding.SourceShortBinding;
import com.offsec.nethunter.databinding.WifipumpkinHostapdBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wifipumpkin3 launcher. Run state is the real thing: a ServiceProbe pgrep on
 * the wifipumpkin3 process the start script spawns, mirrored into the run bar
 * and the status card — never button text. Start writes the settings to
 * start-wp3.sh through RootCommand, then hands the script to the Kali terminal;
 * Stop interrupts the script's own process group so its cleanup trap restores
 * the AP VIF and iptables.
 */
public class WifipumpkinFragment extends Fragment {

    private static final String TAG = "WifipumpkinFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    /** The spinner's placeholder entry; machine value, not UI copy. */
    private static final String NONE_TEMPLATE = "None";
    private static final long PROBE_RETRY_MS = 10_000L;
    private static final float DISABLED_ALPHA = 0.5f;

    private static final String GENERATE_CERTS_CMD = "cd /etc/hostapd-wpe/certs && ./bootstrap";
    private static final String HEREDOC_MARK = "NH_WP3_EOF";

    private WifipumpkinHostapdBinding binding;
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    @Nullable
    private ServiceProbe.Monitor wp3Monitor;
    @Nullable
    private Handler mainHandler;

    private boolean wp3Running;        // mirror of the monitor's real state
    private boolean startHandedOff;    // start handed to the terminal, probe not confirmed yet
    private boolean wp3Installed;      // chroot binaries or the standalone app
    private boolean firstResume = true;
    private ServiceStatus lastStatus = ServiceStatus.UNKNOWN;
    private String selectedTemplateName = NONE_TEMPLATE;

    private final ActivityResultLauncher<String> pickZipLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                Context context = getContext();
                if (context == null) return;
                if (!wp3Installed) {
                    NhPaths.showMessage(context, context.getString(R.string.nh_wp3_run_setup_first));
                    return;
                }
                String filePath = Objects.requireNonNull(uri.getPath());
                filePath = filePath.replace("/document/primary:", "/sdcard/");
                installTemplateZip(filePath);
            });

    public static WifipumpkinFragment newInstance(int sectionNumber) {
        WifipumpkinFragment fragment = new WifipumpkinFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    // Minimal shell-quoting for values passed into root and chroot commands
    private static String shQuote(String s) {
        if (s == null) return "''";
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** Strips characters that would break the sed lines or the start script. */
    private static String sanitize(String value) {
        if (value == null) return "";
        return value.replaceAll("[\\\\\"'\\n\\r;$`]", "").trim();
    }

    /**
     * The probe behind the run bar: matches only the wifipumpkin3 process our
     * start script launches ("wifipumpkin3 --xpulp ..."). The bracket keeps the
     * probe's own wrapper processes from matching themselves.
     */
    private static String wp3CheckCommand() {
        String busybox = NhPaths.BUSYBOX == null ? "" : NhPaths.BUSYBOX;
        String ps = busybox.isEmpty() ? "ps -eo args" : shQuote(busybox) + " ps -o args";
        return ps + " 2>/dev/null | grep -v grep | grep -q 'wifipumpkin[3] --xpulp' && echo 1 || echo 0";
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RootCommand.init(requireContext());
        wp3Monitor = ServiceProbe.monitor(wp3CheckCommand());
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = WifipumpkinHostapdBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        mainHandler = new Handler(Looper.getMainLooper());
        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.nh_x5_wifipumpkin, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.nh_x5_wp3_setup) {
                    RunSetup();
                    return true;
                } else if (id == R.id.nh_x5_wp3_update) {
                    RunUpdate();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        // Watch: the long description does not fit the round screen
        if (WatchUi.isWatch(requireContext())) binding.wp3Desc.setVisibility(View.GONE);

        binding.console.attachTo(consoleBuffer);
        binding.consoleEmpty.setDetail(getString(R.string.nh_wp3_console_empty_detail));
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines ->
                binding.consoleEmpty.setVisibility(lines.isEmpty() ? View.VISIBLE : View.GONE));

        if (wp3Monitor != null) {
            wp3Monitor.live().observe(getViewLifecycleOwner(), this::renderRunState);
        }

        binding.runbar.setOnRunListener(this::onRunTapped);
        binding.runbar.setSecondaryListener(() -> consoleBuffer.clear());
        binding.templatebrowse.setOnClickListener(v -> pickZipLauncher.launch("application/zip"));
        binding.refreshTemplates.setOnClickListener(v -> {
            if (wp3Installed) refreshTemplates();
        });

        wireTemplateSelection();
        wirePreviewToggle();
        probeAll();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (firstResume) {
            firstResume = false;
            return;
        }
        // Back from the Kali terminal: re-read everything the session may have changed
        if (wp3Monitor != null) wp3Monitor.refresh();
        if (wp3Installed) refreshTemplates();
        else probeInstalled();
    }

    @Override
    public void onDestroyView() {
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
            mainHandler = null;
        }
        binding = null;
        super.onDestroyView();
    }

    // ---- real state ----

    /** The whole run bar and status card follow the probe, never button text. */
    private void renderRunState(ServiceStatus status) {
        if (binding == null) return;
        lastStatus = status;
        wp3Running = status == ServiceStatus.ON;
        binding.wp3ServiceStatus.setStatus(toTechStatus(status));
        if (wp3Running) {
            startHandedOff = false;
            binding.runbar.setRunLabel(R.string.Stop);
            binding.runbar.setRunEnabled(true);
            binding.runbar.setStatus(TechStatus.RUNNING);
        } else {
            binding.runbar.setRunLabel(R.string.Start);
            // a dead probe must not lock the button: ERROR/UNKNOWN re-enable so the user can retry
            binding.runbar.setRunEnabled(!startHandedOff
                    || status == ServiceStatus.ERROR
                    || status == ServiceStatus.UNKNOWN);
            if (startHandedOff) {
                // handed to the terminal, probe has not seen the process yet
                binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_wp3_starting_status));
            } else {
                binding.runbar.setStatus(toTechStatus(status));
            }
        }
    }

    private static TechStatus toTechStatus(ServiceStatus status) {
        switch (status) {
            case ON: return TechStatus.RUNNING;    // a running attack reads as Running, not On
            case OFF: return TechStatus.OFF;
            case ERROR: return TechStatus.ERROR;
            default: return TechStatus.UNKNOWN;
        }
    }

    private void onRunTapped() {
        if (binding == null) return;
        if (wp3Running) stopWp3();
        else startWp3();
    }

    private void scheduleProbeRetry() {
        Handler handler = mainHandler;
        ServiceProbe.Monitor monitor = wp3Monitor;
        if (handler == null || monitor == null) return;
        handler.postDelayed(() -> {
            if (binding == null) return;
            if (!wp3Running && startHandedOff) {
                // the probe had its chance and the process never showed up
                // (script died early, or setup is still apt-installing in the
                // terminal): stop claiming Starting and let the user act again
                startHandedOff = false;
                renderRunState(lastStatus);
            }
            monitor.refresh();
        }, PROBE_RETRY_MS);
    }

    // ---- start: settings via RootCommand, then the terminal handoff ----

    private void startWp3() {
        if (binding == null) return;
        binding.runbar.setRunEnabled(false);
        binding.runbar.setBusy(true);
        binding.runbar.setStatusText(R.string.nh_wp3_applying_settings);

        String script = NhPaths.APP_SD_FILES_PATH + "/modules/start-wp3.sh";
        String wlan0to1 = binding.wlan0to1Toggle.isChecked() ? "1" : "0";
        // || exit 1 chains the writes: one failed sed fails the whole run
        String[] sedLines = {
                "sed -i '/^APIFACE=/c\\APIFACE=" + sanitize(textOf(binding.apInterface)) + "' " + shQuote(script) + " || exit 1",
                "sed -i '/^NETIFACE=/c\\NETIFACE=" + sanitize(textOf(binding.netInterface)) + "' " + shQuote(script) + " || exit 1",
                "sed -i '/^SSID=/c\\SSID=\"" + sanitize(textOf(binding.ssid)) + "\"' " + shQuote(script) + " || exit 1",
                "sed -i '/^BSSID=/c\\BSSID=" + sanitize(textOf(binding.bssid)) + "' " + shQuote(script) + " || exit 1",
                "sed -i '/^CHANNEL=/c\\CHANNEL=" + sanitize(textOf(binding.channel)) + "' " + shQuote(script) + " || exit 1",
                "sed -i '/^WLAN0TO1=/c\\WLAN0TO1=" + wlan0to1 + "' " + shQuote(script) + " || exit 1",
                "sed -i '/^TEMPLATE=/c\\TEMPLATE=" + sanitize(selectedTemplateValue()) + "' " + shQuote(script) + " || exit 1",
        };

        RootCommand.run(consoleBuffer, sedLines).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            binding.runbar.setBusy(false);
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                consoleBuffer.append(getString(R.string.nh_wp3_settings_applied));
                consoleBuffer.append(getString(R.string.nh_wp3_starting_note));
                consoleBuffer.append(getString(R.string.nh_wp3_terminal_note));
                startHandedOff = true;
                renderRunState(ServiceStatus.OFF);    // keeps Start disabled + Starting... until the probe flips
                handOffToKaliTerminal(this, NhPaths.makeTermTitle("Wifipumpkin3")
                        + "bash " + shQuote(script));
                if (wp3Monitor != null) wp3Monitor.refresh();
                scheduleProbeRetry();
            } else if (result != null) {
                binding.runbar.setRunEnabled(true);
                binding.runbar.setStatus(TechStatus.ERROR);
                consoleBuffer.append(result.describeFailure());
            }
        });
    }

    private String selectedTemplateValue() {
        return NONE_TEMPLATE.equals(selectedTemplateName) ? "" : selectedTemplateName;
    }

    // ---- stop: scoped interrupt of the script's process group ----

    /**
     * The old stop ran a blanket "pkill python3" that killed every Python on
     * the device. Instead we interrupt only the process group(s) running
     * start-wp3.sh — the Ctrl+C equivalent — so the script's own trap cleans
     * up dnschef, restores iptables and removes the AP VIF.
     */
    private void stopWp3() {
        if (binding == null) return;
        binding.runbar.setRunEnabled(false);
        binding.runbar.setBusy(true);
        binding.runbar.setStatusText(R.string.nh_wp3_stopping_status);

        String idleMsg = shQuote(getString(R.string.nh_wp3_stop_not_running));
        String signalMsg = shQuote(getString(R.string.nh_wp3_stop_signaling));
        String cmd = "pgs=\"$(ps -eo pgid,args 2>/dev/null | grep '[s]tart-wp3' | awk '{print $1}' | sort -u)\"; "
                + "if [ -z \"$pgs\" ]; then echo " + idleMsg + "; else "
                + "for pg in $pgs; do echo " + signalMsg + " $pg; "
                + "kill -INT -\"$pg\" 2>/dev/null || kill -INT \"$pg\" 2>/dev/null; done; fi";

        RootCommand.runChroot(consoleBuffer, cmd).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            binding.runbar.setBusy(false);
            CommandResult result = state.result();
            if (result != null && result.isSuccess()) {
                consoleBuffer.append(getString(R.string.nh_wp3_stopped_note));
                if (wp3Monitor != null) wp3Monitor.refresh();
                scheduleProbeRetry();
            } else if (result != null) {
                binding.runbar.setRunEnabled(true);
                binding.runbar.setStatus(TechStatus.ERROR);
                consoleBuffer.append(result.describeFailure());
            }
        });
    }

    // ---- probes ----

    private void probeAll() {
        if (wp3Monitor != null) wp3Monitor.refresh();
        probeInstalled();
        loadSettings();
        probeApMode();
        checkIptables();
    }

    /** Packages present in the chroot, or the standalone wifipumpkin3 app. */
    private void probeInstalled() {
        RootCommand.runChroot("[[ -f /usr/bin/wifipumpkin3 && -f /usr/bin/dnschef ]] && echo 1 || echo 0")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    boolean installed = result != null && result.isSuccess()
                            && result.stdout.trim().equals("1");
                    if (!installed) installed = hasStandaloneWp3App();
                    wp3Installed = installed;
                    if (binding == null) return;
                    if (installed) {
                        refreshTemplates();
                    } else {
                        setTemplatesAdapter(new String[]{NONE_TEMPLATE});
                        showSetupDialog();
                    }
                });
    }

    private boolean hasStandaloneWp3App() {
        try {
            requireActivity().getPackageManager().getPackageInfo("com.offsec.wifipumpkin3", 0);
            return true;
        } catch (PackageManager.NameNotFoundException | IllegalStateException ignore) {
            return false;
        }
    }

    /** Reads the current settings back out of start-wp3.sh, off the main thread. */
    private void loadSettings() {
        String script = NhPaths.APP_SD_FILES_PATH + "/modules/start-wp3.sh";
        String cmd = "for k in APIFACE NETIFACE SSID BSSID CHANNEL WLAN0TO1; do "
                + "grep \"^$k=\" " + shQuote(script) + " | head -n 1; done";
        RootCommand.run(cmd).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            CommandResult result = state.result();
            if (result == null) return;
            // a missing key makes the last grep exit non-zero; only a fully empty
            // read (missing file, denied su) is a real failure
            if (!result.isSuccess() && result.stdout.trim().isEmpty()) {
                consoleBuffer.append(result.describeFailure());
                return;
            }
            for (String line : result.stdout.split("\n")) applySettingLine(line.trim());
        });
    }

    private void applySettingLine(String line) {
        if (binding == null || line.isEmpty()) return;
        if (line.startsWith("APIFACE=")) binding.apInterface.setText(line.substring(8));
        else if (line.startsWith("NETIFACE=")) binding.netInterface.setText(line.substring(9));
        else if (line.startsWith("SSID=")) binding.ssid.setText(stripQuotes(line.substring(5)));
        else if (line.startsWith("BSSID=")) binding.bssid.setText(line.substring(6));
        else if (line.startsWith("CHANNEL=")) binding.channel.setText(line.substring(8));
        else if (line.startsWith("WLAN0TO1=")) binding.wlan0to1Toggle.setCheckedQuietly("1".equals(line.substring(9)));
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    /** wlan0 AP mode via the bundled iw (arm64 or armeabi), falling back to system iw. */
    private void probeApMode() {
        String iwPath;
        String abi = Build.SUPPORTED_ABIS[0];
        iwPath = abi.contains("arm64")
                ? NhPaths.APP_SCRIPTS_BIN_PATH + "/iw"
                : NhPaths.APP_SCRIPTS_BIN_PATH + "/iw-armeabi";
        File iwFile = new File(iwPath);
        if (!iwFile.exists() || !iwFile.canExecute()) {
            Log.w(TAG, "Bundled iw binary not usable, falling back to system iw");
            iwPath = "iw";
        }
        RootCommand.run("if " + shQuote(iwPath) + " list 2>/dev/null | grep -qF '* AP'; then echo 1; else echo 0; fi")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || binding == null) return;
                    CommandResult result = state.result();
                    if (result == null) return;
                    if (result.isSuccess() && result.stdout.trim().equals("1")) {
                        binding.wlan0ap.setStatus(TechStatus.ON, getString(R.string.wp3_ap_mode_supported));
                    } else if (result.isSuccess()) {
                        binding.wlan0ap.setStatus(TechStatus.OFF, getString(R.string.wp3_ap_mode_not_supported));
                    } else {
                        binding.wlan0ap.setStatus(TechStatus.ERROR);
                        consoleBuffer.append(result.describeFailure());
                    }
                });
    }

    private void checkIptables() {
        RootCommand.runChroot("iptables -V 2>/dev/null | grep iptables")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result != null && result.isSuccess()
                            && result.stdout.trim().equals("iptables v1.6.2")) {
                        showIptablesDialog();
                    }
                });
    }

    // ---- captive portal templates ----

    private void refreshTemplates() {
        RootCommand.runChroot("ls -1 /root/.config/wifipumpkin3/config/templates | sort")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || binding == null) return;
                    CommandResult result = state.result();
                    if (result == null) return;
                    if (!result.isSuccess()) {
                        if (wp3Installed) {
                            consoleBuffer.append(getString(R.string.nh_wp3_templates_failed,
                                    result.describeFailure()));
                        }
                        setTemplatesAdapter(new String[]{NONE_TEMPLATE});
                        return;
                    }
                    List<String> names = new ArrayList<>();
                    names.add(NONE_TEMPLATE);
                    for (String line : result.stdout.split("\n")) {
                        String name = line.trim();
                        if (!name.isEmpty()) names.add(name);
                    }
                    setTemplatesAdapter(names.toArray(new String[0]));
                });
    }

    private void setTemplatesAdapter(String[] items) {
        if (binding == null) return;
        binding.templates.setAdapter(
                new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, items));
    }

    private void wireTemplateSelection() {
        binding.templates.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (binding == null) return;
                String name = parent.getItemAtPosition(pos).toString();
                selectedTemplateName = name;
                if (NONE_TEMPLATE.equals(name)) {
                    binding.previewToggle.setCheckedQuietly(false);
                    binding.previewToggle.setEnabled(false);
                    binding.previewToggle.setAlpha(DISABLED_ALPHA);
                    binding.preView.setVisibility(View.GONE);
                    return;
                }
                binding.previewToggle.setEnabled(true);
                binding.previewToggle.setAlpha(1f);
                String base = NhPaths.CHROOT_PATH() + "/usr/share/wifipumpkin3/config/templates/" + name;
                String previewPath = base + "/preview.png";
                Bitmap bitmap = BitmapFactory.decodeFile(previewPath);
                if (bitmap == null) {
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_preview_unavailable));
                }
                binding.previewTemplate.setImageBitmap(bitmap);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void wirePreviewToggle() {
        binding.previewToggle.setOnCheckedChangeListener((row, checked) -> {
            if (binding == null) return;
            if (checked && NONE_TEMPLATE.equals(selectedTemplateName)) {
                binding.previewToggle.setCheckedQuietly(false);
                return;
            }
            binding.preView.setVisibility(checked ? View.VISIBLE : View.GONE);
        });
    }

    /** Installs a portal template from a zip, mirroring the legacy terminal flow. */
    private void installTemplateZip(String filePath) {
        RootCommand.runChroot("unzip -Z1 " + shQuote(filePath) + " | grep .py | awk -F'.' '{print $1}'")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result == null) return;
                    if (!result.isSuccess()) {
                        consoleBuffer.append(result.describeFailure());
                        return;
                    }
                    String filePy = result.stdout.trim();
                    if (filePy.contains("\n")) filePy = filePy.split("\n")[0].trim();
                    if (filePy.isEmpty()) {
                        consoleBuffer.append(getString(R.string.nh_wp3_zip_no_python));
                        return;
                    }
                    handOffToKaliTerminal(this, "wifipumpkin3 -x \"use misc.custom_captiveflask; install "
                            + filePy + " " + shQuote(filePath) + "; back; exit\";"
                            + "cp -r /root/.config/wifipumpkin3/config/templates/" + filePy
                            + " /usr/share/wifipumpkin3/config/templates/; exit");
                });
    }

    // ---- setup, update, dialogs ----

    private void showSetupDialog() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_wp3_setup_title)
                .setMessage(R.string.nh_wp3_setup_message)
                .setPositiveButton(R.string.nh_wp3_setup_install, (dialog, which) -> RunSetup())
                .show();
    }

    private void showIptablesDialog() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_wp3_iptables_title)
                .setMessage(R.string.nh_wp3_iptables_message)
                .setPositiveButton(R.string.nh_wp3_iptables_upgrade, (dialog, which) ->
                        handOffToKaliTerminal(this, NhPaths.makeTermTitle("Upgrading iptables")
                                + "apt-mark unhold libip* > /dev/null 2>&1 ; "
                                + "apt-mark unhold libxtables* > /dev/null 2>&1 ; "
                                + "apt-mark unhold iptables* > /dev/null 2>&1 ; "
                                + "apt install iptables -y && sleep 2 && echo 'Done!"))
                .setNegativeButton(R.string.vnc_close_button, (dialog, which) -> {
                })
                .show();
    }

    public void RunSetup() {
        handOffToKaliTerminal(this, NhPaths.makeTermTitle("Wifipumpkin3 Setup")
                + "apt update && apt install wifipumpkin3 dnschef xtables-addons-common -y; wp3; "
                + "if [ -d /sdcard/nh_files/templates ];then cd /sdcard/nh_files/templates; for file in *; do wp3 -x \"use misc.custom_captiveflask; install `echo \"${file%%.*}\"` $file; back; exit\"; done; "
                + "cp -r /root/.config/wifipumpkin3/config/templates/* /usr/share/wifipumpkin3/config/templates/; else echo 'No templates directory in /sdcard/nh_files'; fi; "
                + "update-alternatives --set iptables /usr/sbin/iptables-legacy; iptables-save | grep -v \"bpf\" > /sdcard/iptables-default; if ! grep -B1 \"# Completed\" /sdcard/iptables-default | head -n1 | grep -q \"COMMIT\"; then sed -i '/^# Completed/i COMMIT' /sdcard/iptables-default; fi; exit");
    }

    public void RunUpdate() {
        handOffToKaliTerminal(this, NhPaths.makeTermTitle("Wifipumpkin3 Update")
                + "apt update && apt install wifipumpkin3 dnschef xtables-addons-common -y; "
                + "if [ -d /sdcard/nh_files/templates ];then cd /sdcard/nh_files/templates; for file in *; do wp3 -x \"use misc.custom_captiveflask; install `echo \"${file%%.*}\"` $file; back; exit\"; done; "
                + "cp -r /root/.config/wifipumpkin3/config/templates/* /usr/share/wifipumpkin3/config/templates/; else echo 'No templates directory in /sdcard/nh_files'; fi; "
                + "update-alternatives --set iptables /usr/sbin/iptables-legacy; iptables-save | grep -v \"bpf\" > /sdcard/iptables-default;  if ! grep -B1 \"# Completed\" /sdcard/iptables-default | head -n1 | grep -q \"COMMIT\"; then sed -i '/^# Completed/i COMMIT' /sdcard/iptables-default; fi; exit");
    }

    // ---- terminal handoff ----

    /** Routes a command to the external Kali terminal (legacy run_cmd path). */
    private static void handOffToKaliTerminal(Fragment fragment, String cmd) {
        Activity activity = fragment.getActivity();
        if (activity == null) return;
        try {
            activity.startActivity(Bridge.createExecuteIntent(
                    "/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd));
        } catch (Exception e) {
            Log.e(TAG, "Could not launch the Kali terminal", e);
            NhPaths.showMessage(activity, activity.getString(R.string.nh_wp3_terminal_missing));
        }
    }

    private static String textOf(EditText field) {
        return field.getText().toString();
    }

    /**
     * hostapd-wpe editor. Read and the regex save both run through RootCommand;
     * the save writes via a quoted heredoc like the legacy ShellExecuter path.
     */
    public static class HostapdFragmentWPE extends Fragment {
        @Nullable
        private ManaHostapdWpeBinding binding;
        @Nullable
        private String configSource;    // last loaded text; null until read

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                 @Nullable Bundle savedInstanceState) {
            binding = ManaHostapdWpeBinding.inflate(inflater, container, false);
            return binding.getRoot();
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            final String configFilePath = NhPaths.APP_SD_FILES_PATH + "/configs/hostapd-wpe.conf";
            loadOptions(configFilePath);
            binding.wpeGenerateCerts.setOnClickListener(v ->
                    handOffToKaliTerminal(this, GENERATE_CERTS_CMD));
            binding.wpeUpdateButton.setOnClickListener(v -> saveConfig(configFilePath));
        }

        @Override
        public void onDestroyView() {
            binding = null;
            super.onDestroyView();
        }

        private void loadOptions(String path) {
            RootCommand.run("cat " + shQuote(path)).observe(getViewLifecycleOwner(), state -> {
                if (state.isRunning() || binding == null) return;
                CommandResult result = state.result();
                if (result == null) return;
                if (!result.isSuccess()) {
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_read_failed));
                    Log.e(TAG, "Failed to read hostapd-wpe configuration: " + path);
                    return;
                }
                configSource = result.stdout;
                binding.wpeIfc.setText(configValue(result.stdout, "interface"));
                binding.wpeBssid.setText(configValue(result.stdout, "bssid"));
                binding.wpeSsid.setText(configValue(result.stdout, "ssid"));
                binding.wpeChannel.setText(configValue(result.stdout, "channel"));
                binding.wpePrivateKey.setText(configValue(result.stdout, "private_key_passwd"));
            });
        }

        private void saveConfig(String path) {
            ManaHostapdWpeBinding b = binding;
            String source = configSource;
            if (b == null || source == null) {
                NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_read_failed));
                return;
            }
            source = updateConfig(source, "interface", textOf(b.wpeIfc));
            source = updateConfig(source, "bssid", textOf(b.wpeBssid));
            source = updateConfig(source, "ssid", textOf(b.wpeSsid));
            source = updateConfig(source, "channel", textOf(b.wpeChannel));
            source = updateConfig(source, "private_key_passwd", textOf(b.wpePrivateKey));
            final String updated = source;
            RootCommand.run(writeHeredoc(path, updated)).observe(getViewLifecycleOwner(), state -> {
                if (state.isRunning() || binding == null) return;
                CommandResult result = state.result();
                if (result == null) return;
                if (result.isSuccess()) {
                    configSource = updated;
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_source_updated));
                } else {
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_source_not_updated));
                    Log.e(TAG, "Failed to save hostapd-wpe configuration: " + path
                            + " " + result.describeFailure());
                }
            });
        }
    }

    /** Reads one "key=value" line out of a config file body. */
    private static String configValue(String text, String key) {
        Matcher matcher = Pattern.compile("^" + key + "=(.*)$", Pattern.MULTILINE).matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    /** Replaces (not inserts) one "key=value" line, quoting the replacement. */
    private static String updateConfig(String source, String key, String value) {
        return source.replaceAll("(?m)^" + key + "=(.*)$",
                Matcher.quoteReplacement(key + "=" + value));
    }

    /** Root-side file write with a quoted heredoc, like the legacy SaveFileContents. */
    private static String writeHeredoc(String path, String contents) {
        return "cat > " + shQuote(path) + " <<'" + HEREDOC_MARK + "'\n" + contents + "\n" + HEREDOC_MARK;
    }

    /**
     * Shared body for the raw config editors: description line, monospace
     * editor, save through RootCommand. Read failures surface as a message,
     * never as a silent empty editor.
     */
    private abstract static class SourceEditorFragment extends Fragment {
        @Nullable
        protected SourceShortBinding binding;

        protected abstract int descriptionRes();

        protected abstract String configPath();

        @Nullable
        @Override
        public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                                 @Nullable Bundle savedInstanceState) {
            binding = SourceShortBinding.inflate(inflater, container, false);
            return binding.getRoot();
        }

        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            binding.description.setText(descriptionRes());
            loadSource();
            binding.update.setOnClickListener(v -> saveSource());
        }

        @Override
        public void onDestroyView() {
            binding = null;
            super.onDestroyView();
        }

        private void loadSource() {
            RootCommand.run("cat " + shQuote(configPath())).observe(getViewLifecycleOwner(), state -> {
                if (state.isRunning() || binding == null) return;
                CommandResult result = state.result();
                if (result == null) return;
                if (result.isSuccess()) {
                    binding.source.setText(result.stdout);
                } else {
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_read_failed));
                    Log.e(TAG, "Failed to read " + configPath());
                }
            });
        }

        private void saveSource() {
            SourceShortBinding b = binding;
            if (b == null) return;
            final String contents = b.source.getText().toString();
            RootCommand.run(writeHeredoc(configPath(), contents))
                    .observe(getViewLifecycleOwner(), state -> {
                        if (state.isRunning() || binding == null) return;
                        CommandResult result = state.result();
                        if (result == null) return;
                        if (result.isSuccess()) {
                            NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_source_updated));
                        } else {
                            NhPaths.showMessage(requireContext(), getString(R.string.nh_wp3_source_not_updated));
                            Log.e(TAG, "Failed to save " + configPath() + " " + result.describeFailure());
                        }
                    });
        }
    }

    public static class DhcpdFragment extends SourceEditorFragment {
        @Override
        protected int descriptionRes() {
            return R.string.mana_dhcpd;
        }

        @Override
        protected String configPath() {
            return NhPaths.CHROOT_PATH() + "/etc/dhcp/dhcpd.conf";
        }
    }

    public static class DnsspoofFragment extends SourceEditorFragment {
        @Override
        protected int descriptionRes() {
            return R.string.mana_dnsspoof;
        }

        @Override
        protected String configPath() {
            return NhPaths.CHROOT_PATH() + "/etc/mana-toolkit/dnsspoof.conf";
        }
    }
}
