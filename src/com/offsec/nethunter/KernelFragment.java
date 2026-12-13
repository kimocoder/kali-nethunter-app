package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.KernelBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.viewmodels.KernelViewModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class KernelFragment extends Fragment implements MenuProvider {

    public static final String TAG = "KernelFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    private static final String KERNEL_URL = "https://gitlab.com/yesimxev/kali-nethunter-kernels/-/raw/main/";
    private static final String REPO_URL = "https://nethunter.kali.org/kernels.html";

    /** STYLE.md: kernel flash is destructive, so the confirm button holds 3 s. */
    private static final long HOLD_TO_CONFIRM_MS = 3000L;

    // SettingsFragment writes this pair; the flash routes to the in-app terminal
    // only when the user asked for it there.
    private static final String PREF_FILE = "com.offsec.nethunter";
    private static final String PREF_INAPP_TERMINAL = "inapp_terminal_enabled";

    @Nullable
    private KernelBinding binding;
    @Nullable
    private KernelViewModel model;
    @Nullable
    private ActivityResultLauncher<Intent> filePickerLauncher;
    @Nullable
    private ArrayAdapter<String> repoAdapter;

    public static KernelFragment newInstance(int sectionNumber) {
        KernelFragment fragment = new KernelFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        filePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (binding == null || model == null) return;
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                            && result.getData().getData() != null) {
                        String filePath = resolveStoragePath(result.getData().getData());
                        if (filePath == null) {
                            // A silent wrong path would flash the wrong thing later
                            model.getConsole().append(getString(R.string.nh_kernel_pick_unresolvable));
                            setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_failed));
                        } else {
                            binding.kernelpath.setText(filePath);
                        }
                    }
                });
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = KernelBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        model = new ViewModelProvider(this).get(KernelViewModel.class);
        // Idempotent; the shared runner only needs an app context once.
        RootCommand.init(requireContext());
        requireActivity().addMenuProvider(this, getViewLifecycleOwner());

        wireInsets();
        wireDeviceDetails();
        wireRepoList();
        wireCheckButton();
        wireBrowseButton();
        wireRunBar();
        wireConsole();

        // First run: explain what this screen does before anyone flashes anything
        SharedPreferences prefs = requireActivity().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        if (prefs.getBoolean("kernel_first_run", true)) {
            showKernelDescription();
            prefs.edit().putBoolean("kernel_first_run", false).apply();
        }

        startInitialWork();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        repoAdapter = null;
        super.onDestroyView();
    }

    @Override
    public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
        menuInflater.inflate(R.menu.kernel, menu);
    }

    @Override
    public boolean onMenuItemSelected(@NonNull MenuItem menuItem) {
        if (menuItem.getItemId() == R.id.kernel_info) {
            showKernelDescription();
            return true;
        }
        return false;
    }

    ////
    // Wiring
    ////

    private void wireInsets() {
        // Edge-to-edge: toolbar on top; the run bar applies its own bottom inset.
        ViewCompat.setOnApplyWindowInsetsListener(requireView(), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(0, bars.top, 0, 0);
            return insets;
        });
    }

    /** Real Build.* values on status rows; no hints standing in for data. */
    private void wireDeviceDetails() {
        if (binding == null) return;
        binding.device.setStatus(TechStatus.UNKNOWN, Build.MODEL);
        binding.codename.setStatus(TechStatus.UNKNOWN, Build.DEVICE);
        binding.androidVer.setStatus(TechStatus.UNKNOWN, Build.VERSION.RELEASE);
        binding.nhKernelSupport.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_kernel_support_unchecked));
    }

    private void wireRepoList() {
        if (binding == null) return;
        repoAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1,
                new ArrayList<>());
        binding.repoList.setAdapter(repoAdapter);
        binding.repoList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                if (binding == null) return;
                String selected = parentView.getItemAtPosition(pos).toString();
                if (selected.equals(getString(R.string.nh_kernel_repo_none))) {
                    binding.customCodename.setText("");
                } else if (selected.contains("- ")) {
                    // Repo rows are "<part> - <codename>"; the codename feeds the check
                    String[] parts = selected.split("- ");
                    if (parts.length > 1) binding.customCodename.setText(parts[1]);
                }
                // Loading/unavailable placeholders leave the field alone
            }

            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
                // No action needed
            }
        });
    }

    private void wireCheckButton() {
        if (binding == null) return;
        binding.customSearch.setOnClickListener(v -> {
            if (binding == null || model == null) return;
            String custom = binding.customCodename.getText().toString();
            if (custom.trim().isEmpty()) {
                model.getConsole().append(getString(R.string.nh_kernel_codename_required));
                setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_check_failed));
                return;
            }
            checkKernel(custom.trim());
        });
    }

    private void wireBrowseButton() {
        if (binding == null || filePickerLauncher == null) return;
        binding.kernelfilebrowse.setOnClickListener(v -> {
            Intent intent = new Intent();
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/zip");
            intent.setAction(Intent.ACTION_GET_CONTENT);
            filePickerLauncher.launch(Intent.createChooser(intent, getString(R.string.nh_kernel_pick_title)));
        });
    }

    private void wireRunBar() {
        if (binding == null) return;
        binding.nhKernelRunbar.setOnRunListener(this::onRunTapped);
        binding.nhKernelRunbar.setSecondaryListener(() -> {
            if (model != null) model.getConsole().clear();
        });
        binding.nhKernelRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ui_runbar_idle));
    }

    private void wireConsole() {
        if (binding == null || model == null) return;
        binding.nhKernelConsoleEmpty.setIcon(R.drawable.ic_action_kernel);
        binding.nhKernelConsoleEmpty.setTitle(getString(R.string.nh_kernel_console_empty_title));
        binding.nhKernelConsoleEmpty.setDetail(getString(R.string.nh_kernel_console_empty_detail));
        binding.nhKernelConsole.attachTo(model.getConsole());
        model.getConsole().live().observe(getViewLifecycleOwner(), lines -> {
            if (binding == null) return;
            boolean empty = lines == null || lines.isEmpty();
            binding.nhKernelConsole.setVisibility(empty ? View.GONE : View.VISIBLE);
            binding.nhKernelConsoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        });
    }

    /** One device check and one repo fetch per ViewModel, not per recreation. */
    private void startInitialWork() {
        if (binding == null || model == null) return;

        if (model.isRepoLoaded()) {
            repoAdapter.clear();
            repoAdapter.addAll(model.getRepoEntries());
            repoAdapter.notifyDataSetChanged();
            binding.repoList.setEnabled(true);
        } else if (model.getRepoRun() != null) {
            showRepoLoading();
            observeRepoRun(model.getRepoRun());
        } else {
            fetchRepoCodenames();
        }

        if (!model.isDeviceChecked()) {
            model.markDeviceChecked();
            checkKernel(Build.DEVICE);
        } else if (model.getActiveRun() != null) {
            observeKernelRun(model.getActiveRun());
        }

        // A download that outlived the view leaves its target behind; the flash
        // itself always needs a fresh hold-to-confirm, so only the path returns.
        if (model.getDownloadTarget() != null) {
            binding.kernelpath.setText(model.getDownloadTarget());
        }
    }

    ////
    // Repo codename list
    ////

    private void fetchRepoCodenames() {
        if (binding == null || model == null) return;
        showRepoLoading();
        setRunStatus(TechStatus.RUNNING, getString(R.string.nh_kernel_status_loading));
        String cmd = "echo " + getString(R.string.nh_kernel_repo_none)
                + ";curl -s " + REPO_URL
                + " | sed -n '/<tr class/{n;p;n;p;}' | sed 's/<[^>]*>//g' | sed 'n;/,/!s/^/- /'"
                + " | paste - - | awk '!x[$0]++' | tail -n +2";
        observeRepoRun(model.startRepoFetch(cmd));
    }

    private void showRepoLoading() {
        if (binding == null || repoAdapter == null) return;
        repoAdapter.clear();
        repoAdapter.add(getString(R.string.nh_kernel_repo_loading));
        repoAdapter.notifyDataSetChanged();
    }

    /** Spinner + console state from the fetch's LiveData; never a toast. */
    private void observeRepoRun(LiveData<CommandState> run) {
        run.observe(getViewLifecycleOwner(), state -> {
            if (binding == null || model == null || repoAdapter == null) return;
            boolean running = state.isRunning();
            if (running) {
                syncBusy();
                return;
            }
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded && result != null) {
                List<String> entries = parseOutputLines(result.stdout);
                if (entries.size() <= 1) {
                    // Nothing but "None" came back: the list is not usable
                    showRepoUnavailable();
                    setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_unavailable));
                    if (model.markRepoTerminal(state)) {
                        model.getConsole().append(getString(R.string.nh_kernel_repo_unavailable));
                    }
                } else {
                    model.markRepoLoaded(entries);
                    repoAdapter.clear();
                    repoAdapter.addAll(entries);
                    repoAdapter.notifyDataSetChanged();
                    binding.repoList.setEnabled(true);
                    setRunStatus(TechStatus.ON, getString(R.string.nh_kernel_status_loaded));
                    if (model.markRepoTerminal(state)) {
                        model.getConsole().append(getString(R.string.nh_kernel_repo_loaded));
                    }
                }
            } else {
                showRepoUnavailable();
                setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_unavailable));
                if (model.markRepoTerminal(state) && result != null) {
                    model.getConsole().append(result.describeFailure());
                }
            }
            syncBusy();
        });
    }

    private void showRepoUnavailable() {
        if (binding == null || repoAdapter == null) return;
        // An error sentence must not live inside a dropdown's data: the box
        // stays empty with no selection (the label above names it, the run bar
        // reads Unavailable and the console line carries the failure). The
        // spinner goes unselectable until the next fetch fills it.
        repoAdapter.clear();
        repoAdapter.notifyDataSetChanged();
        binding.repoList.setEnabled(false);
    }

    ////
    // Kernel check and download
    ////

    private void checkKernel(String custom) {
        if (binding == null || model == null) return;
        String codename = custom.isEmpty() ? Build.DEVICE : custom.replaceAll("[^a-zA-Z0-9_-]", "");
        if (codename.contains("_")) codename = codename.replace("_", "-");
        if (codename.isEmpty()) {
            // An empty grep matches everything; refuse instead of lying
            model.getConsole().append(getString(R.string.nh_kernel_codename_required));
            setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_check_failed));
            return;
        }
        model.setCheckedCodename(codename);
        String versionText = androidVersionWord();
        String cmd = "curl -s " + KERNEL_URL + "kernels.txt | grep " + codename
                + " | grep " + versionText + " || echo NA";
        model.getConsole().append(getString(R.string.nh_kernel_status_checking, codename, versionText));
        binding.nhKernelSupport.setStatus(TechStatus.RUNNING, getString(R.string.nh_kernel_check_running));
        setRunStatus(TechStatus.RUNNING, getString(R.string.nh_kernel_check_running));
        observeKernelRun(model.startCommand(KernelViewModel.RunKind.CHECK, cmd));
    }

    /** Busy/finished state comes from the runner's LiveData, never from button text. */
    private void observeKernelRun(LiveData<CommandState> run) {
        run.observe(getViewLifecycleOwner(), state -> {
            if (binding == null || model == null) return;
            boolean running = state.isRunning();
            syncControls(running, state);
            if (running) return;

            CommandResult result = state.result();
            KernelViewModel.RunKind kind = model.getActiveKind();
            if (state instanceof CommandState.Cancelled) {
                setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_cancelled));
                if (model.markTerminal(state) && result != null) {
                    model.getConsole().append(result.describeFailure());
                }
                if (kind == KernelViewModel.RunKind.CHECK) {
                    binding.nhKernelSupport.setStatus(TechStatus.UNKNOWN,
                            getString(R.string.nh_kernel_support_unchecked));
                } else {
                    model.clearDownloadTarget();
                }
            } else if (state instanceof CommandState.Failed) {
                setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_failed));
                if (model.markTerminal(state) && result != null) {
                    model.getConsole().append(result.describeFailure());
                }
                if (kind == KernelViewModel.RunKind.CHECK) {
                    binding.nhKernelSupport.setStatus(TechStatus.ERROR, getString(R.string.nh_kernel_check_failed));
                } else {
                    model.clearDownloadTarget();
                }
            } else if (kind == KernelViewModel.RunKind.DOWNLOAD) {
                onDownloadFinished(result);
            } else {
                onCheckFinished(result);
            }
        });
    }

    private void onCheckFinished(@Nullable CommandResult result) {
        if (binding == null || model == null) return;
        String kernelZip = result == null ? "" : result.stdout.trim();
        if (kernelZip.isEmpty() || kernelZip.equals("NA")) {
            String searched = model.getCheckedCodename() == null ? Build.DEVICE : model.getCheckedCodename();
            binding.nhKernelSupport.setStatus(TechStatus.ERROR, getString(R.string.nh_kernel_support_not_found));
            setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_support_not_found));
            if (model.markTerminal(currentTerminalState())) {
                model.getConsole().append(getString(R.string.nh_kernel_not_found_detail,
                        searched, androidVersionWord()));
            }
            return;
        }
        binding.nhKernelSupport.setStatus(TechStatus.ON, getString(R.string.nh_kernel_support_supported));
        setRunStatus(TechStatus.ON, getString(R.string.nh_kernel_support_supported));
        if (!model.markTerminal(currentTerminalState())) return;

        String[] kernels = parseOutputLines(kernelZip).toArray(new String[0]);
        if (kernels.length > 1) {
            new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_kernel_multi_title)
                    .setMessage(R.string.nh_kernel_multi_message)
                    .setItems(kernels, (dialog, which) ->
                            downloadKernel(sanitizeKernelName(kernels[which])))
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        } else {
            offerSupportedFlash(sanitizeKernelName(kernels[0]));
        }
    }

    /** The supported flow's entry point: ask, then download, then hold to flash. */
    private void offerSupportedFlash(String kernelName) {
        if (binding == null) return;
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_kernel_supported_title)
                .setMessage(R.string.nh_kernel_supported_message)
                .setPositiveButton(R.string.nh_kernel_yes, (dialog, which) -> downloadKernel(kernelName))
                .setNegativeButton(R.string.nh_kernel_no, null)
                .show();
    }

    private void downloadKernel(String kernelName) {
        if (binding == null || model == null || kernelName.isEmpty()) return;
        String sdcard = Environment.getExternalStorageDirectory().getPath();
        String target = sdcard + "/" + kernelName;
        model.setDownloadTarget(target);
        String cmd = "cd " + OwnedProcess.quote(sdcard) + " && curl -s "
                + OwnedProcess.quote(KERNEL_URL + kernelName) + " -o " + OwnedProcess.quote(kernelName);
        model.getConsole().append(getString(R.string.nh_kernel_downloading_detail, kernelName));
        setRunStatus(TechStatus.RUNNING, getString(R.string.nh_kernel_status_downloading));
        observeKernelRun(model.startCommand(KernelViewModel.RunKind.DOWNLOAD, cmd));
    }

    private void onDownloadFinished(@Nullable CommandResult result) {
        if (binding == null || model == null) return;
        String target = model.getDownloadTarget();
        if (result != null && result.isSuccess() && target != null) {
            binding.kernelpath.setText(target);
            setRunStatus(TechStatus.ON, getString(R.string.nh_kernel_status_downloaded));
            if (model.markTerminal(currentTerminalState())) {
                model.getConsole().append(getString(R.string.nh_kernel_downloaded, target));
                model.getConsole().append(getString(R.string.nh_kernel_flash_manual_hint));
                // The destructive step needs its own hold-to-confirm, always
                confirmFlash(target);
            }
        }
        // Failures and cancellations already logged by observeKernelRun
    }

    ////
    // Flash: run bar → confirmation → hold-to-confirm → terminal
    ////

    private void onRunTapped() {
        if (binding == null || model == null) return;

        LiveData<CommandState> active = model.getActiveRun();
        CommandState current = active == null ? null : active.getValue();
        if (current != null && current.isRunning()) {
            ((CommandState.Running) current).cancel();
            return;
        }
        if (active != null && current == null) {
            // queued on the runner but not RUNNING yet; its state is imminent
            return;
        }

        String path = binding.kernelpath.getText().toString().trim();
        if (path.isEmpty()) {
            model.getConsole().append(getString(R.string.nh_kernel_flash_path_required));
            setRunStatus(TechStatus.ERROR, getString(R.string.nh_kernel_status_failed));
            return;
        }
        confirmFlash(path);
    }

    /** Confirmation dialog; the destructive button is armed with hold-to-confirm. */
    private void confirmFlash(String path) {
        if (binding == null) return;
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_kernel_confirm_title)
                .setMessage(getString(R.string.nh_kernel_confirm_message, path))
                .setPositiveButton(R.string.kernel_flash_kernel, null)   // armed below
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> armHoldToConfirm(dialog, AlertDialog.BUTTON_POSITIVE,
                getString(R.string.kernel_flash_kernel), () -> flashKernel(path)));
        dialog.show();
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
        String idleLabel = getString(R.string.nh_kernel_hold_suffix, label, (int) (HOLD_TO_CONFIRM_MS / 1000L));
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
                button.setText(getString(R.string.nh_kernel_hold_suffix, label, Math.max(remain, 1)));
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
            NhPaths.showMessage(ctx, getString(R.string.nh_kernel_hold_help));
        });
    }

    private void flashKernel(String kernelfilepath) {
        if (binding == null || model == null) return;
        String quoted = OwnedProcess.quote(kernelfilepath);
        // magisk lives outside the chroot the in-app terminal may open; the
        // /proc/1/root fallback reaches it from any root shell without running
        // the install twice
        String cmd = "echo -ne \"\\033]0;Flashing kernel\\007\" && clear;"
                + "echo -e '\\e[34m" + getString(R.string.nh_kernel_term_flashing) + "\\e[0m';"
                + "if command -v magisk >/dev/null 2>&1; then magisk --install-module " + quoted + ";"
                + " else chroot /proc/1/root /data/adb/magisk/magisk --install-module " + quoted + "; fi;"
                + "echo -e '\\e[32m" + getString(R.string.nh_kernel_term_done) + "\\e[0m';"
                + "sleep 2 && exit";
        model.getConsole().append(getString(R.string.nh_kernel_flash_sent));
        setRunStatus(TechStatus.RUNNING, getString(R.string.nh_kernel_status_flashing));
        runInTerminal(cmd);
    }

    ////
    // Terminal routing
    ////

    /** The flash stays a terminal command; in-app only when Settings asked for it. */
    private void runInTerminal(String cmd) {
        SharedPreferences prefs = requireContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        if (prefs.getBoolean(PREF_INAPP_TERMINAL, false)) {
            try {
                if (getActivity() instanceof AppCompatActivity) {
                    AppCompatActivity app = (AppCompatActivity) getActivity();
                    TerminalFragment terminal = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                    app.getSupportFragmentManager()
                            .beginTransaction()
                            .replace(R.id.container, terminal)
                            .addToBackStack(null)
                            .commitAllowingStateLoss();
                    return;
                }
            } catch (Throwable t) {
                Log.d(TAG, "in-app terminal unavailable, falling back to NHTerm: " + t.getMessage());
            }
        }
        run_cmd_android(cmd);
    }

    @SuppressLint("SdCardPath")
    public void run_cmd_android(String cmd) {
        Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/android-su", cmd);
        startActivity(intent);
    }

    ////
    // Helpers
    ////

    private void syncControls(boolean running, CommandState state) {
        if (binding == null) return;
        binding.customSearch.setEnabled(!running);
        binding.customSearch.setText(running
                ? getString(R.string.nh_kernel_check_running)
                : getString(R.string.kernel_check));
        binding.nhKernelRunbar.setRunLabel(running
                ? getString(R.string.nh_kernel_stop)
                : getString(R.string.kernel_flash_kernel));
        binding.nhKernelRunbar.setRunEnabled(!running || !((CommandState.Running) state).cancelRequested());
        syncBusy();
    }

    /** The spinner can be busy while a kernel command idles, and vice versa. */
    private void syncBusy() {
        if (binding == null || model == null) return;
        boolean kernelBusy = isRunBusy(model.getActiveRun());
        boolean repoBusy = isRunBusy(model.getRepoRun());
        binding.nhKernelRunbar.setBusy(kernelBusy || repoBusy);
    }

    private static boolean isRunBusy(@Nullable LiveData<CommandState> run) {
        CommandState state = run == null ? null : run.getValue();
        return state != null && state.isRunning();
    }

    private void setRunStatus(TechStatus status, String word) {
        if (binding == null) return;
        binding.nhKernelRunbar.setStatus(status, word);
    }

    @Nullable
    private CommandState currentTerminalState() {
        LiveData<CommandState> active = model == null ? null : model.getActiveRun();
        return active == null ? null : active.getValue();
    }

    private static List<String> parseOutputLines(String stdout) {
        List<String> lines = new ArrayList<>();
        if (stdout == null) return lines;
        for (String line : stdout.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) lines.add(trimmed);
        }
        return lines;
    }

    /** Repo lines feed a shell command; keep them to names magisk could accept. */
    private static String sanitizeKernelName(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "");
    }

    /** kernels.txt words kernels by Android release, not SDK level. */
    private static String androidVersionWord() {
        Map<String, String> versionMap = new HashMap<>();
        versionMap.put("5", "lollipop");
        versionMap.put("6", "marshmallow");
        versionMap.put("7", "nougat");
        versionMap.put("8", "oreo");
        versionMap.put("9", "pie");
        versionMap.put("10", "ten");
        versionMap.put("11", "eleven");
        versionMap.put("12", "twelve");
        versionMap.put("13", "thirteen");
        versionMap.put("14", "fourteen");
        versionMap.put("15", "fifteen");
        versionMap.put("16", "sixteen");
        versionMap.put("17", "seventeen");
        String word = versionMap.get(Build.VERSION.RELEASE);
        return word == null ? "unknown" : word;
    }

    /** SAF uris only resolve to flashable paths for primary storage; be honest otherwise. */
    @Nullable
    private static String resolveStoragePath(Uri uri) {
        String path = uri.getPath();
        if (path == null) return null;
        String primaryPrefix = "/document/primary:";
        if (path.startsWith(primaryPrefix)) {
            return Environment.getExternalStorageDirectory().getPath()
                    + "/" + path.substring(primaryPrefix.length());
        }
        String sdcard = Environment.getExternalStorageDirectory().getPath();
        if (path.startsWith(sdcard)) return path;
        return null;
    }

    private void showKernelDescription() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_kernel_info_title);
        builder.setMessage(getString(R.string.kernel_description));
        builder.setPositiveButton(R.string.nh_kernel_ok, null);
        builder.show();
    }
}
