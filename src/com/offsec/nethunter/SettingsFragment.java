package com.offsec.nethunter;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.VideoView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NhSetStepperRowBinding;
import com.offsec.nethunter.databinding.SettingsBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;

/**
 * Settings screen (issue #415 rebuild): every root operation — boot animation
 * find/make/install, nh_files backup/restore, SELinux mode, zsh prompt style,
 * uninstall — runs through RootCommand with the console attached, so state
 * comes from the command LiveData (never button text) and nothing root touches
 * the main thread anymore. Pref keys are unchanged: RunAtBootService and
 * CompatCheckService read them.
 */
public class SettingsFragment extends Fragment {
    public static final String TAG = "SettingsFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    // Legacy pref keys — other components read these; do not rename
    private static final String PREF_FILE = "com.offsec.nethunter";
    private static final String PREF_ANIMATION_SETUP_DONE = "animation_setup_done";
    private static final String PREF_CHROOT_AUTOSTART = "chroot_autostart_enabled";
    private static final String PREF_INAPP_TERMINAL = "inapp_terminal_enabled";
    private static final String PREF_SELINUX_ON_BOOT = "SELinuxOnBoot";
    private static final String PREF_SELINUX = "SElinux";

    private static final String FIND_BOOTANIMATION_CMD = "find /product /vendor /system -name \"*ootanimation.zip\"";
    private static final String FIND_BOOTANIMATION_MOUNT_CMD = "mount | grep ootanimation";
    private static final String FIND_BOOTANIMATION_MOUNT_PATH_CMD = "mount | grep \"media/bootanimation\" | awk {'print $3'}";
    private static final String NH_SYSTEM_APP = "/system/app/NetHunter/NetHunter.apk";
    private static final String BOOTANIMATION_ZIP = "/bootanimation.zip";

    /** Legacy stepper distance: one step moves width ±108 and height ±192. */
    private static final int STEP_WIDTH = 108;
    private static final int STEP_HEIGHT = 192;
    /** Destructive confirmations count down from this while the button is held (STYLE.md). */
    private static final long HOLD_TO_CONFIRM_MS = 3000L;

    /** Boot animations shipped in res/raw, keyed by their source folder in the chroot. */
    private static final class BootAnimation {
        final int chipId;
        final int rawRes;
        final String dir;
        final boolean multipart;   // Burning ships part0 only

        BootAnimation(int chipId, int rawRes, String dir, boolean multipart) {
            this.chipId = chipId;
            this.rawRes = rawRes;
            this.dir = dir;
            this.multipart = multipart;
        }
    }

    private static final BootAnimation[] ANIMATIONS = {
            new BootAnimation(R.id.f_settings_chip_classic, R.raw.boot_classic, "src", true),
            new BootAnimation(R.id.f_settings_chip_burning, R.raw.boot_mk, "src_mk", false),
            new BootAnimation(R.id.f_settings_chip_kali, R.raw.boot_kali, "src_kali", true),
            new BootAnimation(R.id.f_settings_chip_ctos, R.raw.boot_ctos, "src_ctos", true),
            new BootAnimation(R.id.f_settings_chip_glitch, R.raw.boot_glitch, "src_glitch", true),
    };

    /** zsh PROMPT_ALTERNATIVE values the style picker writes. */
    private static final String[] PROMPT_VALUES = {"oneline", "twoline", "backtrack"};
    private static final int[] PROMPT_CHIP_IDS = {
            R.id.f_settings_chip_oneline, R.id.f_settings_chip_twoline, R.id.f_settings_chip_backtrack};

    /** Terminal state of one command run, handed to the starter's callback. */
    private interface OnCommandFinished {
        void onFinished(CommandState state, CommandResult result);
    }

    /** One started command; kept so a recreated view can re-observe its LiveData. */
    private static final class ActiveRun {
        final LiveData<CommandState> live;
        final String opLabel;
        final boolean makeBuild;
        @Nullable
        final OnCommandFinished onFinished;
        boolean handled;

        ActiveRun(LiveData<CommandState> live, String opLabel, boolean makeBuild,
                  @Nullable OnCommandFinished onFinished) {
            this.live = live;
            this.opLabel = opLabel;
            this.makeBuild = makeBuild;
            this.onFinished = onFinished;
        }
    }

    private SettingsBinding binding;
    private SharedPreferences sharedpreferences;
    /** Console memory every command streams into; the TechConsoleView mirrors it. */
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    /** Commands started but not terminal yet; re-observed when the view is rebuilt. */
    private final java.util.ArrayList<ActiveRun> activeRuns = new java.util.ArrayList<>();
    private Context appContext;

