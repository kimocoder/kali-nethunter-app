package com.offsec.nethunter;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.LinearLayout;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.Executor.ChrootManagerExecutor;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.ChrootManagerBinding;
import com.offsec.nethunter.databinding.ChrootMetapackagesBottomsheetBinding;
import com.offsec.nethunter.service.CompatCheckService;
import com.offsec.nethunter.service.NotificationChannelService;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.SharePrefTag;
import com.offsec.nethunter.utils.WatchUi;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;

public class ChrootManagerFragment extends Fragment {
    public static final String TAG = "ChrootManager";
    private static final String ARG_SECTION_NUMBER = "section_number";
    public static final String PRIMARY_IMAGE_SERVER = "kali.download";
    public static final String SECONDARY_IMAGE_SERVER = "image-nethunter.kali.org";
    private static final String IMAGE_DIRECTORY = "/nethunter-images/current/rootfs/";
    private static final String INVALID_PATH_REGEX = "^\\.(.*$)|^\\.\\.(.*$)|^/+(.*$)|^.*/+(.*$)|^$";
    private static final int IS_MOUNTED = 0;
    private static final int IS_UNMOUNTED = 1;
    private static final int NEED_TO_INSTALL = 2;
    /** Destructive confirmations count down from this while the button is held (STYLE.md). */
    private static final long HOLD_TO_CONFIRM_MS = 3000L;
    private static final int FIX_TIMEOUT_SECONDS = 180;

    private MenuProvider menuProvider;
    private boolean menuEnabled = true;
    private ChrootManagerBinding binding;
    /** Console memory the executor and RootCommand stream into; the view mirrors it. */
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private final Intent backPressedintent = new Intent();
    private SharedPreferences sharedPreferences;
    private ChrootManagerExecutor chrootManagerExecutor;
    public static boolean isExecutorRunning = false;
    private Context context;
    private Activity activity;
    private ActivityResultLauncher<Intent> restorePickerLauncher;
    private int currentChrootState = NEED_TO_INSTALL;

