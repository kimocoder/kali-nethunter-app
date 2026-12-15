package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechListDialogs;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.KexInfoDialogBinding;
import com.offsec.nethunter.databinding.VncSetupBinding;
import com.offsec.nethunter.utils.NhPaths;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.MenuProvider;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * KeX (VNC) manager. Screen state comes from real probes: the server row and
 * the Start/Stop label follow a ServiceProbe.Monitor on Xtigervnc, the audio
 * row follows pulseaudio, and every root write goes through RootCommand with
 * its output in the console — never a success toast on a failed command.
 */
public class VNCFragment extends Fragment {

    private static final String TAG = "VNCFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    private static final String DEFAULT_RESOLUTION = "1080x1920:300ppi";
    private static final int MIN_UID = 9000;
    private static final int MAX_UID = 9999;
    private static final String KEX_CLIENT_PACKAGE = "com.offsec.nethunter.kex";
    private static final long REPROBE_DELAY_MS = 8000L;

    // vncserver sessions as "user :N" lines from the chroot process table
    private static final String SESSIONS_COMMAND =
            "ps -ef | grep [X]tigervnc | awk '{d=\"?\"; for(i=8;i<=NF;i++) if($i ~ /^:[0-9]+$/) d=$i; print $1, d}'";

    private VncSetupBinding binding;
    private CommandConsoleBuffer consoleBuffer;
    private ServiceProbe.Monitor kexMonitor;
    private ServiceProbe.Monitor audioMonitor;
    private SharedPreferences prefs;
    private Handler mainHandler;

    // Real state, only ever written by the probes — never read back from a view
    private boolean serverRunning;
    private boolean audioRunning;
    private boolean startInFlight;
    private boolean bootWriteInFlight;
    private boolean sessionsProbeInFlight;

    private boolean iswatch;
    private boolean showingAdvanced;
    private String selectedUser = "root";
    private String selectedDisplay = "1";
    private String selectedRes = DEFAULT_RESOLUTION;
    private String selectedDisp;
    private String selectedPpi;
    private String selectedVncRes = "Auto";
    private String selectedVncResCmd = "";
    private String deviceRes;

    /** Callback for the libgcc_s.so.1 probe; null path means "not found, say so". */
    private interface LibgccResolution {
        void onResolved(@Nullable String chrootRelativePath);
    }

    public VNCFragment() {
        // Required empty public constructor
    }