    private BootAnimation currentAnimation = ANIMATIONS[0];
    private String selectedPrompt = PROMPT_VALUES[0];
    private String selinuxWord = "";
    private boolean bootanimationMounted;
    /** Last probed stock bootanimation path; "" means none was found. */
    private String bootanimationPath = "";
    private boolean bootanimationProbed;
    /** Commands in flight (queued or running); the run bar shows busy while any exist. */
    private int activeOps;
    /** The boot animation build in flight; the run button cancels it. */
    private CommandState.Running makeRun;

    public SettingsFragment() {
        // Required empty public constructor
    }

    public static SettingsFragment newInstance(int sectionNumber) {
        SettingsFragment fragment = new SettingsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = SettingsBinding.inflate(inflater, container, false);
        sharedpreferences = requireContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        appContext = requireContext().getApplicationContext();

        // console: buffer-backed mirror; empty state until the first line lands
        binding.fSettingsConsole.attachTo(consoleBuffer);
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines ->
                binding.fSettingsConsoleEmpty.setVisibility(lines.isEmpty() ? View.VISIBLE : View.GONE));
        binding.fSettingsConsoleEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.fSettingsConsoleEmpty.setTitle(getString(R.string.nh_set_console_empty_title));
        binding.fSettingsConsoleEmpty.setDetail(getString(R.string.nh_set_console_empty_detail));

        binding.fSettingsRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        binding.fSettingsRunbar.setOnRunListener(() -> {
            if (makeRun != null) makeRun.cancel();   // Stop: state follows the cancelled run
            else startMake();
        });
        binding.fSettingsRunbar.setSecondaryListener(this::startInstall);