    private boolean ensureNhFilesAndBackupDir() {
        try {
            File nh = new File(NhPaths.APP_SD_FILES_PATH);
            File backups = new File(NhPaths.APP_NHFILES_BACKUP_PATH);
            boolean okNh = nh.exists() || nh.mkdirs();
            boolean okBk = backups.exists() || backups.mkdirs();
            if (!okNh || !okBk) {
                if (context != null) {
                    NhPaths.showMessage(context, getString(R.string.nh_chroot_storage_unavailable, backups.getAbsolutePath()));
                }
                return true;
            }
            return false;
        } catch (Throwable t) {
            if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_storage_error, String.valueOf(t.getMessage())));
            return true;
        }
    }

    private String defaultBackupFilename() {
        String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return "kali-chroot-backup-" + ts + ".tar.xz";
    }

    public static ChrootManagerFragment newInstance(int sectionNumber) {
        ChrootManagerFragment fragment = new ChrootManagerFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
        activity = getActivity();
    }

    @Override public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = ChrootManagerBinding.inflate(inflater, container, false);
        if (activity != null) {
            sharedPreferences = activity.getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        }
        return binding.getRoot();
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        // console: buffer-backed mirror; empty state until the first line lands
        binding.fChrootmanagerViewlogger.attachTo(consoleBuffer);
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines ->
                binding.fChrootmanagerEmpty.setVisibility(lines.isEmpty() ? View.VISIBLE : View.GONE));
        binding.fChrootmanagerEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.fChrootmanagerEmpty.setTitle(getString(R.string.nh_chroot_empty_title));
        binding.fChrootmanagerEmpty.setDetail(getString(R.string.nh_chroot_empty_detail));

        if (sharedPreferences != null) {
            binding.fChrootmanagerBasePathTv.append(sharedPreferences.getString(SharePrefTag.CHROOT_ARCH_SHAREPREF_TAG, NhPaths.ARCH_FOLDER));
        }

        if (!WatchUi.isWatch(requireContext())) {
            // edge-to-edge: the action bar keeps itself above the gesture area (TechRunBar pattern)
            ViewCompat.setOnApplyWindowInsetsListener(binding.fChrootmanagerActionbar, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                        getResources().getDimensionPixelSize(R.dimen.system_space_sm) + bars.bottom);
                return insets;
            });
        }

        setEditButton();
        setStopKaliButton();
        setStartKaliButton();
        setInstallChrootButton();
        setRemoveChrootButton();
        setAddMetaPkgButton();
        setBackupChrootButton();
        setRestoreChrootButton();

        // round screen: the status card yields its space to the console (legacy behavior)
        if (activity != null) {
            SharedPreferences sp = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
            if (sp.getBoolean("running_on_wearos", false)) {
                binding.fChrootmanagerViewholder.setVisibility(View.GONE);
            }
        }

        addOverflowMenu();

        restorePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        Uri fileUri = result.getData().getData();
                        if (context != null && fileUri != null) {
                            restoreFromPickedArchive(fileUri);
                        }
                    }
                }
        );
    }

    @Override public void onStart() {
        super.onStart();
        if (!isExecutorRunning) compatCheck();
        else {
            // an operation outlived the previous view (drawer nav mid-install);
            // take over as its listener so this view recovers when it ends
            setAllButtonEnable(false);
            barBusy(R.string.nh_chroot_bar_busy);
            reattachActiveExecutor();
        }
    }

    /** Adopts the in-flight operation: generic completion, state re-probed. */
    private void reattachActiveExecutor() {
        ChrootManagerExecutor active = ChrootManagerExecutor.getActiveInstance();
        if (active == null) return;
        active.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() { /* already running when we attached */ }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                compatCheck();
            }
        });
    }

    @Override public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        chrootManagerExecutor = null;
    }

    ////
    // Overflow menu
    ////

    private void addOverflowMenu() {
        if (getActivity() == null) return;
        MenuHost menuHost = getActivity();
        if (menuProvider != null) {
            menuHost.removeMenuProvider(menuProvider);
        }
        menuProvider = new MenuProvider() {
            @Override public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.chroot_manager, menu);
            }
            @Override public void onPrepareMenu(@NonNull Menu menu) {
                // busy operations disable the whole menu; backup also needs an installed chroot
                boolean idle = menuEnabled;
                MenuItem backup = menu.findItem(R.id.menu_backup_chroot);
                MenuItem restore = menu.findItem(R.id.menu_restore_chroot);
                MenuItem encryption = menu.findItem(R.id.menu_check_encryption);
                if (backup != null) backup.setEnabled(idle && currentChrootState != NEED_TO_INSTALL);
                if (restore != null) restore.setEnabled(idle);
                if (encryption != null) encryption.setEnabled(idle);
                MenuItem autostart = menu.findItem(R.id.menu_autostart_chroot);
                if (autostart != null) autostart.setChecked(sharedPreferences.getBoolean(SharePrefTag.CHROOT_AUTOSTART_SHAREPREF_TAG, true));
            }
            @Override public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
                int id = menuItem.getItemId();
                if (id == R.id.menu_check_encryption) {
                    probeEncryptionStatus();
                    return true;
                } else if (id == R.id.menu_backup_chroot) {
                    if (currentChrootState == IS_MOUNTED) unmountThen(ChrootManagerFragment.this::showBackupDialog);
                    else showBackupDialog();
                    return true;
                } else if (id == R.id.menu_restore_chroot) {
                    if (binding != null) binding.fChrootmanagerRestorechrootBtn.performClick();
                    return true;
                } else if (id == R.id.menu_autostart_chroot) {
                    boolean current = sharedPreferences.getBoolean(SharePrefTag.CHROOT_AUTOSTART_SHAREPREF_TAG, true);
                    sharedPreferences.edit().putBoolean(SharePrefTag.CHROOT_AUTOSTART_SHAREPREF_TAG, !current).apply();
                    if (activity != null) activity.invalidateOptionsMenu();
                    return true;
                }
                return false;
            }
        };
        menuHost.addMenuProvider(menuProvider, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    private void updateOptionsMenuState(boolean enabled) {
        menuEnabled = enabled;
        if (activity != null) activity.invalidateOptionsMenu();
    }

    ////
    // Encryption status + in-app chroot fixes (#408)
    ////

    /** Probes the crypto props off the main thread, then shows the status dialog. */
    private void probeEncryptionStatus() {
        if (activity == null) return;
        RootCommand.init(activity);
        RootCommand.run("getprop ro.crypto.state", "getprop ro.crypto.type",
                        "getprop ro.crypto.userdata_block", "getprop ro.boot.verifiedbootstate")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (state instanceof CommandState.Succeeded && result != null) {
                        String[] props = result.stdout.split("\n", -1);
                        showEncryptionStatusDialog(
                                prop(props, 0), prop(props, 1), prop(props, 2), prop(props, 3));
                    } else {
                        if (result != null) consoleBuffer.append("[-] " + result.describeFailure());
                        showEncryptionStatusDialog("", "", "", "");
                    }
                });
    }

    private static String prop(String[] props, int index) {
        return index < props.length && props[index] != null ? props[index].trim() : "";
    }

    private void showEncryptionStatusDialog(String state, String type, String userdata, String verity) {
        if (activity == null) return;
        String friendly;
        if ("encrypted".equalsIgnoreCase(state)) friendly = getString(R.string.nh_chroot_encryption_encrypted);
        else if ("unencrypted".equalsIgnoreCase(state)) friendly = getString(R.string.nh_chroot_encryption_unencrypted);
        else friendly = getString(R.string.nh_chroot_encryption_unknown);

        StringBuilder msg = new StringBuilder();
        msg.append(getString(R.string.nh_chroot_encryption_state, friendly)).append('\n');
        msg.append(getString(R.string.nh_chroot_encryption_prop_line, "ro.crypto.state", dashIfEmpty(state))).append('\n');
        msg.append(getString(R.string.nh_chroot_encryption_prop_line, "ro.crypto.type", dashIfEmpty(type))).append('\n');
        if (!isEmpty(userdata)) msg.append(getString(R.string.nh_chroot_encryption_prop_line, "userdata block", userdata)).append('\n');
        if (!isEmpty(verity)) msg.append(getString(R.string.nh_chroot_encryption_prop_line, "verified boot", verity)).append('\n');
        msg.append('\n').append(getString(R.string.nh_chroot_encryption_fde_note));

        new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_chroot_encryption_title)
                .setMessage(msg.toString().trim())
                .setPositiveButton(R.string.nh_chroot_apply_fixes, (dialog, which) -> applyChrootFixes())
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /**
     * Reapplies the encrypted-/data chroot fixes in app (the same set
     * CopyBootFilesExecutor.checkEncrypted() runs at first copy), streaming
     * into the console. The old "Fix" button handed bootkali_init to the
     * external terminal, which never touched encryption at all.
     */
    private void applyChrootFixes() {
        if (activity == null || binding == null) return;
        if (currentChrootState == NEED_TO_INSTALL) {
            consoleBuffer.append("[-] " + getString(R.string.nh_chroot_fixes_no_chroot));
            return;
        }
        RootCommand.init(activity);
        setAllButtonEnable(false);
        barBusy(R.string.nh_chroot_bar_fixing);
        RootCommand.run("getprop ro.crypto.state", "getprop ro.crypto.type",
                        "mount | grep ' /data ' || true")
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (state instanceof CommandState.Succeeded && result != null) {
                        runChrootFixes(isEncryptedData(result.stdout));
                    } else {
                        fixesFinished(result != null ? result.describeFailure()
                                : getString(R.string.nh_chroot_bar_failed));
                    }
                });
    }

    /** Same signals CopyBootFilesExecutor.isDeviceEncrypted() uses. */
    private static boolean isEncryptedData(String probeOutput) {
        String[] lines = probeOutput.split("\n", -1);
        String state = prop(lines, 0);
        String type = prop(lines, 1);
        StringBuilder mount = new StringBuilder();
        for (int i = 2; i < lines.length; i++) mount.append(lines[i]).append(' ');
        String dataMount = mount.toString();
        boolean propEncrypted = "encrypted".equalsIgnoreCase(state);
        boolean fbe = "file".equalsIgnoreCase(type);
        boolean mountHints = dataMount.contains("dm-crypt") || dataMount.contains("fscrypt")
                || dataMount.contains("fileencryption") || dataMount.contains("inlinecrypt");
        return propEncrypted || fbe || mountHints;
    }

    private void runChrootFixes(boolean encrypted) {
        List<String> script = new ArrayList<>();
        script.add("echo '[*] Applying Android compatibility fixes inside the chroot'");
        script.add("fails=0");
        addFixStep(script, "Ensuring /tmp and /var/tmp are writable",
                "mkdir -p /tmp /var/tmp && chmod 1777 /tmp /var/tmp",
                "tmp directories are ready");
        addFixStep(script, "Installing the TMPDIR export in /etc/profile.d",
                "mkdir -p /etc/profile.d && printf '%s\\n' 'export TMPDIR=/tmp' > /etc/profile.d/99-android-tmpdir.sh && chmod 644 /etc/profile.d/99-android-tmpdir.sh",
                "TMPDIR export installed");
        addFixStep(script, "Ensuring TMPDIR in /root/.profile",
                "grep -qxF 'export TMPDIR=/tmp' /root/.profile || echo 'export TMPDIR=/tmp' >> /root/.profile",
                "/root/.profile covers TMPDIR");
        if (encrypted) {
            script.add("echo '[*] /data is encrypted; applying encrypted-storage fixes'");
            addFixStep(script, "Disabling the APT sandbox",
                    "mkdir -p /etc/apt/apt.conf.d && printf '%s\\n' 'APT::Sandbox::User \"root\";' > /etc/apt/apt.conf.d/01-android-nosandbox",
                    "APT sandbox disabled");
            addFixStep(script, "Ensuring _apt can reach the network",
                    "GN=$(getent group 3003 | cut -d: -f1 || true); "
                            + "if [ -z \"$GN\" ]; then "
                            + "  if getent group aid_inet >/dev/null 2>&1; then GN=aid_inet; else groupadd -g 3003 -o aid_inet || true; fi; "
                            + "fi; "
                            + "if id -u _apt >/dev/null 2>&1; then usermod -a -G \"$GN\" _apt || true; fi",
                    "_apt is in an inet-capable group");
            addFixStep(script, "Patching pam_keyinit for Android",
                    "ls /etc/pam.d/* >/dev/null 2>&1 && sed -i 's/pam_keyinit\\.so/& # disabled on Android/' /etc/pam.d/*",
                    "pam_keyinit patched");
            script.add("getent group 3003 || getent group aid_inet || true");
            script.add("id _apt || true");
            script.add("grep -m1 'APT::Sandbox::User' /etc/apt/apt.conf.d/01-android-nosandbox || true");
        } else {
            script.add("echo '[i] /data is not encrypted; skipping encrypted-storage fixes'");
        }
        script.add("exit $fails");

        RootCommand.runChroot(FIX_TIMEOUT_SECONDS, consoleBuffer, script.toArray(new String[0]))
                .observe(getViewLifecycleOwner(), state -> {
                    if (state.isRunning()) return;
                    if (state instanceof CommandState.Succeeded) {
                        barStatus(TechStatus.ON, getString(R.string.nh_chroot_fixes_done));
                        setAllButtonEnable(true);
                    } else {
                        CommandResult result = state.result();
                        fixesFinished(result != null ? result.describeFailure() : "failed");
                    }
                });
    }

    /** One advisory fix step: echo what it is doing, run it, report honestly on failure. */
    private static void addFixStep(List<String> script, String doing, String command, String done) {
        script.add("echo '[*] " + doing + "'");
        script.add("{ " + command + "; } && echo '[+] " + done + "' || { echo '[-] failed: " + doing + "'; fails=1; }");
    }

    private void fixesFinished(String failure) {
        consoleBuffer.append("[-] " + failure);
        barFailed();
        setAllButtonEnable(true);
    }

    ////
    // State plumbing: everything below reads the probed chroot state
    ////

    private void compatCheck() {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.CHECK_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                // No top progress line here: CHECK_CHROOT never reports determinate
                // progress, and its indeterminate accent bar under the status card
                // read as a stray teal hairline on every screen entry. The run bar
                // (spinner + "Checking…") already carries this busy state.
                broadcastBackPressedIntent(false);
                barBusy(R.string.nh_chroot_bar_checking);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                hideProgress();
                broadcastBackPressedIntent(true);
                setChrootStateUi(resultCode);
                setAllButtonEnable(true);
                if (context != null) context.startService(new Intent(context, CompatCheckService.class).putExtra("RESULTCODE", resultCode));
                if (activity != null) activity.invalidateOptionsMenu();
            }
        });
        chrootManagerExecutor.execute(consoleBuffer,
                sharedPreferences != null ? sharedPreferences.getString(SharePrefTag.CHROOT_PATH_SHAREPREF_TAG, "") : "");
    }

    /** The single place the probed state becomes UI: status row, bar word, action buttons. */
    private void setChrootStateUi(int mode) {
        if (binding == null) return;
        currentChrootState = mode;
        if (mode == IS_MOUNTED) {
            binding.fChrootmanagerMountStatus.setStatus(TechStatus.ON, getString(R.string.running));
            barStatus(TechStatus.ON, getString(R.string.running));
        } else if (mode == IS_UNMOUNTED) {
            binding.fChrootmanagerMountStatus.setStatus(TechStatus.OFF, getString(R.string.stopped));
            barStatus(TechStatus.OFF, getString(R.string.stopped));
        } else {
            binding.fChrootmanagerMountStatus.setStatus(TechStatus.OFF, getString(R.string.not_yet_installed));
            barStatus(TechStatus.OFF, getString(R.string.not_yet_installed));
            // the banner replaces an empty console only — a failed install's
            // output stays as the evidence of what went wrong
            if (consoleBuffer.snapshot().isEmpty()) showBanner();
        }
        setButtonVisibility(mode);
    }

    private void showBanner() {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.ISSUE_BANNER);
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer, getResources().getString(R.string.aboutchroot));
    }

    private void setButtonVisibility(int MODE) {
        if (binding == null) return;
        boolean iswatch = isWatchBuild();
        switch (MODE) {
            case IS_MOUNTED:
                binding.fChrootmanagerMountBtn.setVisibility(View.GONE);
                binding.fChrootmanagerUnmountBtn.setVisibility(View.VISIBLE);
                binding.fChrootmanagerInstallBtn.setVisibility(View.GONE);
                // the metapackage sheet and bar backup/restore are phone-only; watch keeps them in the menu
                binding.fChrootmanagerAddmetapkgBtn.setVisibility(iswatch ? View.GONE : View.VISIBLE);
                binding.fChrootmanagerBackupchrootBtn.setVisibility(iswatch ? View.GONE : View.VISIBLE);
                binding.fChrootmanagerRestorechrootBtn.setVisibility(iswatch ? View.GONE : View.VISIBLE);
                binding.fChrootmanagerRemovechrootBtn.setVisibility(View.GONE);
                break;
            case IS_UNMOUNTED:
                binding.fChrootmanagerMountBtn.setVisibility(View.VISIBLE);
                binding.fChrootmanagerUnmountBtn.setVisibility(View.GONE);
                binding.fChrootmanagerInstallBtn.setVisibility(View.GONE);
                binding.fChrootmanagerAddmetapkgBtn.setVisibility(View.GONE);
                binding.fChrootmanagerBackupchrootBtn.setVisibility(View.GONE);
                binding.fChrootmanagerRestorechrootBtn.setVisibility(View.GONE);
                binding.fChrootmanagerRemovechrootBtn.setVisibility(View.VISIBLE);
                break;
            case NEED_TO_INSTALL:
            default:
                binding.fChrootmanagerMountBtn.setVisibility(View.GONE);
                binding.fChrootmanagerUnmountBtn.setVisibility(View.GONE);
                binding.fChrootmanagerInstallBtn.setVisibility(View.VISIBLE);
                binding.fChrootmanagerAddmetapkgBtn.setVisibility(View.GONE);
                binding.fChrootmanagerBackupchrootBtn.setVisibility(View.GONE);
                binding.fChrootmanagerRestorechrootBtn.setVisibility(View.GONE);
                binding.fChrootmanagerRemovechrootBtn.setVisibility(View.GONE);
                break;
        }
    }

    private boolean isWatchBuild() {
        if (activity == null) return false;
        SharedPreferences sp = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        return sp.getBoolean("running_on_wearos", false);
    }

    private void setAllButtonEnable(boolean isEnable) {
        if (binding == null) return;
        binding.fChrootmanagerMountBtn.setEnabled(isEnable);
        binding.fChrootmanagerUnmountBtn.setEnabled(isEnable);
        binding.fChrootmanagerInstallBtn.setEnabled(isEnable);
        binding.fChrootmanagerAddmetapkgBtn.setEnabled(isEnable);
        binding.fChrootmanagerRemovechrootBtn.setEnabled(isEnable);
        binding.fChrootmanagerBackupchrootBtn.setEnabled(isEnable);
        binding.fChrootmanagerRestorechrootBtn.setEnabled(isEnable);
    }

    private void showProgress(int progress) {
        if (binding == null) return;
        binding.fChrootmanagerProgress.setVisibility(View.VISIBLE);
        if (progress < 0) {
            binding.fChrootmanagerProgress.setIndeterminate(true);
        } else {
            binding.fChrootmanagerProgress.setIndeterminate(false);
            binding.fChrootmanagerProgress.setMax(100);
            binding.fChrootmanagerProgress.setProgress(progress);
        }
    }

    private void hideProgress() {
        if (binding != null) binding.fChrootmanagerProgress.setVisibility(View.GONE);
    }

    ////
    // Action bar status (busy spinner, dot + word) — state, never button text
    ////

    private void barBusy(@StringRes int labelRes) {
        if (binding == null) return;
        // The bar never reads as empty (vision pass defect: no buttons at all
        // while "Checking chroot state…" ran). Deliberate: show the last known
        // state's button set — the install default until the first probe lands
        // — but disabled. Enabled again when the state re-probes; a button that
        // acts on a stale state is worse than a visibly resting one.
        setButtonVisibility(currentChrootState);
        setAllButtonEnable(false);
        binding.fChrootmanagerBarSpinner.setVisibility(View.VISIBLE);
        binding.fChrootmanagerBarDot.setVisibility(View.GONE);
        binding.fChrootmanagerBarText.setText(labelRes);
    }

    private void barStatus(TechStatus status, CharSequence text) {
        if (binding == null) return;
        binding.fChrootmanagerBarSpinner.setVisibility(View.GONE);
        binding.fChrootmanagerBarDot.setVisibility(View.VISIBLE);
        ViewCompat.setBackgroundTintList(binding.fChrootmanagerBarDot,
                android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(binding.fChrootmanagerBarDot.getContext(), status.colorRes)));
        binding.fChrootmanagerBarText.setText(text);
    }

    private void barFailed() {
        barStatus(TechStatus.ERROR, getString(R.string.nh_chroot_bar_failed));
    }

    private void onOperationPrepare(boolean keepScreenOn, @Nullable String notificationAction) {
        showProgress(-1);
        if (activity != null && keepScreenOn) {
            activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (context != null && notificationAction != null) {
            context.startService(new Intent(context, NotificationChannelService.class).setAction(notificationAction));
        }
        broadcastBackPressedIntent(false);
        setAllButtonEnable(false);
    }

    private void onOperationFinished(boolean keepScreenOn) {
        hideProgress();
        if (activity != null && keepScreenOn) {
            activity.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        broadcastBackPressedIntent(true);
        setAllButtonEnable(true);
    }

    private void broadcastBackPressedIntent(Boolean isEnabled) {
        if (context == null) return;
        String pkg = context.getPackageName();
        backPressedintent.setAction(pkg + ".BACKPRESSED");
        backPressedintent.putExtra("isEnable", isEnabled);
        context.sendBroadcast(backPressedintent);
        updateOptionsMenuState(isEnabled);
    }

    ////
    // Actions
    ////

    private void setStartKaliButton() {
        binding.fChrootmanagerMountBtn.setOnClickListener(v -> {
            chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.MOUNT_CHROOT);
            chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
                @Override public void onExecutorPrepare() {
                    onOperationPrepare(false, null);
                    barBusy(R.string.nh_chroot_bar_mounting);
                }
                @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
                @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                    if (binding == null) return;
                    onOperationFinished(false);
                    if (resultCode == 0) {
                        compatCheck();
                        if (context != null) context.startService(new Intent(context, NotificationChannelService.class).setAction(NotificationChannelService.USENETHUNTER));
                    } else {
                        barFailed();
                    }
                }
            });
            consoleBuffer.clear();
            chrootManagerExecutor.execute(consoleBuffer);
        });
    }

    private void setStopKaliButton() {
        binding.fChrootmanagerUnmountBtn.setOnClickListener(v -> {
            chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.UNMOUNT_CHROOT);
            chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
                @Override public void onExecutorPrepare() {
                    onOperationPrepare(false, null);
                    barBusy(R.string.nh_chroot_bar_unmounting);
                }
                @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
                @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                    if (binding == null) return;
                    onOperationFinished(false);
                    if (resultCode == 0) {
                        compatCheck();
                    } else {
                        barFailed();
                    }
                }
            });
            consoleBuffer.clear();
            chrootManagerExecutor.execute(consoleBuffer);
        });
    }

    /** Menu backup on a mounted chroot quiets the filesystem first. */
    private void unmountThen(Runnable after) {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.UNMOUNT_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(false, null);
                barBusy(R.string.nh_chroot_bar_unmounting);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(false);
                if (resultCode == 0) {
                    compatCheck();
                    after.run();
                } else {
                    barFailed();
                }
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer);
    }

    private void setInstallChrootButton() {
        binding.fChrootmanagerInstallBtn.setOnClickListener(v -> {
            // First-level choice: Download latest image or install from local storage
            CharSequence[] topOptions = new CharSequence[] {
                    getString(R.string.chrootmgr_download_latest),
                    getString(R.string.chrootmgr_install_from_local_storage)
            };
            new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                    .setTitle(R.string.installkalichrootbutton)
                    .setItems(topOptions, (dialog, whichTop) -> {
                        if (whichTop == 0) {
                            new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                                    .setTitle(R.string.nh_chroot_select_image)
                                    .setItems(getResources().getStringArray(R.array.nh_chroot_image_variants), (d2, which) -> {
                                        String arch = getDeviceArch();
                                        String type = (which == 0) ? "minimal" : "full";
                                        String fileName = "kali-nethunter-rootfs-" + type + "-" + arch + ".tar.xz";
                                        // Ensure backup dir exists, and use it as download destination
                                        if (ensureNhFilesAndBackupDir()) return;
                                        File downloadDir = new File(NhPaths.APP_NHFILES_BACKUP_PATH);
                                        File target = new File(downloadDir, fileName);
                                        Runnable run = () -> startDownloadAndRestoreChroot(fileName, downloadDir, type, arch);
                                        if (target.exists()) {
                                            new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                                                    .setTitle(R.string.nh_chroot_overwrite_title)
                                                    .setMessage(R.string.nh_chroot_overwrite_message)
                                                    .setPositiveButton(R.string.nh_chroot_overwrite_confirm, (dd, w) -> run.run())
                                                    .setNegativeButton(R.string.cancel, null)
                                                    .show();
                                        } else run.run();
                                    })
                                    .show();
                        } else {
                            if (binding != null) binding.fChrootmanagerRestorechrootBtn.performClick();
                        }
                    })
                    .show();
        });
    }

    private void startDownloadAndRestoreChroot(String fileName, File downloadDir, String type, String arch) {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.DOWNLOAD_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(true, null);
                barBusy(R.string.nh_chroot_bar_downloading);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                if (resultCode == 0) {
                    restoreChrootImage(new File(downloadDir, fileName).getAbsolutePath());
                } else {
                    // the console holds the server/IO details; no false success
                    barFailed();
                }
            }
        });
        consoleBuffer.clear();
        String imagePath = IMAGE_DIRECTORY + fileName;
        try {
            chrootManagerExecutor.execute(
                    consoleBuffer,
                    PRIMARY_IMAGE_SERVER,
                    imagePath,
                    new File(downloadDir, fileName).getAbsolutePath()
            );
        } catch (Exception e) {
            hideProgress();
            if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_error, String.valueOf(e.getMessage())));
        }
    }

    private void restoreChrootImage(String imagePath) {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.INSTALL_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(true, NotificationChannelService.INSTALLING);
                barBusy(R.string.nh_chroot_bar_restoring);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                if (resultCode == 0) {
                    if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_restore_done));
                    compatCheck();
                } else {
                    barFailed();
                }
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer, imagePath, NhPaths.CHROOT_PATH());
    }

    ////
    // Remove chroot: two confirmations, the second one holds to confirm
    ////

    private void setRemoveChrootButton() {
        binding.fChrootmanagerRemovechrootBtn.setOnClickListener(v ->
                new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                        .setTitle(R.string.nh_chroot_remove_title)
                        .setMessage(getString(R.string.nh_chroot_remove_message, NhPaths.CHROOT_PATH()))
                        .setPositiveButton(R.string.chroot_manager_remove, (d, i) -> confirmRemoveChroot())
                        .setNegativeButton(R.string.cancel, null)
                        .show());
    }

    private void confirmRemoveChroot() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_chroot_last_chance)
                .setMessage(R.string.nh_chroot_remove_confirm_message)
                .setPositiveButton(R.string.delete, null)   // armed with hold-to-confirm below
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> armHoldToConfirm(dialog, AlertDialog.BUTTON_POSITIVE,
                getString(R.string.delete), this::removeChroot));
        dialog.show();
    }

    private void removeChroot() {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.REMOVE_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(false, null);
                barBusy(R.string.nh_chroot_bar_removing);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(false);
                compatCheck();
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer);
    }

    /**
     * Destructive-button guard (STYLE.md): the label counts down from 3 s while
     * held; a plain tap only hints. Screen-reader users (touch exploration)
     * confirm with a tap instead — a hold gesture is not expressible there.
     */
    private void armHoldToConfirm(AlertDialog dialog, int whichButton, String label, Runnable onConfirmed) {
        Button button = dialog.getButton(whichButton);
        if (button == null) return;
        Context ctx = button.getContext();
        Handler handler = new Handler(Looper.getMainLooper());
        final long[] heldSince = {0L};
        final boolean[] fired = {false};
        String idleLabel = getString(R.string.nh_chroot_hold_suffix, label, (int) (HOLD_TO_CONFIRM_MS / 1000L));
        button.setText(idleLabel);

        final Runnable[] ticker = new Runnable[1];
        ticker[0] = new Runnable() {
            @Override public void run() {
                if (heldSince[0] == 0L || fired[0]) return;
                long elapsed = SystemClock.elapsedRealtime() - heldSince[0];
                if (elapsed >= HOLD_TO_CONFIRM_MS) {
                    fired[0] = true;
                    dialog.dismiss();
                    onConfirmed.run();
                    return;
                }
                int remain = (int) Math.ceil((HOLD_TO_CONFIRM_MS - elapsed) / 1000.0);
                button.setText(getString(R.string.nh_chroot_hold_suffix, label, Math.max(remain, 1)));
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
                    break;
                default:
                    break;
            }
            return false;
        });

        button.setOnClickListener(v -> {
            if (fired[0]) return;
            AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null && am.isEnabled() && am.isTouchExplorationEnabled()) {
                fired[0] = true;
                dialog.dismiss();
                onConfirmed.run();
                return;
            }
            NhPaths.showMessage(ctx, getString(R.string.nh_chroot_hold_hint));
        });
    }

    ////
    // Restore: picker + the replace-existing path (two confirmations, second holds)
    ////

    private void setRestoreChrootButton() {
        binding.fChrootmanagerRestorechrootBtn.setOnClickListener(v -> {
            File targetDir = new File(NhPaths.CHROOT_PATH());
            boolean hasContent = targetDir.exists() && targetDir.isDirectory() && targetDir.listFiles() != null && Objects.requireNonNull(targetDir.listFiles()).length > 0;
            if (hasContent) {
                confirmRestoreOverExisting();
            } else {
                launchRestorePicker();
            }
        });
    }

    private void confirmRestoreOverExisting() {
        new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_chroot_restore_replace_title)
                .setMessage(R.string.nh_chroot_restore_replace_message)
                .setPositiveButton(R.string.nh_chroot_restore_remove_continue, (d, i) -> {
                    AlertDialog second = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                            .setTitle(R.string.nh_chroot_last_chance)
                            .setMessage(R.string.nh_chroot_restore_confirm_message)
                            .setPositiveButton(R.string.nh_chroot_restore_remove_continue, null)
                            .setNegativeButton(R.string.cancel, null)
                            .create();
                    second.setOnShowListener(dd -> armHoldToConfirm(second, AlertDialog.BUTTON_POSITIVE,
                            getString(R.string.nh_chroot_restore_remove_continue), this::removeExistingChrootForRestore));
                    second.show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void removeExistingChrootForRestore() {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.REMOVE_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(true, null);
                barBusy(R.string.nh_chroot_bar_removing);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                if (resultCode == 0) {
                    if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_restore_picker_hint));
                    launchRestorePicker();
                } else {
                    barFailed();
                }
                compatCheck();
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer);
    }

    private void launchRestorePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/x-xz", "application/gzip", "application/x-gtar", "application/x-tar"});
        restorePickerLauncher.launch(intent);
    }

    private void restoreFromPickedArchive(Uri fileUri) {
        String pickedName = getDisplayNameFromUri(context, fileUri);
        if (pickedName == null || !(pickedName.endsWith(".tar.xz") || pickedName.endsWith(".tar.gz"))) {
            NhPaths.showMessage(context, getString(R.string.nh_chroot_archive_invalid));
            return;
        }
        // Ensure external folders exist first
        if (ensureNhFilesAndBackupDir()) return;
        File outFile = new File(NhPaths.APP_NHFILES_BACKUP_PATH, pickedName);
        if (sharedPreferences != null) {
            sharedPreferences.edit().putString(SharePrefTag.CHROOT_DEFAULT_BACKUP_SHAREPREF_TAG, outFile.getAbsolutePath()).apply();
        }
        restoreChrootImageFrom(outFile.getAbsolutePath());
    }

    private void restoreChrootImageFrom(String imagePath) {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.INSTALL_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(true, NotificationChannelService.INSTALLING);
                barBusy(R.string.nh_chroot_bar_restoring);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                if (resultCode == 0) {
                    if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_restore_done));
                    compatCheck();
                    if (binding != null) binding.fChrootmanagerMountBtn.performClick();
                } else {
                    barFailed();
                }
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer, imagePath, NhPaths.CHROOT_PATH());
    }

    ////
    // Backup
    ////

    private void setBackupChrootButton() {
        binding.fChrootmanagerBackupchrootBtn.setOnClickListener(v -> showBackupDialog());
    }

    private void showBackupDialog() {
        if (activity == null || sharedPreferences == null) return;
        TextInputLayout input = techPathInput(getString(R.string.nh_chroot_backup_field_label),
                sharedPreferences.getString(SharePrefTag.CHROOT_DEFAULT_BACKUP_SHAREPREF_TAG,
                        new File(NhPaths.APP_NHFILES_BACKUP_PATH, defaultBackupFilename()).getAbsolutePath()));
        LinearLayout body = dialogBody(input);

        AlertDialog ad = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_chroot_backup_title)
                .setMessage(getString(R.string.nh_chroot_backup_message, NhPaths.CHROOT_PATH()))
                .setView(body)
                .setPositiveButton(R.string.chroot_manager_backup, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        ad.setOnShowListener(d -> ad.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String out = input.getEditText().getText().toString();
            sharedPreferences.edit().putString(SharePrefTag.CHROOT_DEFAULT_BACKUP_SHAREPREF_TAG, out).apply();
            ad.dismiss();
            if (new File(out).exists()) {
                new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                        .setTitle(R.string.nh_chroot_overwrite_title)
                        .setMessage(R.string.nh_chroot_overwrite_message)
                        .setPositiveButton(R.string.nh_chroot_overwrite_confirm, (d1, i1) -> runBackup(out))
                        .setNegativeButton(R.string.cancel, null)
                        .show();
            } else runBackup(out);
        }));
        ad.show();
    }

    private void runBackup(String out) {
        chrootManagerExecutor = new ChrootManagerExecutor(ChrootManagerExecutor.BACKUP_CHROOT);
        chrootManagerExecutor.setListener(new ChrootManagerExecutor.ChrootManagerExecutorListener() {
            @Override public void onExecutorPrepare() {
                onOperationPrepare(true, NotificationChannelService.BACKINGUP);
                barBusy(R.string.nh_chroot_bar_backing_up);
            }
            @Override public void onExecutorProgressUpdate(int progress) { showProgress(progress); }
            @Override public void onExecutorFinished(int resultCode, ArrayList<String> resultString) {
                if (binding == null) return;
                onOperationFinished(true);
                if (resultCode == 0) {
                    if (context != null) NhPaths.showMessage(context, getString(R.string.nh_chroot_backup_done));
                } else {
                    barFailed();
                }
            }
        });
        consoleBuffer.clear();
        chrootManagerExecutor.execute(consoleBuffer, NhPaths.CHROOT_PATH(), out);
    }

    ////
    // Chroot path
    ////

    private void setEditButton() {
        if (activity == null || sharedPreferences == null) return;
        binding.fChrootmanagerBasePathTv.setOnClickListener(v -> showChrootPathDialog());
    }

    private void showChrootPathDialog() {
        TextInputLayout input = techPathInput(getString(R.string.nh_chroot_path_field_label),
                sharedPreferences.getString(SharePrefTag.CHROOT_ARCH_SHAREPREF_TAG, ""));

        LinearLayout body = dialogBody(input);
        MaterialTextView available = new MaterialTextView(activity);
        TextViewCompat.setTextAppearance(available, R.style.Tech_Text_Mono);
        available.setText(String.format(getString(R.string.list_of_available_folders), NhPaths.NH_SYSTEM_PATH));
        File chrootDir = new File(NhPaths.NH_SYSTEM_PATH);
        File[] files = chrootDir.listFiles();
        int idx = 0;
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory() && !f.getName().equals("kalifs")) {
                    available.append("    " + (++idx) + ". " + f.getName() + "\n");
                }
            }
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin = getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        body.addView(available, lp);

        AlertDialog ad = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_chroot_path_title)
                .setMessage(getString(R.string.nh_chroot_path_prefix_message, NhPaths.NH_SYSTEM_PATH + "/"))
                .setView(body)
                .setPositiveButton(R.string.nh_chroot_apply, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        ad.setOnShowListener(d -> ad.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = input.getEditText().getText().toString();
            if (name.matches(INVALID_PATH_REGEX)) {
                NhPaths.showMessage(activity, getString(R.string.nh_chroot_path_invalid));
                return;
            }
            NhPaths.ARCH_FOLDER = name;
            if (binding != null) {
                binding.fChrootmanagerBasePathTv.setText(getString(R.string.data_local_nhsystem) + NhPaths.ARCH_FOLDER);
            }
            sharedPreferences.edit().putString(SharePrefTag.CHROOT_ARCH_SHAREPREF_TAG, NhPaths.ARCH_FOLDER).apply();
            sharedPreferences.edit().putString(SharePrefTag.CHROOT_PATH_SHAREPREF_TAG, NhPaths.CHROOT_PATH()).apply();
            ad.dismiss();
            // relink off the main thread, then re-probe once it landed
            RootCommand.init(activity);
            RootCommand.run("ln -sfn " + NhPaths.CHROOT_PATH() + " " + NhPaths.CHROOT_SYMLINK_PATH)
                    .observe(getViewLifecycleOwner(), state -> {
                        if (state instanceof CommandState.Failed && state.result() != null) {
                            consoleBuffer.append("[-] " + state.result().describeFailure());
                            barFailed();
                        }
                        if (!(state instanceof CommandState.Running)) compatCheck();
                    });
        }));
        ad.show();
    }

    /** Law-styled sharp input (gallery form pattern) built in code for the path dialogs. */
    private TextInputLayout techPathInput(String label, String current) {
        Context ctx = binding != null ? binding.getRoot().getContext() : requireContext();
        TextInputLayout layout = new TextInputLayout(ctx, null,
                com.google.android.material.R.attr.textInputOutlinedStyle);
        layout.setBoxBackgroundColor(ContextCompat.getColor(ctx, R.color.system_card_button_bg));
        // Same 8dp control radius every XML field uses (was hand-set 0dp,
        // making these dialogs' fields squarer than every screen field).
        float fieldRadius = ctx.getResources().getDimension(R.dimen.nh_ui_corner_sharp);
        layout.setBoxCornerRadii(fieldRadius, fieldRadius, fieldRadius, fieldRadius);
        layout.setBoxStrokeColor(ContextCompat.getColor(ctx, R.color.md_theme_dark_outlineVariant));
        layout.setHintTextAppearance(R.style.Tech_Text_Label);
        layout.setHintTextColor(android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.system_tab_text)));
        layout.setHint(label);
        TextInputEditText edit = new TextInputEditText(ctx);
        edit.setText(current);
        edit.setSingleLine();
        edit.setTypeface(Typeface.MONOSPACE);   // paths are machine text
        layout.addView(edit, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return layout;
    }

    private LinearLayout dialogBody(View input) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setLayoutParams(new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        int pad = getResources().getDimensionPixelSize(R.dimen.system_space_md);
        int padSm = getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        body.setPadding(pad, padSm, pad, 0);
        body.addView(input, new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        return body;
    }

    ////
    // Metapackages bottom sheet
    ////

    private void setAddMetaPkgButton() {
        binding.fChrootmanagerAddmetapkgBtn.setOnClickListener(v -> {
            if (activity == null) return;
            ChrootMetapackagesBottomsheetBinding sheetBinding = ChrootMetapackagesBottomsheetBinding
                    .inflate(activity.getLayoutInflater(), (ViewGroup) activity.findViewById(android.R.id.content), false);

            // package rows from the array — machine identifiers, mono per the law
            String[] packages = getResources().getStringArray(R.array.nh_chroot_metapackages);
            for (int i = 0; i < packages.length; i++) {
                MaterialCheckBox cb = new MaterialCheckBox(activity);
                cb.setText(packages[i]);
                cb.setChecked(i == 0);
                TextViewCompat.setTextAppearance(cb, R.style.Tech_Text_Mono);
                cb.setTypeface(Typeface.MONOSPACE);
                cb.setMinHeight(getResources().getDimensionPixelSize(R.dimen.system_touch_target));
                cb.setButtonTintList(ContextCompat.getColorStateList(activity, R.color.tech_checkbox_tint));
                sheetBinding.metapackageLinearLayout.addView(cb,
                        new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
            }

            sheetBinding.metapackagesWeb.setOnClickListener(v1 -> {
                Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://tools.kali.org/kali-metapackages"));
                startActivity(browserIntent);
            });

            final BottomSheetDialog dialog = new BottomSheetDialog(activity,
                    com.google.android.material.R.style.ThemeOverlay_Material3_BottomSheetDialog);
            dialog.setContentView(sheetBinding.getRoot());

            sheetBinding.metaCancelBtn.setOnClickListener(x -> dialog.dismiss());
            sheetBinding.metaInstallBtn.setOnClickListener(x -> {
                StringBuilder sb = new StringBuilder();
                LinearLayout list = sheetBinding.metapackageLinearLayout;
                for (int i = 0; i < list.getChildCount(); i++) {
                    View child = list.getChildAt(i);
                    if (child instanceof MaterialCheckBox && ((MaterialCheckBox) child).isChecked()) {
                        CharSequence txt = ((MaterialCheckBox) child).getText();
                        if (txt != null && txt.length() > 0) sb.append(txt).append(' ');
                    }
                }
                if (sb.length() == 0) {
                    NhPaths.showMessage(context, getString(R.string.nh_chroot_meta_none_selected));
                    return;
                }
                try {
                    run_cmd("apt update && apt install " + sb.toString().trim() + " -y && echo \""
                            + getString(R.string.nh_chroot_meta_terminal_done) + "\\n\"");
                    dialog.dismiss();
                } catch (Exception e) {
                    NhPaths.showMessage(context, getString(R.string.toast_install_terminal));
                }
            });

            dialog.show();
        });
    }

    ////
    // Helpers
    ////

    private boolean isEmpty(String s) { return s == null || s.trim().isEmpty(); }

    private String dashIfEmpty(String s) { return isEmpty(s) ? "-" : s; }

    private String getDeviceArch() {
        String abi = (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) ? Build.SUPPORTED_ABIS[0] : "arm64";
        if (abi.contains("arm64")) return "arm64";
        if (abi.contains("armeabi")) return "armhf";
        return "arm64";
    }

    private String getDisplayNameFromUri(Context ctx, Uri uri) {
        try (Cursor cursor = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx != -1) return cursor.getString(idx);
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    ////
    // Bridge side functions
    ////

    public void run_cmd(String cmd) {
        @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        activity.startActivity(intent);
    }
}