    public static VNCFragment newInstance(int sectionNumber) {
        VNCFragment fragment = new VNCFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.kex_menu, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                if (item.getItemId() == R.id.action_info) {
                    Context context = getContext();
                    if (context != null) {
                        KexInfoDialogBinding dialogBinding =
                                KexInfoDialogBinding.inflate(LayoutInflater.from(context));
                        AlertDialog dialog = new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                                .setView(dialogBinding.getRoot())
                                .create();
                        dialogBinding.dialogCloseButton.setOnClickListener(v -> dialog.dismiss());
                        dialog.show();
                    }
                    return true;
                }
                return false;
            }
        }, this, Lifecycle.State.RESUMED);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        RootCommand.init(requireContext());
        prefs = requireContext().getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        iswatch = prefs.getBoolean("running_on_wearos", false);
        binding = VncSetupBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        consoleBuffer = new CommandConsoleBuffer();
        mainHandler = new Handler(Looper.getMainLooper());
        // rotation can leave in-flight flags set; a fresh view starts clean
        startInFlight = false;
        bootWriteInFlight = false;
        sessionsProbeInFlight = false;

        binding.console.attachTo(consoleBuffer);
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines -> {
            if (binding == null) return;
            boolean empty = lines == null || lines.isEmpty();
            binding.console.setVisibility(empty ? View.INVISIBLE : View.VISIBLE);
            binding.consoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        });
        // Seed the swap now: live() only fires on CHANGE, so a screen that
        // opens on an empty buffer would otherwise show a blank console box
        // instead of the empty state (the console-void defect).
        boolean seededEmpty = consoleBuffer.currentLines().isEmpty();
        binding.console.setVisibility(seededEmpty ? View.INVISIBLE : View.VISIBLE);
        binding.consoleEmpty.setVisibility(seededEmpty ? View.VISIBLE : View.GONE);
        if (iswatch) {
            // round screen: let the console wrap at its capped watch height
            ViewGroup.LayoutParams area = binding.consoleArea.getLayoutParams();
            area.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            binding.consoleArea.setLayoutParams(area);
            binding.console.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
            binding.console.setMaxHeight(getResources().getDimensionPixelSize(R.dimen.nh_ui_console_watch_max_height));
        }

        // Screen size, largest side first, for the Auto vnc-resolution entry
        int[] size = getScreenSizeCompat(requireContext());
        int screenWidth = size[0];
        int screenHeight = size[1];
        String xwidth = Integer.toString(Math.max(screenWidth, screenHeight));
        String xheight = Integer.toString(Math.min(screenWidth, screenHeight));
        deviceRes = xwidth + "x" + xheight;

        wireStatusCard();
        wireServerForm();
        wireAdvancedSection();
        wireRunBar();

        if (prefs.getBoolean("confirm_res", false)) {
            confirmDialog();
        }

        // Real state first probe
        kexMonitor = ServiceProbe.monitor("Xtigervnc");
        kexMonitor.live().observe(getViewLifecycleOwner(), this::renderKexStatus);
        audioMonitor = ServiceProbe.monitor("pulseaudio");
        audioMonitor.live().observe(getViewLifecycleOwner(), this::renderAudioStatus);
        kexMonitor.refresh();
        audioMonitor.refresh();

        loadUsers();
        loadResolutions();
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

    // ---- wiring -------------------------------------------------------------

    private void wireStatusCard() {
        binding.refreshKeX.setOnClickListener(v -> {
            consoleBuffer.append(getString(R.string.nh_kex_refreshing));
            kexMonitor.refresh();
            audioMonitor.refresh();
            loadUsers();
        });
    }

    private void wireServerForm() {
        binding.user.setOnItemClickListener((parent, itemView, position, id) -> {
            selectedUser = String.valueOf(parent.getItemAtPosition(position));
            prefs.edit().putString("user", selectedUser).apply();
        });

        List<String> displays = new ArrayList<>();
        for (int i = 1; i <= 10; i++) displays.add(String.valueOf(i));
        ArrayAdapter<String> displayAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, displays);
        binding.display.setAdapter(displayAdapter);
        binding.display.setOnItemClickListener((parent, itemView, position, id) -> {
            selectedDisplay = String.valueOf(parent.getItemAtPosition(position));
            prefs.edit().putInt("display", position).apply();
        });
        int savedDisplay = Math.min(Math.max(prefs.getInt("display", 0), 0), displays.size() - 1);
        selectedDisplay = displays.get(savedDisplay);
        binding.display.setText(selectedDisplay, false);

        binding.rowLocalhost.setCheckedQuietly(prefs.getBoolean("localhost", true));
        binding.rowLocalhost.setOnCheckedChangeListener((row, checked) ->
                prefs.edit().putBoolean("localhost", checked).apply());

        binding.rowBoot.setOnCheckedChangeListener((row, checked) -> {
            if (checked) writeBootScript();
            else removeBootScript();
        });
        probeBootScript();

        boolean delay = prefs.getBoolean("delay", false);
        binding.rowDelay.setCheckedQuietly(delay);
        binding.delayTime.setText(String.valueOf(prefs.getInt("delaysec", 20)));
        binding.delayTime.setEnabled(delay);
        binding.rowDelay.setOnCheckedChangeListener((row, checked) -> {
            prefs.edit().putBoolean("delay", checked).apply();
            if (binding != null) binding.delayTime.setEnabled(checked);
        });

        binding.setupButton.setOnClickListener(v -> setupServer());
        binding.audioButton.setOnClickListener(v -> onAudioTapped());
    }

    private void wireAdvancedSection() {
        showingAdvanced = prefs.getBoolean("advanced_visible", false);
        binding.advancedSection.setVisibility(showingAdvanced ? View.VISIBLE : View.GONE);
        binding.advancedButton.setText(showingAdvanced
                ? R.string.vnc_hide_advanced_settings : R.string.vnc_show_advanced_settings);
        if (iswatch) {
            // desktop-only configuration; the watch keeps the core controls
            binding.advancedSection.setVisibility(View.GONE);
            binding.advancedButton.setVisibility(View.GONE);
        }
        binding.advancedButton.setOnClickListener(v -> {
            showingAdvanced = !showingAdvanced;
            prefs.edit().putBoolean("advanced_visible", showingAdvanced).apply();
            binding.advancedSection.setVisibility(showingAdvanced ? View.VISIBLE : View.GONE);
            binding.advancedButton.setText(showingAdvanced
                    ? R.string.vnc_hide_advanced_settings2 : R.string.vnc_show_advanced_settings);
        });

        binding.vncresolution.setOnItemClickListener((parent, itemView, position, id) -> {
            applyVncSelection(String.valueOf(parent.getItemAtPosition(position)));
            prefs.edit().putInt("last_kex_res", position).apply();
        });
        binding.addVncResButton.setOnClickListener(v -> addVncResolutionDialog());
        binding.delVncResButton.setOnClickListener(v -> deleteVncResolution());

        binding.rowImmersion.setOnCheckedChangeListener((row, checked) ->
                RootCommand.run(10, null, checked
                        ? "settings put global policy_control immersive.full=*"
                        : "settings put global policy_control null"));
        probeImmersion();

        binding.addUserButton.setOnClickListener(v -> addUser());
        binding.delUserButton.setOnClickListener(v -> deleteUser());

        binding.resolution.setOnItemClickListener((parent, itemView, position, id) ->
                applyHdmiSelection(String.valueOf(parent.getItemAtPosition(position))));
        binding.applyResButton.setOnClickListener(v -> applyResolution());
        binding.resetHdmiButton.setOnClickListener(v -> resetHdmi());
        binding.addResButton.setOnClickListener(v -> addHdmiResolutionDialog());
        binding.delResButton.setOnClickListener(v -> deleteHdmiResolution());

        View.OnClickListener hdmiBackupRestore = v ->
                backupRestoreResolutions(hdmiResFile(), NhPaths.SD_PATH + "/hdmi-resolutions");
        binding.backupResButton.setOnClickListener(hdmiBackupRestore);
        binding.restoreResButton.setOnClickListener(hdmiBackupRestore);
        View.OnClickListener vncBackupRestore = v ->
                backupRestoreResolutions(vncResFile(), NhPaths.SD_PATH + "/vnc-resolutions");
        binding.backupVncResButton.setOnClickListener(vncBackupRestore);
        binding.restoreVncResButton.setOnClickListener(vncBackupRestore);
    }

    private void wireRunBar() {
        binding.runbar.setOnRunListener(() -> {
            if (binding == null) return;
            if (serverRunning) stopServer();
            else startServer();
        });
        binding.runbar.setSecondaryListener(this::openKexClient);
    }

    // ---- probe-driven state -------------------------------------------------

    private void renderKexStatus(ServiceStatus status) {
        serverRunning = status == ServiceStatus.ON;
        if (binding == null) return;
        switch (status) {
            case ON:
                binding.statusKeX.setStatus(TechStatus.RUNNING);
                binding.runbar.setStatus(TechStatus.RUNNING);
                binding.runbar.setRunLabel(R.string.vnc_stop_server_button);
                break;
            case OFF:
                binding.statusKeX.setStatus(TechStatus.OFF, getString(R.string.vnc_stopped));
                binding.runbar.setStatus(TechStatus.OFF, getString(R.string.nh_kex_runbar_stopped));
                binding.runbar.setRunLabel(R.string.vnc_start_server_button);
                clearSessions();
                break;
            case ERROR:
                binding.statusKeX.setStatus(TechStatus.ERROR);
                binding.runbar.setStatus(TechStatus.ERROR);
                binding.runbar.setRunLabel(R.string.vnc_start_server_button);
                break;
            case UNKNOWN:
            default:
                binding.statusKeX.setStatus(TechStatus.UNKNOWN);
                binding.runbar.setRunLabel(R.string.vnc_start_server_button);
                break;
        }
        binding.runbar.setBusy(false);
        if (serverRunning) probeSessions();
    }

    private void renderAudioStatus(ServiceStatus status) {
        audioRunning = status == ServiceStatus.ON;
        if (binding == null) return;
        binding.statusAudio.setStatus(status == ServiceStatus.ON ? TechStatus.ON
                : status == ServiceStatus.ERROR ? TechStatus.ERROR : TechStatus.OFF);
        binding.audioButton.setText(audioRunning ? R.string.vnc_disable_audio : R.string.vnc_enable_audio);
    }

    private void probeSessions() {
        if (sessionsProbeInFlight || !serverRunning || binding == null) return;
        sessionsProbeInFlight = true;
        RootCommand.run(20, consoleBuffer, bootkali(SESSIONS_COMMAND))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    sessionsProbeInFlight = false;
                    if (binding == null) return;
                    if (state instanceof CommandState.Succeeded) {
                        renderSessions(state.result().stdout);
                    } else if (state instanceof CommandState.Failed) {
                        binding.statusUser.setStatus(TechStatus.ERROR);
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    }
                });
    }

    private void renderSessions(String stdout) {
        List<String> users = new ArrayList<>();
        binding.sessionList.removeAllViews();
        int pad = getResources().getDimensionPixelSize(R.dimen.system_space_xs);
        for (String line : stdout.split("\n")) {
            String[] parts = line.trim().split("\\s+");
            if (parts.length != 2 || !parts[1].matches(":\\d+")) continue;
            MaterialTextView row = new MaterialTextView(requireContext());
            TextViewCompat.setTextAppearance(row, R.style.Tech_Text_Mono);
            row.setText(getString(R.string.nh_kex_session_row, parts[0], parts[1]));
            row.setPadding(0, pad, 0, pad);
            binding.sessionList.addView(row);
            if (!users.contains(parts[0])) users.add(parts[0]);
        }
        boolean any = !users.isEmpty();
        binding.sessionsEmpty.setVisibility(any ? View.GONE : View.VISIBLE);
        if (any) {
            String joined = TextUtils.join(", ", users);
            binding.statusUser.setStatus(TechStatus.RUNNING, joined);
            binding.runbar.setStatus(TechStatus.RUNNING,
                    getString(R.string.nh_kex_runbar_running, joined));
        } else {
            binding.statusUser.setStatus(TechStatus.OFF, getString(R.string.vnc_kexuser_none));
        }
    }

    private void clearSessions() {
        if (binding == null) return;
        binding.sessionList.removeAllViews();
        binding.sessionsEmpty.setVisibility(View.VISIBLE);
        binding.statusUser.setStatus(TechStatus.OFF, getString(R.string.vnc_kexuser_none));
    }

    // ---- async loaders ------------------------------------------------------

    private void loadUsers() {
        String busybox = busyboxPath();
        String passwd = NhPaths.CHROOT_PATH() + "/etc/passwd";
        String command = "echo root && " + busybox + " awk -F':' -v \"min=" + MIN_UID
                + "\" -v \"max=" + MAX_UID + "\" "
                + "'{ if ( ( $3 >= min && $3 <= max ) || ( $3 >= 100000 && $3 <= 101000 ) ) print $0}' "
                + passwd + " | " + busybox + " cut -d: -f1";
        RootCommand.run(20, null, command).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (binding == null) return;
            if (state instanceof CommandState.Failed) {
                consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                        state.result().describeFailure()));
                return;
            }
            List<String> users = nonEmptyLines(state.result().stdout);
            Collections.sort(users);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                    android.R.layout.simple_list_item_1, users);
            binding.user.setAdapter(adapter);
            String saved = prefs.getString("user", "root");
            selectedUser = users.contains(saved) ? saved
                    : users.contains("root") ? "root" : selectedUser;
            binding.user.setText(selectedUser, false);
        });
    }

    private void loadResolutions() {
        RootCommand.run(15, null, "cat " + hdmiResFile()).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (binding == null) return;
            if (state instanceof CommandState.Failed) {
                consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                        state.result().describeFailure()));
                return;
            }
            populateHdmiResolutions(state.result().stdout);
        });
        // First run seeds the vnc list with Auto plus this device's size
        RootCommand.run(15, null,
                "if [ -f " + vncResFile() + " ] && [ ! -s " + vncResFile() + " ]; then "
                        + "printf 'Auto\\n%s\\n' " + deviceRes + " > " + vncResFile() + "; fi; cat " + vncResFile())
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                        return;
                    }
                    populateVncResolutions(state.result().stdout);
                });
    }

    private void populateHdmiResolutions(String fileContents) {
        List<String> entries = nonEmptyLines(fileContents);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, entries);
        binding.resolution.setAdapter(adapter);
        String current = entries.contains(selectedRes) ? selectedRes
                : entries.isEmpty() ? DEFAULT_RESOLUTION : entries.get(0);
        applyHdmiSelection(current);
        binding.resolution.setText(current, false);
    }

    private void populateVncResolutions(String fileContents) {
        List<String> entries = nonEmptyLines(fileContents);
        if (!entries.contains("Auto")) entries.add(0, "Auto");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, entries);
        binding.vncresolution.setAdapter(adapter);
        String saved = prefs.getString("last_kex_res_string", "");
        String current = entries.contains(saved) ? saved : entries.get(0);
        applyVncSelection(current);
        binding.vncresolution.setText(current, false);
    }

    private void applyHdmiSelection(String entry) {
        selectedRes = entry;
        int split = entry.indexOf(':');
        selectedDisp = split > 0 ? entry.substring(0, split) : entry;
        selectedPpi = split > 0 ? entry.substring(split + 1).replace("ppi", "") : "";
    }

    private void applyVncSelection(String entry) {
        selectedVncRes = entry;
        selectedVncResCmd = "Auto".equals(entry) || entry.isEmpty() ? "" : "-geometry " + entry + " ";
        prefs.edit().putString("last_kex_res_string", entry).apply();
    }

    private void probeBootScript() {
        RootCommand.run(10, null, "test -f " + bootScriptPath()
                + " && grep -q vncserver " + bootScriptPath() + " && echo 1 || echo 0")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    boolean on = state instanceof CommandState.Succeeded
                            && "1".equals(state.result().stdout.trim());
                    binding.rowBoot.setCheckedQuietly(on);
                });
    }

    private void probeImmersion() {
        RootCommand.run(10, null, "settings get global policy_control")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    String value = state instanceof CommandState.Succeeded
                            ? state.result().stdout.trim() : "";
                    binding.rowImmersion.setCheckedQuietly(
                            !value.isEmpty() && !"null".equals(value));
                });
    }

    /**
     * LD_PRELOAD path for vncserver (issue #373). Legacy globbed
     * {@code ls $CHROOT/usr/lib | grep linux-gnu | head -n1} and blindly used
     * /usr/lib/&lt;triplet&gt;/libgcc_s.so.1: on multiarch chroots that picks an
     * arbitrary triplet, on merged-usr layouts none at all. Instead enumerate
     * every candidate location in ONE root probe and keep the first that
     * actually exists — usr/lib/&lt;triplet&gt;/ and lib/&lt;triplet&gt;/ (multiarch,
     * merged and non-merged layouts), then usr/lib/ and lib/ (single-arch
     * installs). The echo is chroot-relative so it drops straight into the
     * LD_PRELOAD the chroot-side command sees; no hit is an honest error, not
     * a silently broken preload.
     */
    private void resolveLibgcc(LibgccResolution onResolved) {
        String chroot = NhPaths.CHROOT_PATH();
        String probe = "for f in " + chroot + "/usr/lib/*/libgcc_s.so.1 " + chroot + "/lib/*/libgcc_s.so.1 "
                + chroot + "/usr/lib/libgcc_s.so.1 " + chroot + "/lib/libgcc_s.so.1; do "
                + "if [ -f \"$f\" ]; then printf '/%s\\n' \"${f#" + chroot + "/}\"; exit 0; fi; done; exit 1";
        RootCommand.run(15, null, probe).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            String path = null;
            if (state instanceof CommandState.Succeeded) {
                String out = state.result().stdout.trim();
                if (!out.isEmpty() && out.indexOf('\n') < 0) path = out;
            } else if (state instanceof CommandState.Failed) {
                if (binding != null) {
                    consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                            state.result().describeFailure()));
                }
            }
            onResolved.onResolved(path);
        });
    }

    // ---- server start/stop --------------------------------------------------

    private void startServer() {
        if (serverRunning) {
            consoleBuffer.append(getString(R.string.nh_kex_already_running));
            return;
        }
        if (startInFlight) return;
        startInFlight = true;
        binding.runbar.setBusy(true);
        String passwdPath = "root".equals(selectedUser)
                ? NhPaths.CHROOT_PATH() + "/root/.vnc/passwd"
                : NhPaths.CHROOT_PATH() + "/home/" + selectedUser + "/.vnc/passwd";
        RootCommand.run(10, null, "cat " + passwdPath).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (binding == null) return;
            CommandResult result = state.result();
            boolean hasPassword = result != null && !result.stdout.trim().isEmpty();
            if (state instanceof CommandState.Failed) {
                consoleBuffer.append(getString(R.string.nh_kex_cmd_failed, result.describeFailure()));
            }
            if (!hasPassword) {
                failStart(getString(R.string.nh_kex_setup_first));
                return;
            }
            resolveLibgcc(path -> {
                if (path == null) {
                    failStart(getString(R.string.nh_kex_libgcc_missing));
                    return;
                }
                launchServer(path);
            });
        });
    }

    private void failStart(String message) {
        consoleBuffer.append(message);
        startInFlight = false;
        if (binding == null) return;
        binding.runbar.setBusy(false);
        binding.runbar.setStatus(TechStatus.ERROR);
    }

    private void launchServer(String libgcc) {
        consoleBuffer.append(getString(R.string.nh_kex_libgcc_resolved, libgcc));
        // dbus first; the desktop session wants it
        RootCommand.runDetached(30, consoleBuffer, bootkali("service dbus start"))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    }
                    issueStartCommand(libgcc);
                });
    }

    private void issueStartCommand(String libgcc) {
        if (binding == null) return;
        String delayCmd = "";
        if (binding.rowDelay.isChecked()) {
            Integer seconds = parsePositive(binding.delayTime.getText().toString());
            if (seconds != null && seconds > 0) {
                prefs.edit().putInt("delaysec", seconds).apply();
                delayCmd = "echo \"Sleeping for " + seconds
                        + " seconds to avoid soft reboot\" && sleep " + seconds + ";";
            }
        }
        String localhost = binding.rowLocalhost.isChecked() ? "-localhost yes " : "-localhost no ";
        String geometry = iswatch ? "-geometry 800x800 " : selectedVncResCmd;
        // Every form factor launches; the round screen only forces its geometry
        // (legacy nested this launch inside `if (iswatch)`, so root users on
        // phones never started the server at all).
        String userEnv = "root".equals(selectedUser)
                ? "HOME=/root;USER=root;sudo -u root "
                : "HOME=/home/" + selectedUser + ";USER=" + selectedUser + ";sudo -u " + selectedUser + " ";
        run_cmd("echo -ne \"\\033]0;Starting Server\\007\" && clear;" + delayCmd + userEnv
                + "LD_PRELOAD=" + libgcc + " nohup vncserver :" + selectedDisplay + " " + localhost
                + "-name \"NetHunter KeX\" " + geometry
                + " >/dev/null 2>&1 </dev/null;echo \"Server started! Closing terminal..\" && sleep 2 && exit");
        consoleBuffer.append(getString(R.string.nh_kex_starting));
        startInFlight = false;
        binding.runbar.setBusy(false);
        scheduleReprobe();
    }

    private void stopServer() {
        if (!serverRunning) {
            consoleBuffer.append(getString(R.string.nh_kex_no_session));
            return;
        }
        consoleBuffer.append(getString(R.string.nh_kex_stopping, selectedDisplay, selectedUser));
        binding.runbar.setBusy(true);
        RootCommand.run(60, consoleBuffer,
                bootkali("sudo -u " + selectedUser + " vncserver -kill :" + selectedDisplay))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    binding.runbar.setBusy(false);
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    }
                    dbusDialog();
                    scheduleReprobe();
                });
    }

    // ---- boot script (init.d 99kex) ----------------------------------------

    private void writeBootScript() {
        if (bootWriteInFlight) return;
        bootWriteInFlight = true;
        RootCommand.run(10, null, "cat " + NhPaths.CHROOT_PATH() + "/root/.vnc/passwd")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) {
                        bootWriteInFlight = false;
                        return;
                    }
                    CommandResult result = state.result();
                    boolean hasPassword = result != null && !result.stdout.trim().isEmpty();
                    if (!hasPassword) {
                        bootWriteInFlight = false;
                        binding.rowBoot.setCheckedQuietly(false);
                        consoleBuffer.append(getString(R.string.nh_kex_setup_first));
                        return;
                    }
                    resolveLibgcc(path -> {
                        bootWriteInFlight = false;
                        if (binding == null) return;
                        if (path == null) {
                            binding.rowBoot.setCheckedQuietly(false);
                            consoleBuffer.append(getString(R.string.nh_kex_libgcc_missing));
                            return;
                        }
                        String localhost = binding.rowLocalhost.isChecked()
                                ? "-localhost yes " : "-localhost no ";
                        String contents = "#!/system/bin/sh\n\n"
                                + "# KeX libgcc path: " + path + "\n"
                                + "# Commands to run at boot:\n"
                                + "HOME=/root\nUSER=root\n"
                                + "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd LD_PRELOAD=" + path
                                + " vncserver :1 " + localhost + selectedVncResCmd + "'";
                        RootCommand.run(20, consoleBuffer,
                                "cat > " + bootScriptPath() + " <<s0133717hur75\n" + contents + "\ns0133717hur75\n",
                                "chmod 700 " + bootScriptPath())
                                .observe(getViewLifecycleOwner(), writeState -> {
                                    if (writeState.isRunning()) return;
                                    if (binding == null) return;
                                    if (writeState instanceof CommandState.Failed) {
                                        binding.rowBoot.setCheckedQuietly(false);
                                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                                writeState.result().describeFailure()));
                                    } else {
                                        consoleBuffer.append(getString(R.string.nh_kex_boot_written,
                                                bootScriptPath()));
                                    }
                                });
                    });
                });
    }

    private void removeBootScript() {
        RootCommand.run(10, consoleBuffer, "rm -f " + bootScriptPath())
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    } else {
                        consoleBuffer.append(getString(R.string.nh_kex_boot_removed));
                    }
                });
    }

    // ---- setup / audio -------------------------------------------------------

    private void setupServer() {
        RootCommand.run(60, consoleBuffer, bootkali("dpkg -l | grep kali-desktop || true"))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                        return;
                    }
                    if (state.result().stdout.trim().isEmpty()) {
                        desktopDialog();
                        return;
                    }
                    if (iswatch) {
                        run_cmd("echo -ne \"\\033]0;KeX Setup\\007\" && clear; "
                                + "[ -d /root/.config ] || mkdir /root/.config; "
                                + "[ -d /root/.vnc ] || mkdir -p /root/.vnc; "
                                + "[ -f /root/.vnc/xstartup ] || cp /sdcard/nh_files/configs/xstartup /root/.vnc/; "
                                + "echo 'Setting root:123456 KeX credentials..' && sleep 2 && "
                                + "echo \"123456\\n123456\\n\\n\" | vncpasswd >/dev/null 2>&1; "
                                + "chmod +x ~/.vnc/xstartup; echo 'Done! Exiting..' && sleep 2 && exit");
                    } else {
                        run_cmd("echo -ne \"\\033]0;Setting up Server\\007\" && clear; "
                                + "echo $'\\n'\"Please enter your new VNC server password\"$'\\n' && "
                                + "if [ \"" + selectedUser + "\" == \"root\" ]; then "
                                + "  if [ ! -d /root/.config/tigervnc ]; then mkdir -p -m 0777 /root/.config/tigervnc; fi; "
                                + "  sudo -u root vncpasswd; "
                                + "  if [ ! -f ~/.vnc/passwd ]; then cp -rf ~/.config/tigervnc/passwd ~/.vnc/; fi; "
                                + "else "
                                + "  user_uid=$(id -u " + selectedUser + "); "
                                + "  if [ \"$user_uid\" -eq 100000 ] || [ \"$user_uid\" -eq 9000 ]; then "
                                + "    if [ ! -d /home/" + selectedUser + "/.config/tigervnc ]; then "
                                + "mkdir -p -m 0777 /home/" + selectedUser + "/.config/tigervnc; fi; "
                                + "    sudo -u " + selectedUser + " vncpasswd; "
                                + "    if [ ! -f /home/" + selectedUser + "/.vnc/passwd ]; then "
                                + "cp -rf /home/" + selectedUser + "/.config/tigervnc/passwd /home/" + selectedUser + "/.vnc/; fi; "
                                + "  fi; "
                                + "fi && chmod +x ~/.vnc/xstartup && sleep 2 && exit");
                    }
                });
    }

    private void onAudioTapped() {
        RootCommand.run(10, null, "test -f " + NhPaths.CHROOT_PATH() + "/usr/bin/audio && echo 1 || echo 0")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    boolean present = state instanceof CommandState.Succeeded
                            && "1".equals(state.result().stdout.trim());
                    if (!present) {
                        consoleBuffer.append(getString(R.string.nh_kex_audio_installing));
                        run_cmd("echo -ne \"\\033]0;Kali NetHunter Utils\\007\" && clear;"
                                + "apt update && apt install nethunter-utils;sleep 2 && exit");
                        return;
                    }
                    if ("root".equals(selectedUser)) {
                        toggleAudio();
                        return;
                    }
                    RootCommand.run(15, null, busyboxPath() + " chroot " + NhPaths.CHROOT_PATH()
                            + " sudo -l -U " + selectedUser + " | grep -q NOPASSWD && echo 1 || echo 0")
                            .observe(getViewLifecycleOwner(), permState -> {
                                if (permState.isRunning()) return;
                                if (binding == null) return;
                                boolean allowed = permState instanceof CommandState.Succeeded
                                        && "1".equals(permState.result().stdout.trim());
                                if (!allowed) {
                                    consoleBuffer.append(getString(R.string.nh_kex_audio_no_perms,
                                            selectedUser));
                                    return;
                                }
                                toggleAudio();
                            });
                });
    }

    private void toggleAudio() {
        // direction comes from the pulseaudio probe, never from the button text
        boolean enable = !audioRunning;
        if ("root".equals(selectedUser)) {
            run_cmd("echo -ne \"\\033]0;Audio " + (enable ? "Enable" : "Disable")
                    + "\\007\" && clear && audio " + (enable ? "start" : "stop") + ";sleep 2 && exit");
        } else {
            run_cmd("su -c 'echo -ne \"\\033]0;Audio " + (enable ? "Enable" : "Disable")
                    + "\\007\" && clear && sudo -u " + selectedUser + " audio "
                    + (enable ? "start" : "stop") + ";sleep 2 && exit'");
        }
        consoleBuffer.append(getString(enable
                ? R.string.nh_kex_audio_enabled : R.string.nh_kex_audio_disabled, selectedUser));
        scheduleReprobe();
    }

    // ---- resolutions ---------------------------------------------------------

    private void addHdmiResolutionDialog() {
        if (binding == null) return;
        TechListDialogs.DialogField[] fields = {
                TechListDialogs.DialogField.text(getString(R.string.nh_kex_field_width), null,
                        InputType.TYPE_CLASS_NUMBER),
                TechListDialogs.DialogField.text(getString(R.string.nh_kex_field_height), null,
                        InputType.TYPE_CLASS_NUMBER),
                TechListDialogs.DialogField.text(getString(R.string.nh_kex_field_density), null,
                        InputType.TYPE_CLASS_NUMBER) };
        TechListDialogs.add(requireContext(), fields,
                values -> addHdmiResolution(values.get(0), values.get(1), values.get(2)));
    }

    private void addHdmiResolution(String width, String height, String density) {
        if (binding == null) return;
        Integer w = parsePositive(width);
        Integer h = parsePositive(height);
        Integer d = parsePositive(density);
        if (w == null || h == null || d == null) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_kex_values_missing));
            addHdmiResolutionDialog();
            return;
        }
        String entry = w + "x" + h + ":" + d + "ppi";
        if (w > h) {
            new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_kex_width_gt_height_title)
                    .setMessage(R.string.nh_kex_width_gt_height_msg)
                    .setPositiveButton(R.string.nh_kex_keep,
                            (dialog, which) -> appendResolution(hdmiResFile(), entry))
                    .setNegativeButton(R.string.nh_kex_back,
                            (dialog, which) -> addHdmiResolutionDialog())
                    .show();
            return;
        }
        appendResolution(hdmiResFile(), entry);
    }

    private void addVncResolutionDialog() {
        if (binding == null) return;
        TechListDialogs.DialogField[] fields = {
                TechListDialogs.DialogField.text(getString(R.string.nh_kex_field_width), null,
                        InputType.TYPE_CLASS_NUMBER),
                TechListDialogs.DialogField.text(getString(R.string.nh_kex_field_height), null,
                        InputType.TYPE_CLASS_NUMBER) };
        TechListDialogs.add(requireContext(), fields,
                values -> addVncResolution(values.get(0), values.get(1)));
    }

    private void addVncResolution(String width, String height) {
        if (binding == null) return;
        Integer w = parsePositive(width);
        Integer h = parsePositive(height);
        if (w == null || h == null) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_kex_values_missing));
            addVncResolutionDialog();
            return;
        }
        appendResolution(vncResFile(), w + "x" + h);
    }

    private void appendResolution(String file, String entry) {
        RootCommand.run(10, consoleBuffer, "echo " + entry + " >> " + file)
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    } else {
                        loadResolutions();
                    }
                });
    }

    private void deleteHdmiResolution() {
        if (DEFAULT_RESOLUTION.equals(selectedRes)) {
            consoleBuffer.append(getString(R.string.nh_kex_cant_remove_default));
            return;
        }
        RootCommand.run(10, consoleBuffer, "sed -i '/^" + selectedRes + "$/d' " + hdmiResFile())
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    } else {
                        loadResolutions();
                    }
                });
    }

    private void deleteVncResolution() {
        if ("Auto".equals(selectedVncRes)) {
            consoleBuffer.append(getString(R.string.nh_kex_cant_remove_default));
            return;
        }
        if (selectedVncRes.equals(deviceRes)) {
            consoleBuffer.append(getString(R.string.nh_kex_cant_remove_device));
            return;
        }
        RootCommand.run(10, consoleBuffer, "sed -i '/^" + selectedVncRes + "$/d' " + vncResFile())
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (binding == null) return;
                    if (state instanceof CommandState.Failed) {
                        consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                state.result().describeFailure()));
                    } else {
                        loadResolutions();
                    }
                });
    }

    private void backupRestoreResolutions(String file, String backupPath) {
        if (binding == null) return;
        TechListDialogs.backupRestore(requireContext(), backupPath,
                () -> RootCommand.run(15, consoleBuffer, "cp " + file + " " + NhPaths.SD_PATH)
                        .observe(getViewLifecycleOwner(), state -> {
                            if (state.isRunning()) return;
                            if (binding == null) return;
                            if (state instanceof CommandState.Failed) {
                                consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                        state.result().describeFailure()));
                            } else {
                                consoleBuffer.append(getString(R.string.nh_kex_backup_done,
                                        NhPaths.SD_PATH));
                            }
                        }),
                () -> RootCommand.run(15, consoleBuffer, "test -s " + backupPath
                        + " || { echo 0; exit 0; }; cp " + backupPath + " " + file)
                        .observe(getViewLifecycleOwner(), state -> {
                            if (state.isRunning()) return;
                            if (binding == null) return;
                            if (state instanceof CommandState.Failed) {
                                consoleBuffer.append(getString(R.string.nh_kex_cmd_failed,
                                        state.result().describeFailure()));
                                return;
                            }
                            if ("0".equals(state.result().stdout.trim())) {
                                consoleBuffer.append(getString(R.string.nh_kex_backup_missing));
                            } else {
                                consoleBuffer.append(getString(R.string.nh_kex_restore_done));
                                loadResolutions();
                            }
                        }));
    }

    private void applyResolution() {
        run_cmd_android("wm size " + selectedDisp + "; wm density " + selectedPpi
                + ";am start com.offsec.nethunter/.AppNavHomeActivity -e \":android:show_fragment\" "
                + "com.offsec.nethunter.VNCFragment;sleep 2 && exit");
        prefs.edit().putBoolean("confirm_res", true).apply();
    }

    private void resetHdmi() {
        run_cmd_android("wm size reset;wm density reset;"
                + "am start com.offsec.nethunter/.AppNavHomeActivity -e \":android:show_fragment\" "
                + "com.offsec.nethunter.VNCFragment;sleep 2 && exit");
        prefs.edit().putBoolean("confirm_res", false).apply();
    }

    // ---- users ---------------------------------------------------------------

    private void addUser() {
        run_cmd("echo -ne \"\\033]0;New User\\007\" && clear;"
                + "if [[ $SHELL == *zsh ]];then read \"?Please enter your new username\"$'\\n' USER;"
                + "elif [[ $SHELL == *bash ]];then read -p \"Please enter your new username\"$'\\n' USER;fi && "
                + "adduser --firstuid " + MIN_UID + " --lastuid " + MAX_UID + " $USER; "
                + "groupmod -g $(id -u $USER) $USER; usermod -aG sudo $USER; usermod -aG inet $USER; "
                + "usermod -aG sockets $USER; echo \"Please refresh your KeX manager, closing in 2 secs\" "
                + "&& sleep 2 && exit");
    }

    private void deleteUser() {
        if (selectedUser.contains("root")) {
            consoleBuffer.append(getString(R.string.nh_kex_cant_remove_root));
            return;
        }
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_kex_del_user_title)
                .setMessage(getString(R.string.nh_kex_del_user_msg, selectedUser))
                .setPositiveButton(R.string.delete, (dialog, which) ->
                        run_cmd("echo -ne \"\\033]0;Removing User\\007\" && clear;"
                                + "deluser -remove-home " + selectedUser + " && sleep 2 && exit"))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- dialogs -------------------------------------------------------------

    private void confirmDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext(),
                R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_kex_confirm_res_title);
        builder.setMessage(getString(R.string.nh_kex_confirm_res_msg, 15));
        final AlertDialog alert = builder.create();
        final CountDownTimer resetResolution = new CountDownTimer(15000, 1000) {
            @Override
            public void onTick(long ms) {
                // The dialog outlives this fragment (leave/rotate mid-countdown):
                // resolve through the dialog's context, never the fragment's.
                alert.setMessage(alert.getContext().getString(R.string.nh_kex_confirm_res_msg, (int) (ms / 1000)));
            }

            @Override
            public void onFinish() {
                RootCommand.run(10, consoleBuffer, "wm size reset; wm density reset");
                prefs.edit().putBoolean("confirm_res", false).apply();
                alert.dismiss();
            }
        }.start();
        alert.setButton(DialogInterface.BUTTON_POSITIVE, getString(R.string.nh_kex_keep_resolution),
                (dialog, which) -> {
                    prefs.edit().putBoolean("confirm_res", false).apply();
                    resetResolution.cancel();
                });
        alert.show();
    }

    private void dbusDialog() {
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_kex_dbus_title)
                .setMessage(R.string.nh_kex_dbus_msg)
                .setPositiveButton(R.string.nh_kex_yes, (dialog, which) ->
                        RootCommand.run(30, consoleBuffer,
                                bootkali("service dbus stop")))
                .setNegativeButton(R.string.nh_kex_no, null)
                .show();
    }

    private void desktopDialog() {
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_kex_desktop_title)
                .setMessage(R.string.nh_kex_desktop_msg)
                .setPositiveButton(R.string.nh_kex_install, (dialog, which) ->
                        run_cmd("echo -ne \"\\033]0;Installing XFCE\\007\" && clear;"
                                + "apt update && apt install -y kali-desktop-xfce tigervnc-standalone-server "
                                + "dbus-x11 tigervnc-tools xfce4-goodies; apt clean; echo 'Done! Exiting..' "
                                + "&& sleep 2 && exit"))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    // ---- bridge + helpers ----------------------------------------------------

    private void openKexClient() {
        try {
            Intent intent = requireContext().getPackageManager()
                    .getLaunchIntentForPackage(KEX_CLIENT_PACKAGE);
            startActivity(intent);
        } catch (Exception e) {
            Log.d(TAG, "errorLaunching: " + e);
            NhPaths.showMessage(requireContext(), getString(R.string.nh_kex_client_missing));
        }
    }

    private void scheduleReprobe() {
        if (mainHandler == null) return;
        mainHandler.postDelayed(() -> {
            if (kexMonitor != null) kexMonitor.refresh();
            if (audioMonitor != null) audioMonitor.refresh();
        }, REPROBE_DELAY_MS);
    }

    private void run_cmd(String cmd) {
        logDebug(TAG, "run_cmd: " + cmd);
        try {
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent(
                    "/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
            startActivity(intent);
        } catch (Exception e) {
            Log.d(TAG, "run_cmd failed: " + e);
            consoleBuffer.append(String.valueOf(e.getMessage()));
        }
    }

    private void run_cmd_android(String cmd) {
        logDebug(TAG, "run_cmd_android: " + cmd);
        try {
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent(
                    "/data/data/com.offsec.nhterm/files/usr/bin/android-su", cmd);
            startActivity(intent);
        } catch (Exception e) {
            Log.d(TAG, "run_cmd_android failed: " + e);
            consoleBuffer.append(String.valueOf(e.getMessage()));
        }
    }

    private static String bootkali(String command) {
        return NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd " + command;
    }

    private static String hdmiResFile() {
        return NhPaths.APP_SD_FILES_PATH + "/configs/hdmi-resolutions";
    }

    private static String vncResFile() {
        return NhPaths.APP_SD_FILES_PATH + "/configs/vnc-resolutions";
    }

    private static String bootScriptPath() {
        return NhPaths.APP_INITD_PATH + "/99kex";
    }

    private static String busyboxPath() {
        String path = NhPaths.getBusyboxPath();
        return path == null || path.isEmpty() ? "busybox" : path;
    }

    private static Integer parsePositive(String value) {
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static List<String> nonEmptyLines(String text) {
        List<String> lines = new ArrayList<>();
        if (text == null) return lines;
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) lines.add(trimmed);
        }
        return lines;
    }

    // Logging wrapper attached to the NH_SYSTEM_LOGGING variable ("1" = enabled)
    private void logDebug(String tag, String message) {
        if (getLoggingLevel() > 0) {
            Log.d(tag, "[Level " + getLoggingLevel() + "] " + message);
        }
    }

    private int getLoggingLevel() {
        return 0; // 0 disables logs; increase to enable
    }

    // WindowMetrics on API 30+, Resources metrics for older devices.
    private static int[] getScreenSizeCompat(Context ctx) {
        WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final android.view.WindowMetrics windowMetrics = wm.getCurrentWindowMetrics();
            final android.graphics.Rect bounds = windowMetrics.getBounds();
            return new int[]{bounds.width(), bounds.height()};
        } else {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            return new int[]{dm.widthPixels, dm.heightPixels};
        }
    }
}