        // Setup / Update: the only way to re-run (or refresh) the build dependencies
        // after the first-run dialog, as the legacy screen offered.
        requireActivity().addMenuProvider(new androidx.core.view.MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull android.view.Menu menu, @NonNull android.view.MenuInflater inflater) {
                inflater.inflate(R.menu.nh_settings_bootanimation, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull android.view.MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.nh_set_menu_setup) { runSetup(); return true; }
                if (id == R.id.nh_set_menu_update) { runUpdate(); return true; }
                return false;
            }
        }, getViewLifecycleOwner());

        if (WatchUi.isWatch(requireContext())) {
            // round screen: cap the console to the watch height law (WATCH.md)
            ViewGroup consoleArea = (ViewGroup) binding.fSettingsConsole.getParent();
            ViewGroup.LayoutParams consoleLp = consoleArea.getLayoutParams();
            consoleLp.height = getResources().getDimensionPixelSize(R.dimen.nh_ui_console_watch_max_height);
            consoleArea.setLayoutParams(consoleLp);
        }

        // Commands still in flight from a previous view of this instance: replay their
        // state (a finished one lands terminal right away and clears the busy counter).
        if (!activeRuns.isEmpty()) {
            ActiveRun newest = activeRuns.get(activeRuns.size() - 1);
            setBarStatus(TechStatus.RUNNING, getString(R.string.nh_set_op_running, newest.opLabel));
            for (ActiveRun run : new java.util.ArrayList<>(activeRuns)) observeRun(run);
        }

        // First run: install the build dependencies in the chroot
        if (!sharedpreferences.getBoolean(PREF_ANIMATION_SETUP_DONE, false)) showSetupDialog();

        // All-files access for the backup/restore and bootanimation files (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasStoragePermission()) {
            requestStoragePermission();
        }

        showScreenSize();
        wireAnimationSection();
        wireToggles();
        wireBackupRestore();
        wireSelinux();
        wireTerminalStyle();
        wireUninstall();
        probeBootanimation();
        probeSelinux();
        probePrompt();
    }

    @Override
    public void onDestroyView() {
        if (binding != null) binding.fSettingsVideo.stopPlayback();
        binding = null;
        super.onDestroyView();
    }

    ////
    // Status header
    ////

    private void showScreenSize() {
        int screenW;
        int screenH;
        WindowManager wm = (WindowManager) requireContext().getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= 30 && wm != null) {
            WindowMetrics windowMetrics = wm.getCurrentWindowMetrics();
            screenH = windowMetrics.getBounds().height();
            screenW = windowMetrics.getBounds().width();
        } else {
            // Resources display metrics for legacy devices: the deprecated Display APIs are worse
            DisplayMetrics displaymetrics = getResources().getDisplayMetrics();
            screenH = displaymetrics.heightPixels;
            screenW = displaymetrics.widthPixels;
        }
        // Same row idiom as the SELinux read above: the measured value rides
        // the status chip (UNKNOWN dot, monospace word — kernel.xml Build.* rows).
        binding.fSettingsScreenSize.setStatus(TechStatus.UNKNOWN,
                getString(R.string.nh_set_screen_size, screenW, screenH));
    }

    ////
    // Boot animation: picker, convert/preview, steppers, path, make/install
    ////

    private void wireAnimationSection() {
        binding.fSettingsAnimationChips.check(currentAnimation.chipId);   // Classic, like the old spinner's position 0
        binding.fSettingsAnimationChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            for (BootAnimation animation : ANIMATIONS) {
                if (checkedIds.get(0) == animation.chipId) {
                    selectAnimation(animation);
                    break;
                }
            }
        });
        selectAnimation(currentAnimation);

        binding.fSettingsPreview.setOnCheckedChangeListener((row, checked) ->
                binding.fSettingsPreView.setVisibility(checked ? View.VISIBLE : View.GONE));

        binding.fSettingsConvert.setOnCheckedChangeListener((row, checked) -> setConvertEnabled(checked));
        setConvertEnabled(false);   // image steppers idle until convert is on (legacy default)

        wireStepper(binding.fSettingsImageStepper, R.string.nh_set_image_resolution);
        wireStepper(binding.fSettingsFinalStepper, R.string.nh_set_final_resolution);
    }

    private void wireStepper(NhSetStepperRowBinding row, int labelRes) {
        row.nhSetStepperLabel.setText(labelRes);
        row.nhSetStepperMinus.setOnClickListener(v -> stepResolution(row, -STEP_WIDTH, -STEP_HEIGHT));
        row.nhSetStepperPlus.setOnClickListener(v -> stepResolution(row, STEP_WIDTH, STEP_HEIGHT));
    }

    private void stepResolution(NhSetStepperRowBinding row, int deltaW, int deltaH) {
        int width = parseIntSafe(fieldText(row.nhSetStepperWidth)) + deltaW;
        int height = parseIntSafe(fieldText(row.nhSetStepperHeight)) + deltaH;
        row.nhSetStepperWidth.setText(String.valueOf(width));
        row.nhSetStepperHeight.setText(String.valueOf(height));
    }

    private void setConvertEnabled(boolean enabled) {
        if (binding == null) return;
        NhSetStepperRowBinding image = binding.fSettingsImageStepper;
        image.nhSetStepperMinus.setEnabled(enabled);
        image.nhSetStepperPlus.setEnabled(enabled);
        image.nhSetStepperWidth.setEnabled(enabled);
        image.nhSetStepperHeight.setEnabled(enabled);
    }

    private void selectAnimation(BootAnimation animation) {
        currentAnimation = animation;
        if (binding == null) return;
        Uri uri = Uri.parse("android.resource://" + appContext.getPackageName() + "/" + animation.rawRes);
        VideoView video = binding.fSettingsVideo;
        video.setVideoURI(uri);
        video.setOnPreparedListener(mp -> {
            video.start();
            mp.setLooping(true);
        });
    }

    private void probeBootanimation() {
        if (bootanimationProbed) {
            // view rebuilt (back stack): keep the earlier probe's result, no console re-run
            binding.fSettingsBootanimationPath.setText(bootanimationPath.isEmpty()
                    ? getString(R.string.settings_bootanimation_path) : bootanimationPath);
            return;
        }
        bootanimationProbed = true;
        consoleBuffer.append(getString(R.string.nh_set_probe_bootanimation));
        RootCommand.run(FIND_BOOTANIMATION_CMD).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (binding == null) return;
            String path = state instanceof CommandState.Succeeded
                    ? firstLine(state.result().stdout) : "";
            bootanimationPath = path;
            if (path.isEmpty()) {
                binding.fSettingsBootanimationPath.setText(getString(R.string.settings_bootanimation_path));
                consoleBuffer.append(getString(R.string.nh_set_bootanimation_not_found));
            } else {
                binding.fSettingsBootanimationPath.setText(path);
                consoleBuffer.append(getString(R.string.nh_set_bootanimation_found, path));
            }
        });
        RootCommand.run(FIND_BOOTANIMATION_MOUNT_CMD).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            bootanimationMounted = state instanceof CommandState.Succeeded
                    && !firstLine(state.result().stdout).isEmpty();
            if (bootanimationMounted) {
                consoleBuffer.append(getString(R.string.nh_set_magisk_mount_detected));
            }
        });
    }

    private void startMake() {
        if (binding == null) return;
        String resizeCMD;
        String imagesCMD;
        String foldersCMD;
        if (binding.fSettingsConvert.isChecked()) {
            foldersCMD = currentAnimation.multipart ? " new/part1 new/part2" : "";
            resizeCMD = " -resize " + fieldText(binding.fSettingsImageStepper.nhSetStepperWidth)
                    + "x" + fieldText(binding.fSettingsImageStepper.nhSetStepperHeight) + " ";
            imagesCMD = " mkdir -p new/part0" + foldersCMD + " && echo 'Converting images...'" +
                    "&& for i in {0000..0100}; do convert" + resizeCMD + currentAnimation.dir + "/part0/$i.jpg new/part0/$i.jpg >/dev/null 2>&1; done; echo '[+] part0 done' " +
                    "&& if [ -d new/part1 ]; then for i in {0000..0200}; do convert" + resizeCMD + currentAnimation.dir + "/part1/$i.jpg new/part1/$i.jpg >/dev/null 2>&1; done; fi; echo '[+] part1 done' " +
                    "&& if [ -d new/part2 ]; then for i in {0000..0200}; do convert" + resizeCMD + currentAnimation.dir + "/part2/$i.jpg new/part2/$i.jpg >/dev/null 2>&1; done; fi; echo '[+] part2 done' ";
        } else {
            imagesCMD = " mkdir new && cp -r " + currentAnimation.dir + "/part* new/";
        }
        String finalRES = fieldText(binding.fSettingsFinalStepper.nhSetStepperWidth)
                + "x" + fieldText(binding.fSettingsFinalStepper.nhSetStepperHeight);
        String finalFPS = fieldText(binding.fSettingsFps);
        // ~400 ImageMagick conversions can outlast the default deadline on slow devices
        runCommand(true, RootCommand.MAX_SECONDS, getString(R.string.nh_set_make), true, null,
                "echo -ne \"\\033]0;Building animation\\007\" && clear;cd /root/nethunter-bootanimation &&" + imagesCMD + " && cp " + currentAnimation.dir +
                        "/desc.txt new/ && sed -i '1s/.*/" + finalRES + " " + finalFPS + "/' new/desc.txt && sed -i 's/x/ /g' new/desc.txt && cd new && zip -0 -FSr -q /sdcard/bootanimation.zip * && cd .. && rm -r new && echo 'Done. Head back to NetHunter to install the bootanimation!'");
    }

    private void startInstall() {
        if (binding == null) return;
        File animationZip = new File(NhPaths.SD_PATH + BOOTANIMATION_ZIP);
        if (animationZip.length() == 0) {
            failFast(getString(R.string.nh_set_install), getString(R.string.nh_set_zip_missing));
            return;
        }
        String destination = fieldText(binding.fSettingsBootanimationPath);
        if (destination.trim().isEmpty()
                || getString(R.string.settings_bootanimation_path).contentEquals(destination.trim())) {
            failFast(getString(R.string.nh_set_install), getString(R.string.nh_set_path_missing));
            return;
        }
        if (bootanimationMounted) {
            // Magisk-style overlay: remount the media mount the zip sits behind
            RootCommand.run(FIND_BOOTANIMATION_MOUNT_PATH_CMD).observe(getViewLifecycleOwner(), state -> {
                if (state.isRunning()) return;
                if (!(state instanceof CommandState.Succeeded)) {
                    failFast(getString(R.string.nh_set_install), state.result().describeFailure());
                    return;
                }
                String mountPath = firstLine(state.result().stdout);
                installBootanimation("mount -o rw,remount " + mountPath, destination);
            });
        } else {
            // Upstream ada2dc03: on Android 10+ devices without the Magisk media-mount,
            // the stock animation lives under /product and $SYSTEM remount misses it.
            String target = destination.contains("product") ? "/product" : "$SYSTEM";
            installBootanimation("mount -o rw,remount " + target, destination);
        }
    }

    private void installBootanimation(String remountClause, String destination) {
        runCommand(false, getString(R.string.nh_set_install), false, null,
                "echo -ne \"\\033]0;Installing animation\\007\" && clear;grep ' / ' /proc/mounts | grep -qv 'rootfs' || grep -q ' /system_root ' /proc/mounts && SYSTEM=/ || SYSTEM=/system " +
                        "&& " + remountClause + " && cp " + NhPaths.SD_PATH + BOOTANIMATION_ZIP + " " + destination + " " +
                        "&& echo 'Done. Please reboot to check the result!'");
    }

    ////
    // Chroot autostart + in-app terminal (prefs unchanged)
    ////

    private void wireToggles() {
        binding.fSettingsChrootAutostart.setCheckedQuietly(
                sharedpreferences.getBoolean(PREF_CHROOT_AUTOSTART, true));
        binding.fSettingsChrootAutostart.setOnCheckedChangeListener((row, checked) -> {
            sharedpreferences.edit().putBoolean(PREF_CHROOT_AUTOSTART, checked).apply();
            NhPaths.showMessage(requireContext(), getString(checked
                    ? R.string.nh_set_chroot_autostart_on : R.string.nh_set_chroot_autostart_off));
        });

        binding.fSettingsInappTerminal.setCheckedQuietly(
                sharedpreferences.getBoolean(PREF_INAPP_TERMINAL, false));
        binding.fSettingsInappTerminal.setOnCheckedChangeListener((row, checked) -> {
            sharedpreferences.edit().putBoolean(PREF_INAPP_TERMINAL, checked).apply();
            NhPaths.showMessage_long(requireContext(), getString(R.string.nh_set_inapp_terminal_done));
        });
    }

    ////
    // nh_files backup / restore
    ////

    private void wireBackupRestore() {
        binding.fSettingsBackup.setOnClickListener(v -> {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
            String archive = "/sdcard/nh_files_" + stamp + ".tar";
            runCommand(false, getString(R.string.nh_ui_backup), false, (state, result) -> {
                if (state instanceof CommandState.Succeeded) {
                    consoleBuffer.append(getString(R.string.nh_set_backup_done, archive));
                }
            }, "cd " + NhPaths.SD_PATH + "/nh_files && tar -czvf " + archive + " *");
        });

        binding.fSettingsRestorefilebrowse.setOnClickListener(v -> {
            Intent intent = new Intent();
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/x-tar");
            intent.setAction(Intent.ACTION_GET_CONTENT);
            filePickerLauncher.launch(Intent.createChooser(intent, getString(R.string.nh_set_pick_archive)));
        });

        binding.fSettingsRestore.setOnClickListener(v -> {
            String restoreFilePath = fieldText(binding.fSettingsRestorefilename);
            if (restoreFilePath.trim().isEmpty() || new File(restoreFilePath).length() == 0) {
                failFast(getString(R.string.nh_ui_restore), getString(R.string.nh_set_restore_missing));
                return;
            }
            new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_set_restore_confirm_title)
                    .setMessage(R.string.nh_set_restore_confirm_message)
                    .setPositiveButton(R.string.nh_ui_restore, (dialog, which) ->
                            runCommand(false, getString(R.string.nh_ui_restore), false, (state, result) -> {
                                if (state instanceof CommandState.Succeeded) {
                                    consoleBuffer.append(getString(R.string.nh_set_restore_done));
                                }
                            }, "rm -r " + NhPaths.SD_PATH + "/nh_files/* && tar -xvf " + restoreFilePath
                                    + " -C " + NhPaths.SD_PATH + "/nh_files/"))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
    }

    /** Maps a picked content URI back to the /sdcard path the restore command needs. */
    private final ActivityResultLauncher<Intent> filePickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || binding == null) return;
                String picked = String.valueOf(Objects.requireNonNull(result.getData().getData()).getPath());
                RootCommand.run("echo " + picked + " | sed -e 's/\\/document\\/primary:/\\/sdcard\\//g' ")
                        .observe(getViewLifecycleOwner(), state -> {
                            if (state.isRunning() || !(state instanceof CommandState.Succeeded)) return;
                            String mapped = firstLine(state.result().stdout);
                            if (binding != null && !mapped.isEmpty()) {
                                binding.fSettingsRestorefilename.setText(mapped);
                            }
                        });
            });

    ////
    // SELinux: probed mode + confirm-gated setenforce
    ////

    private void wireSelinux() {
        binding.fSettingsSelinuxOnBoot.setCheckedQuietly(
                sharedpreferences.getBoolean(PREF_SELINUX_ON_BOOT, true));
        binding.fSettingsSelinuxOnBoot.setOnCheckedChangeListener((row, checked) ->
                sharedpreferences.edit().putBoolean(PREF_SELINUX_ON_BOOT, checked).apply());

        binding.fSettingsSelinuxToggle.setOnClickListener(v -> confirmSelinuxToggle());
    }

    private void probeSelinux() {
        RootCommand.run("getenforce").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            applySelinuxWord(state instanceof CommandState.Succeeded
                    ? state.result().stdout.trim() : "");
        });
    }

    private void applySelinuxWord(String word) {
        if (binding == null) return;
        selinuxWord = word;
        TechStatus status = TechStatus.UNKNOWN;
        if ("Enforcing".equals(word)) status = TechStatus.ON;
        else if ("Permissive".equals(word)) status = TechStatus.OFF;
        else if ("Disabled".equals(word)) status = TechStatus.ERROR;
        binding.fSettingsStatusSelinux.setStatus(status,
                word.isEmpty() ? getString(R.string.nh_cmd_status_unknown) : word);

        MaterialButton toggle = binding.fSettingsSelinuxToggle;
        if ("Disabled".equals(word)) {
            toggle.setText(R.string.settings_selinux_disabled);
            toggle.setEnabled(false);
        } else {
            toggle.setEnabled(true);
            toggle.setText("Permissive".equals(word)
                    ? R.string.settings_set_enforcing : R.string.settings_set_to_permissive);
        }
    }

    private void confirmSelinuxToggle() {
        if (binding == null || "Disabled".equals(selinuxWord)) return;
        // same mapping as the button label: Permissive flips to enforcing, anything else to permissive
        boolean toEnforcing = "Permissive".equals(selinuxWord);
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_set_selinux_confirm_title)
                .setMessage(R.string.nh_set_selinux_confirm_message)
                .setPositiveButton(toEnforcing ? R.string.settings_set_enforcing
                                : R.string.settings_set_to_permissive,
                        (dialog, which) -> changeSelinux(toEnforcing))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void changeSelinux(boolean toEnforcing) {
        runCommand(false, getString(R.string.nh_set_selinux_confirm_title), false, (state, result) -> {
            if (state instanceof CommandState.Succeeded) {
                // CompatCheckService reads this to know the app has managed the mode
                sharedpreferences.edit().putBoolean(PREF_SELINUX, toEnforcing).apply();
                probeSelinux();
            }
        }, "setenforce " + (toEnforcing ? 1 : 0));
    }

    ////
    // zsh prompt style
    ////

    private void wireTerminalStyle() {
        binding.fSettingsPromptChips.check(PROMPT_CHIP_IDS[0]);   // oneline, the old spinner default
        binding.fSettingsPromptChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            int checked = checkedIds.isEmpty() ? 0 : chipIndex(checkedIds.get(0));
            selectedPrompt = PROMPT_VALUES[checked];
        });
        binding.fSettingsApplyPrompt.setOnClickListener(v -> applyPromptStyle());
    }

    private void probePrompt() {
        RootCommand.run(NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd grep -m1 'PROMPT_ALTERNATIVE=' /root/.zshrc | cut -d = -f 2 | tail -1")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning() || binding == null) return;
                    String current = state instanceof CommandState.Succeeded
                            ? state.result().stdout.trim() : "";
                    binding.fSettingsPromptType.setText(current.isEmpty()
                            ? getString(R.string.nh_cmd_status_unknown) : current);
                    int match = 0;
                    for (int i = 0; i < PROMPT_VALUES.length; i++) {
                        if (PROMPT_VALUES[i].equals(current)) match = i;
                    }
                    binding.fSettingsPromptChips.check(PROMPT_CHIP_IDS[match]);
                });
    }

    private void applyPromptStyle() {
        if (binding == null) return;
        runCommand(false, getString(R.string.nh_set_apply_style), false, (state, result) -> {
            if (state instanceof CommandState.Succeeded) {
                consoleBuffer.append(getString(R.string.nh_set_style_done));
                probePrompt();
            }
        }, NhPaths.APP_SCRIPTS_PATH + "/bootkali custom_cmd sed -i '0,/.*PROMPT_ALTERNATIVE=.*/s//PROMPT_ALTERNATIVE=" + selectedPrompt + "/' /root/.zshrc");
    }

    private int chipIndex(int chipId) {
        for (int i = 0; i < PROMPT_CHIP_IDS.length; i++) {
            if (PROMPT_CHIP_IDS[i] == chipId) return i;
        }
        return 0;
    }

    ////
    // Uninstall: confirm dialog + hold to confirm, then the removal command
    ////

    private void wireUninstall() {
        binding.fSettingsUninstallNh.setOnClickListener(v -> {
            if (new File(NH_SYSTEM_APP).length() == 0) {
                failFast(getString(R.string.nh_set_uninstall), getString(R.string.nh_set_not_system_app));
                return;
            }
            AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_set_uninstall)
                    .setMessage(R.string.nh_set_uninstall_message)
                    .setPositiveButton(R.string.nh_set_uninstall, null)   // armed with hold-to-confirm below
                    .setNegativeButton(R.string.cancel, null)
                    .create();
            dialog.setOnShowListener(d -> armHoldToConfirm(dialog, getString(R.string.nh_set_uninstall),
                    this::uninstallNetHunter));
            dialog.show();
        });
    }

    private void uninstallNetHunter() {
        runCommand(false, getString(R.string.nh_set_uninstall), false, null,
                "grep ' / ' /proc/mounts | grep -qv 'rootfs' || grep -q ' /system_root ' /proc/mounts && SYSTEM=/ || SYSTEM=/system " +
                        "&& mount -o rw,remount $SYSTEM && rm " + NH_SYSTEM_APP +
                        " && pm clear com.offsec.nethunter && echo 'Done! Reboot your device to complete the process.'");
    }

    /**
     * Destructive-button guard (STYLE.md): the label counts down from 3 s while
     * held; a plain tap only hints. Screen-reader users (touch exploration)
     * confirm with a tap instead — a hold gesture is not expressible there.
     */
    private void armHoldToConfirm(AlertDialog dialog, String label, Runnable onConfirmed) {
        MaterialButton button = (MaterialButton) dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button == null) return;
        Context context = button.getContext();
        Handler handler = new Handler(Looper.getMainLooper());
        final long[] heldSince = {0L};
        final boolean[] fired = {false};
        String idleLabel = getString(R.string.nh_set_hold_suffix, label, (int) (HOLD_TO_CONFIRM_MS / 1000L));
        button.setText(idleLabel);

        final Runnable[] ticker = new Runnable[1];
        ticker[0] = new Runnable() {
            @Override
            public void run() {
                if (heldSince[0] == 0L || fired[0]) return;
                long elapsed = SystemClock.elapsedRealtime() - heldSince[0];
                if (elapsed >= HOLD_TO_CONFIRM_MS) {
                    fired[0] = true;
                    dialog.dismiss();
                    onConfirmed.run();
                    return;
                }
                int remain = (int) Math.ceil((HOLD_TO_CONFIRM_MS - elapsed) / 1000.0);
                button.setText(getString(R.string.nh_set_hold_suffix, label, Math.max(remain, 1)));
                handler.postDelayed(this, 200L);
            }
        };

        button.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    heldSince[0] = SystemClock.elapsedRealtime();
                    handler.removeCallbacks(ticker[0]);
                    handler.post(ticker[0]);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(ticker[0]);
                    if (!fired[0]) {
                        heldSince[0] = 0L;
                        button.setText(idleLabel);
                    }
                    v.performClick();
                    break;
                default:
                    break;
            }
            return false;
        });

        button.setOnClickListener(v -> {
            if (fired[0]) return;
            AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null && am.isEnabled() && am.isTouchExplorationEnabled()) {
                fired[0] = true;
                dialog.dismiss();
                onConfirmed.run();
                return;
            }
            NhPaths.showMessage(context, getString(R.string.nh_set_hold_hint));
        });
    }

    ////
    // First-run setup (chroot-side dependencies for the boot animation build)
    ////

    private void showSetupDialog() {
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_set_setup_title)
                .setMessage(R.string.nh_set_setup_message)
                .setPositiveButton(R.string.nh_set_setup_button, (dialog, which) -> runSetup())
                .show();
    }

    /** apt + git clone in the chroot; only a successful run marks setup done. */
    private void runSetup() {
        runCommand(true, RootCommand.MAX_SECONDS, getString(R.string.nh_set_setup_button), false,
                markSetupDoneOnSuccess(),
                "if [ -f /usr/bin/convert ];then echo 'Imagemagick is installed!'; else " +
                        "apt update && apt install make imagemagick -y;fi; if [ -f /root/nethunter-bootanimation ];then echo 'nethunter-bootanimation is installed!'; else " +
                        "git clone https://gitlab.com/kalilinux/nethunter/build-scripts/kali-nethunter-bootanimation /root/nethunter-bootanimation;fi; echo 'Everything is ready!'");
    }

    /** Legacy Update menu action: refresh the build deps and pull the builder repo. */
    private void runUpdate() {
        runCommand(true, RootCommand.MAX_SECONDS, getString(R.string.action_update), false,
                markSetupDoneOnSuccess(),
                "apt update && apt install make imagemagick -y;if [ -d /root/nethunter-bootanimation ];then cd /root/nethunter-bootanimation;git pull;fi;");
    }

    private OnCommandFinished markSetupDoneOnSuccess() {
        return (state, result) -> {
            if (state instanceof CommandState.Succeeded) {
                sharedpreferences.edit().putBoolean(PREF_ANIMATION_SETUP_DONE, true).apply();
            }
        };
    }

    ////
    // Shared command plumbing: busy state, failure text, run-bar relabeling
    ////

    private void runCommand(boolean chroot, String opLabel, boolean makeBuild,
                            @Nullable OnCommandFinished onFinished, String... command) {
        runCommand(chroot, 0, opLabel, makeBuild, onFinished, command);
    }

    /** timeoutSeconds 0 = the runner's default deadline. */
    private void runCommand(boolean chroot, int timeoutSeconds, String opLabel, boolean makeBuild,
                            @Nullable OnCommandFinished onFinished, String... command) {
        LiveData<CommandState> live;
        if (timeoutSeconds > 0) {
            live = chroot
                    ? RootCommand.runChroot(timeoutSeconds, consoleBuffer, command)
                    : RootCommand.run(timeoutSeconds, consoleBuffer, command);
        } else {
            live = chroot
                    ? RootCommand.runChroot(consoleBuffer, command)
                    : RootCommand.run(consoleBuffer, command);
        }
        ActiveRun run = new ActiveRun(live, opLabel, makeBuild, onFinished);
        activeRuns.add(run);
        activeOps++;
        setBarStatus(TechStatus.RUNNING, getString(R.string.nh_set_op_running, opLabel));
        refreshRunBar();
        observeRun(run);
    }

    /** One observer per view lifetime; a rebuilt view replays the terminal state. */
    private void observeRun(ActiveRun run) {
        run.live.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) {
                if (run.makeBuild && makeRun == null) {
                    makeRun = (CommandState.Running) state;
                    refreshRunBar();
                }
                return;
            }
            if (run.handled) return;   // an earlier view already closed this one out
            run.handled = true;
            activeRuns.remove(run);
            activeOps--;
            if (run.makeBuild) makeRun = null;
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded) {
                setBarStatus(TechStatus.ON, getString(R.string.nh_set_op_done, run.opLabel));
            } else {
                String why = result == null ? "" : result.describeFailure();
                consoleBuffer.append(getString(R.string.nh_set_op_failed_detail, run.opLabel, why));
                setBarStatus(TechStatus.ERROR, getString(R.string.nh_set_op_failed, run.opLabel));
            }
            refreshRunBar();
            if (run.onFinished != null) run.onFinished.onFinished(state, result);
        });
    }

    /** Guard-level failure: honest error line instead of running a doomed command. */
    private void failFast(String opLabel, String message) {
        consoleBuffer.append(getString(R.string.nh_set_op_failed_detail, opLabel, message));
        setBarStatus(TechStatus.ERROR, getString(R.string.nh_set_op_failed, opLabel));
    }

    private void setBarStatus(TechStatus status, CharSequence text) {
        if (binding != null) binding.fSettingsRunbar.setStatus(status, text);
    }

    /** Run-bar state from the command counters — the button text is never read back. */
    private void refreshRunBar() {
        if (binding == null) return;
        boolean busy = activeOps > 0;
        binding.fSettingsRunbar.setBusy(busy);
        binding.fSettingsRunbar.getSecondaryButton().setEnabled(!busy);
        if (makeRun != null) {
            binding.fSettingsRunbar.setRunLabel(R.string.nh_set_stop);
            binding.fSettingsRunbar.setRunEnabled(true);
        } else {
            binding.fSettingsRunbar.setRunLabel(R.string.nh_set_run_make);
            binding.fSettingsRunbar.setRunEnabled(!busy);
        }
    }

    ////
    // Storage permission (Android 13+ needs all-files access for these files)
    ////

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        boolean readGranted = false;
        boolean writeGranted = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            readGranted = requireContext().checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
            writeGranted = requireContext().checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return readGranted && writeGranted;
    }

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
            startActivity(intent);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            storagePermissionLauncher.launch(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            });
        }
    }

    private final ActivityResultLauncher<String[]> storagePermissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(),
            result -> {
                boolean readGranted = Boolean.TRUE.equals(result.getOrDefault(
                        Manifest.permission.READ_EXTERNAL_STORAGE, false));
                boolean writeGranted = Boolean.TRUE.equals(result.getOrDefault(
                        Manifest.permission.WRITE_EXTERNAL_STORAGE, false));
                if (!readGranted && !writeGranted && isAdded()) {
                    NhPaths.showMessage(requireContext(), getString(R.string.nh_set_storage_required));
                }
            });

    ////
    // Small helpers
    ////

    private static String fieldText(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString();
    }

    private static int parseIntSafe(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String firstLine(String text) {
        if (text == null) return "";
        String trimmed = text.trim();
        int newline = trimmed.indexOf('\n');
        return newline > 0 ? trimmed.substring(0, newline).trim() : trimmed;
    }
}
