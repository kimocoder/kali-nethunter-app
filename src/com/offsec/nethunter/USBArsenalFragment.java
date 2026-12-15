package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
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
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.TextView;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechListDialogs;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechToggleRow;
import com.offsec.nethunter.databinding.UsbarsenalBinding;
import com.offsec.nethunter.models.USBArsenalUSBNetworkModel;
import com.offsec.nethunter.models.USBArsenalUSBSwitchModel;
import com.offsec.nethunter.SQL.USBArsenalSQL;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * USB Arsenal — the ConfigFS gadget switcher. All root I/O goes through the
 * shared command package (RootCommand LiveData + the console), SQLite reads
 * and writes queue on one background thread, and every action reports into
 * the status card and console instead of a blind toast.
 *
 * "Remove init" deletes /init.nethunter.rc: it asks for confirmation and a
 * 3 s hold-to-confirm (STYLE.md), and nothing here ever removes the file
 * automatically — the old WearOS auto-remove is gone.
 */
public class USBArsenalFragment extends Fragment {
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String TAG = "USBArsenalFragment";
    private static final String DEFAULT_BACKUP_PATH = "%s/FragmentUSBArsenal";
    private static final String INIT_FILE = "/init.nethunter.rc";
    private static final String CONFIGFS_GADGET_DIR = "/config/usb_gadget/g1";
    private static final String STORAGE_FUNC_FALLBACK = "mass_storage.0";
    /** Destructive confirmations count down from this while the button is held (STYLE.md). */
    private static final long HOLD_TO_CONFIRM_MS = 3000L;

    private static final int DB_BACKUP = 0;
    private static final int DB_RESTORE = 1;
    private static final int DB_RESET = 2;

    private UsbarsenalBinding binding;
    /** Console memory every command streams into; the TechConsoleView mirrors it. */
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    /** SQLite is disk I/O; reads and writes queue here, never the main thread. */
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "usbarsenal-db");
        thread.setDaemon(true);
        return thread;
    });
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    /** Kernel-init management assumed until the probe says otherwise (legacy first-render behavior). */
    private boolean initExists = true;
    private boolean configfsSupported;
    private boolean diagnosticsRunning;
    private String usbStorageFunctionName;
    private String currentTarget = "Windows";

    private ArrayAdapter<String> targetAdapter;
    private ArrayAdapter<String> functionAdapter;
    private ArrayAdapter<String> imageAdapter;
    private ArrayAdapter<String> networkModeAdapter;
    private final List<String> winFunctions = new ArrayList<>();
    private final List<String> macFunctions = new ArrayList<>();

    public static USBArsenalFragment newInstance(int sectionNumber) {
        USBArsenalFragment fragment = new USBArsenalFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = UsbarsenalBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        binding.fUsbarsenalConsole.attachTo(consoleBuffer);
        // Console slot pairing (audio/macchanger pattern): while the buffer is
        // empty the TechEmptyView speaks instead of a void; the first command
        // line takes the slot back.
        binding.fUsbarsenalConsoleEmpty.setIcon(R.drawable.ic_usb);
        binding.fUsbarsenalConsoleEmpty.setTitle(getString(R.string.nh_usb_console_empty_title));
        binding.fUsbarsenalConsoleEmpty.setDetail(getString(R.string.nh_usb_console_empty_detail));
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines -> {
            if (binding == null) return;
            boolean linesEmpty = lines == null || lines.isEmpty();
            binding.fUsbarsenalConsole.setVisibility(linesEmpty ? View.GONE : View.VISIBLE);
            binding.fUsbarsenalConsoleEmpty.setVisibility(linesEmpty ? View.VISIBLE : View.GONE);
        });

        setupPickers();
        setupActions();
        setupMenu();
        runDiagnostics();
    }

    @Override
    public void onStart() {
        super.onStart();
        // returning to the screen: re-read the live gadget state (the initial
        // pass in onViewCreated is still in flight right after rotation)
        if (binding != null && !diagnosticsRunning && configfsSupported) probeGadgetState(false);
    }

    @Override
    public void onDestroyView() {
        uiHandler.removeCallbacksAndMessages(null);
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        dbExecutor.shutdown();
        super.onDestroy();
    }

    // ---- pickers (labeled dropdowns) + toggles ------------------------------

    private void setupPickers() {
        Context context = requireContext();

        targetAdapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1,
                new ArrayList<>(Arrays.asList(getResources().getStringArray(R.array.usbarsenal_target_platform))));
        binding.fUsbarsenalSprTargetplatform.setAdapter(targetAdapter);
        binding.fUsbarsenalSprTargetplatform.setText(targetAdapter.getItem(0), false);
        binding.fUsbarsenalSprTargetplatform.setOnItemClickListener((parent, v, position, id) -> {
            currentTarget = (String) parent.getItemAtPosition(position);
            // target swap resets the function list, like the legacy spinner pair
            applyFunctionLists();
        });

        functionAdapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, new ArrayList<>());
        binding.fUsbarsenalSprUsbfunctions.setAdapter(functionAdapter);
        binding.fUsbarsenalSprUsbfunctions.setOnItemClickListener((parent, v, position, id) -> {
            updateAdbLock();
            refreshSwitchInfos();
        });

        imageAdapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, new ArrayList<>());
        binding.fUsbarsenalSprImgFiles.setAdapter(imageAdapter);

        networkModeAdapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1,
                new ArrayList<>(Arrays.asList(getResources().getStringArray(R.array.usbarsenal_usb_network_attack_mode))));
        binding.fUsbarsenalSprNetworkattackmode.setAdapter(networkModeAdapter);
        binding.fUsbarsenalSprNetworkattackmode.setText(networkModeAdapter.getItem(0), false);
        binding.fUsbarsenalSprNetworkattackmode.setOnItemClickListener((parent, v, position, id) ->
                refreshNetworkInfos());

        binding.fUsbarsenalToggleAdb.setOnCheckedChangeListener((row, checked) -> {
            if (initExists || "reset".equals(currentFunction())) {
                row.setCheckedQuietly(!checked);   // locked: snap back
                return;
            }
            refreshSwitchInfos();
        });

        // first paint uses the app-side function lists (legacy XML entries);
        // the init-file probe corrects them if the kernel script takes over
        loadStaticFunctions();
    }

    private void setupActions() {
        // the configfs probe re-enables this once the kernel checks out
        binding.fUsbarsenalRunbar.setRunEnabled(false);
        binding.fUsbarsenalRunbar.setOnRunListener(this::setUsbInterface);
        binding.fUsbarsenalRunbar.setSecondaryListener(this::runDiagnostics);

        binding.fUsbarsenalBtnSaveusbfuncswitch.setOnClickListener(v -> saveSwitchConfig());
        binding.fUsbarsenalBtnMountImage.setOnClickListener(v -> mountImage());
        binding.fUsbarsenalBtnUnmountImage.setOnClickListener(v -> unmountImage());
        binding.fUsbarsenalBtnChangeInquiryString.setOnClickListener(v -> changeInquiryString());
        binding.fUsbarsenalBtnRunusbnetworktethering.setOnClickListener(v -> runTethering());
        binding.fUsbarsenalBtnSaveusbnetworktethering.setOnClickListener(v -> saveNetworkConfig());
        binding.fUsbarsenalBtnOpenusbexfiltration.setOnClickListener(v ->
                getParentFragmentManager().beginTransaction()
                        .replace(R.id.container, UsbExfiltrationFragment.newInstance())
                        .addToBackStack(null)
                        .commit());
    }

    private void setupMenu() {
        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.usbarsenal, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int itemId = item.getItemId();
                if (itemId == R.id.f_usbarsenal_menu_backupRestore) {
                    showBackupRestoreDialog();
                    return true;
                } else if (itemId == R.id.f_usbarsenal_menu_ResetToDefault) {
                    confirmReset();
                    return true;
                } else if (itemId == R.id.f_usbarsenal_menu_RemoveInit) {
                    confirmRemoveInit();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
    }

    // ---- diagnostics (RootCommand probes) ----------------------------------

    /** ConfigFS gate, init-file state, storage function name, enabled functions. */
    private void runDiagnostics() {
        if (binding == null) return;
        diagnosticsRunning = true;
        binding.fUsbarsenalRunbar.setBusy(true);
        binding.fUsbarsenalRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_usb_gadget_checking));
        observe(RootCommand.run(consoleBuffer, "[ -d " + CONFIGFS_GADGET_DIR + " ]"), state -> {
            if (binding == null || state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                configfsSupported = true;
                binding.fUsbarsenalEmpty.setVisibility(View.GONE);
                binding.fUsbarsenalScroll.setVisibility(View.VISIBLE);
                binding.fUsbarsenalRunbar.setRunEnabled(true);
                binding.fUsbarsenalStatusGadget.setStatus(TechStatus.ON, getString(R.string.nh_usb_gadget_ready));
                probeInitFile();
                probeStorageFunctionName();
                probeGadgetState(true);
            } else {
                showUnsupported(state.result());
            }
        });
    }

    /** Fragment-side ConfigFS check: the nav menu gates entry, we gate behavior. */
    private void showUnsupported(@Nullable CommandResult result) {
        if (binding == null) return;
        configfsSupported = false;
        diagnosticsRunning = false;
        binding.fUsbarsenalRunbar.setBusy(false);
        binding.fUsbarsenalRunbar.setRunEnabled(false);
        // The status card rides inside the scroll now (one-page layout), so
        // hiding the scroll hides its gadget row too: the run bar is the state
        // line left on screen, and it must not keep saying "Checking" next to
        // the unsupported pane (loading and error never show together).
        binding.fUsbarsenalRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_usb_gadget_unsupported));
        binding.fUsbarsenalStatusGadget.setStatus(TechStatus.ERROR, getString(R.string.nh_usb_gadget_unsupported));
        binding.fUsbarsenalScroll.setVisibility(View.GONE);
        binding.fUsbarsenalEmpty.setDetail(getString(R.string.nh_usb_unsupported_detail));
        binding.fUsbarsenalEmpty.setVisibility(View.VISIBLE);
        if (result != null) console(result.describeFailure());
    }

    private void probeInitFile() {
        observe(RootCommand.run(consoleBuffer, "[ -f " + INIT_FILE + " ]"), state -> {
            if (binding == null || state.isRunning()) return;
            initExists = state instanceof CommandState.Succeeded;
            binding.fUsbarsenalStatusInit.setStatus(initExists ? TechStatus.ON : TechStatus.OFF,
                    getString(initExists ? R.string.nh_usb_init_present : R.string.nh_usb_init_absent));
            if (initExists) {
                retrieveInitFunctions();
            } else {
                loadStaticFunctions();
            }
            applyFieldEditability();
        });
    }

    /** Functions offered by the kernel init script; fields stay read-only. */
    private void retrieveInitFunctions() {
        // the file is tested first, but an rc vanishing (or unreadable) between
        // probe and read is a normal state, not console noise; stdout (the
        // function list) is the payload
        String command = "cat /init.nethunter.rc 2>/dev/null | grep -E -o 'sys.usb.config=([a-zA-Z,_]+)'"
                + " | sed 's/sys.usb.config=//' | sort | uniq";
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            String raw = result != null ? result.stdout : "";
            winFunctions.clear();
            macFunctions.clear();
            for (String line : raw.split("\\n")) {
                if (line.contains("win")) winFunctions.add(line);
                else if (line.contains("mac")) macFunctions.add(line);
            }
            applyFunctionLists();
        });
    }

    /** No init file: the app's own function lists, fields editable. */
    private void loadStaticFunctions() {
        winFunctions.clear();
        winFunctions.addAll(Arrays.asList(getResources().getStringArray(R.array.usbarsenal_usb_states_win_lin)));
        macFunctions.clear();
        macFunctions.addAll(Arrays.asList(getResources().getStringArray(R.array.usbarsenal_usb_states_mac)));
        applyFunctionLists();
    }

    private void applyFunctionLists() {
        if (binding == null) return;
        List<String> list = "Mac OS".equals(currentTarget) ? macFunctions : winFunctions;
        functionAdapter.clear();
        functionAdapter.addAll(list);
        if (!list.isEmpty()) binding.fUsbarsenalSprUsbfunctions.setText(list.get(0), false);
        updateAdbLock();
        refreshSwitchInfos();
    }

    /** Init-managed gadgets carry their own config; ADB and custom IDs are app-side only. */
    private void updateAdbLock() {
        if (binding == null) return;
        boolean lock = initExists || "reset".equals(currentFunction());
        TechToggleRow adb = binding.fUsbarsenalToggleAdb;
        adb.setEnabled(!lock);
        // LinearLayout#setEnabled does not reach the inner switch; lock both
        adb.findViewById(R.id.tech_toggle_switch).setEnabled(!lock);
        adb.setCheckedQuietly(!lock);
    }

    private void applyFieldEditability() {
        if (binding == null) return;
        boolean editable = !initExists;
        for (TextInputEditText field : switchFields()) field.setEnabled(editable);
        binding.fUsbarsenalBtnSaveusbfuncswitch.setEnabled(editable);
    }

    private void probeStorageFunctionName() {
        // a gadget with no functions/ dir yet is a normal state (the fallback
        // below decides), so the find's stderr stays out of the console
        String command = "find /config/usb_gadget/g1/functions/ -name \"mass_storage.*\" -maxdepth 1"
                + " -type d -exec basename {} \\; 2>/dev/null | head -n1";
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            String raw = result != null ? result.stdout : "";
            String first = raw.split("\\n")[0].trim();
            // fallback when the gadget has no mass_storage function yet
            usbStorageFunctionName = first.isEmpty() ? STORAGE_FUNC_FALLBACK : first;
        });
    }

    private void probeGadgetState(boolean fromDiagnostics) {
        // a gadget with no configs/b.1 links is the disabled state (empty stdout
        // renders "no function enabled"), so find's stderr adds nothing but noise
        String command = "find /config/usb_gadget/g1/configs/b.1 -type l -exec readlink -e {} \\; 2>/dev/null | xargs echo";
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            if (fromDiagnostics) {
                diagnosticsRunning = false;
                binding.fUsbarsenalRunbar.setBusy(false);
            }
            CommandResult result = state.result();
            String raw = result != null ? result.stdout.trim() : "";
            renderGadgetState(raw);
        });
    }

    private void renderGadgetState(String raw) {
        if (binding == null) return;
        if (raw.isEmpty()) {
            binding.fUsbarsenalTvCurrentUsbState.setText(R.string.usb_no_usb_function_enabled);
            binding.fUsbarsenalStatusGadget.setStatus(TechStatus.OFF, getString(R.string.nh_usb_gadget_none));
            binding.fUsbarsenalLlImageMounterSub2.setVisibility(View.GONE);
            binding.fUsbarsenalLlTvImagemounterHint.setVisibility(View.VISIBLE);
            binding.fUsbarsenalLlUsbnetworktetheringSub2.setVisibility(View.GONE);
            binding.fUsbarsenalLlTvUsbnetworktetheringHint.setVisibility(View.VISIBLE);
            return;
        }
        binding.fUsbarsenalTvCurrentUsbState.setText(raw
                .replaceAll("/config/usb_gadget/g1/functions/", "")
                .replaceAll("/config/usb_gadget/g1/functions", "gsi.rndis")
                .replaceAll(" ", "\n"));
        binding.fUsbarsenalStatusGadget.setStatus(TechStatus.ON, getString(R.string.nh_usb_gadget_active));

        boolean massStorage = binding.fUsbarsenalTvCurrentUsbState.getText().toString().contains("mass_storage");
        binding.fUsbarsenalLlImageMounterSub2.setVisibility(massStorage ? View.VISIBLE : View.GONE);
        binding.fUsbarsenalLlTvImagemounterHint.setVisibility(massStorage ? View.GONE : View.VISIBLE);
        if (massStorage) {
            getImageFiles();
            probeMountState();
        }

        String functions = binding.fUsbarsenalTvCurrentUsbState.getText().toString();
        boolean network = functions.contains("rndis") || functions.contains("acm");
        binding.fUsbarsenalLlUsbnetworktetheringSub2.setVisibility(network ? View.VISIBLE : View.GONE);
        binding.fUsbarsenalLlTvUsbnetworktetheringHint.setVisibility(network ? View.GONE : View.VISIBLE);
        if (network) refreshNetworkInfos();
    }

    private void probeMountState() {
        // a missing or empty lun file reads as "no image" (legacy behavior), so
        // cat's "No such file" for an absent lun is the normal state silenced
        String command = "cat " + lunProperty(storageFunctionName(), "file") + " 2>/dev/null";
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            // a missing or empty lun file reads as "no image" (legacy behavior)
            String raw = result != null ? result.stdout.trim() : "";
            if (raw.isEmpty()) {
                binding.fUsbarsenalStatusMounted.setStatus(TechStatus.OFF, getString(R.string.nh_usb_mount_none));
            } else {
                binding.fUsbarsenalStatusMounted.setStatus(TechStatus.ON, new File(raw).getName());
            }
        });
    }

    /** Image folder listing is disk I/O too; runs off the main thread. */
    private void getImageFiles() {
        if (binding == null) return;
        setMountButtonsEnabled(false);
        Context appContext = requireContext().getApplicationContext();
        dbExecutor.execute(() -> {
            ArrayList<String> names = new ArrayList<>();
            File imageFolder = new File(NhPaths.APP_SD_FILES_IMG_PATH);
            if (!imageFolder.exists() && !imageFolder.mkdir()) {
                Log.e(TAG, "Failed to create directory for image files at " + NhPaths.APP_SD_FILES_IMG_PATH);
            }
            File[] files = null;
            try {
                files = imageFolder.listFiles();
            } catch (SecurityException e) {
                Log.e(TAG, "Unable to list files in " + imageFolder.getAbsolutePath(), e);
            }
            if (files != null) {
                for (File file : files) {
                    String name = file.getName();
                    if (!file.isDirectory() && (name.endsWith(".img") || name.endsWith(".iso"))) names.add(name);
                }
            } else {
                Log.w(TAG, "No files found or access denied in " + imageFolder.getAbsolutePath());
            }
            final List<String> result = names;
            uiHandler.post(() -> {
                if (binding == null) return;
                imageAdapter.clear();
                imageAdapter.addAll(result);
                if (!result.isEmpty()) binding.fUsbarsenalSprImgFiles.setText(result.get(0), false);
                setMountButtonsEnabled(true);
            });
        });
    }

    // ---- actions ------------------------------------------------------------

    /** Run bar primary: apply the selected function set to the gadget. */
    private void setUsbInterface() {
        if (binding == null || !configfsSupported) return;
        if (!isAllUSBInfosValid()) return;
        String functions = currentFunction();
        String adbEnable = (binding.fUsbarsenalToggleAdb.isChecked() && !initExists
                && !"reset".equals(functions)) ? ",adb" : "";
        String idVendor = " -v '" + text(binding.fUsbarsenalEtIdvendor) + "'";
        String idProduct = " -p '" + text(binding.fUsbarsenalEtIdproduct) + "'";
        String manufacturer = text(binding.fUsbarsenalEtManufacturer).isEmpty() ? ""
                : " -m '" + text(binding.fUsbarsenalEtManufacturer) + "'";
        String product = text(binding.fUsbarsenalEtProduct).isEmpty() ? ""
                : " -P '" + text(binding.fUsbarsenalEtProduct) + "'";
        String serialnumber = text(binding.fUsbarsenalEtSerialnumber).isEmpty() ? ""
                : " -s '" + text(binding.fUsbarsenalEtSerialnumber) + "'";
        String command = "[ -f " + INIT_FILE + " ] && setprop sys.usb.config " + functions
                + " || " + NhPaths.APP_SCRIPTS_PATH + "/usbarsenal -t '" + targetFlag()
                + "' -f '" + functions + "'" + adbEnable + idVendor + idProduct + manufacturer + product + serialnumber;

        actionBusy();
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                actionDone(R.string.nh_usb_action_set);
                console(getString(R.string.nh_usb_console_set));
                probeGadgetState(false);
            } else {
                actionFailed(state.result());
            }
        });
    }

    private void mountImage() {
        binding.fUsbarsenalTilImgFiles.setError(null);
        String image = text(binding.fUsbarsenalSprImgFiles);
        if (image.isEmpty()) {
            binding.fUsbarsenalTilImgFiles.setError(getString(R.string.nh_usb_err_no_image));
            return;
        }
        String func = storageFunctionName();
        String ro = "echo '" + (binding.fUsbarsenalToggleReadonly.isChecked() ? "1" : "0")
                + "' > " + lunProperty(func, "ro");
        String cdrom = " && echo '" + (image.contains(".iso") ? "1" : "0")
                + "' > " + lunProperty(func, "cdrom");
        String file = " && echo '" + NhPaths.APP_SD_FILES_IMG_PATH + "/" + image
                + "' > " + lunProperty(func, "file");

        setMountButtonsEnabled(false);
        actionBusy();
        observe(RootCommand.run(consoleBuffer, ro + cdrom + file), state -> {
            if (binding == null || state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                actionDone(R.string.nh_usb_action_mounted);
                console(getString(R.string.nh_usb_console_mounted, image));
            } else {
                actionFailed(state.result());
                console(getString(R.string.nh_usb_console_mount_failed, image));
            }
            probeMountState();
            setMountButtonsEnabled(true);
        });
    }

    private void unmountImage() {
        String func = storageFunctionName();
        String command = "echo '' > " + lunProperty(func, "file")
                + " && echo '0' > " + lunProperty(func, "ro")
                + " && echo '0' > " + lunProperty(func, "cdrom");
        setMountButtonsEnabled(false);
        actionBusy();
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                actionDone(R.string.nh_usb_action_unmounted);
                console(getString(R.string.nh_usb_console_unmounted));
            } else {
                actionFailed(state.result());
                console(getString(R.string.nh_usb_console_unmount_failed,
                        text(binding.fUsbarsenalSprImgFiles)));
            }
            probeMountState();
            setMountButtonsEnabled(true);
        });
    }

    private void changeInquiryString() {
        binding.fUsbarsenalTilInquiry.setError(null);
        String inquiry = text(binding.fUsbarsenalEtInquiryString);
        // inquiry strings are max 28 ASCII printable chars; single quotes would
        // break the echo, so reject them (shell injection guard, legacy rule)
        if (inquiry.contains("'") || inquiry.length() > 28) {
            binding.fUsbarsenalTilInquiry.setError(getString(R.string.nh_usb_err_inquiry));
            return;
        }
        String command = "echo '" + inquiry + "' > " + lunProperty(storageFunctionName(), "inquiry_string");
        actionBusy();
        observe(RootCommand.run(consoleBuffer, command), state -> {
            if (binding == null || state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                actionDone(R.string.nh_usb_action_done);
                if (inquiry.isEmpty()) {
                    console(getString(R.string.nh_usb_console_inquiry_reset));
                    binding.fUsbarsenalTvCurrentInquiryString.setText(R.string.usbarsenal_linux_file_cd_store_gadget);
                } else {
                    console(getString(R.string.nh_usb_console_inquiry_set, inquiry));
                    binding.fUsbarsenalTvCurrentInquiryString.setText(inquiry);
                }
            } else {
                actionFailed(state.result());
                console(getString(R.string.nh_usb_console_inquiry_failed));
            }
        });
    }

    /** Tethering runs in the NetHunter terminal (android-su bridge), not in-app. */
    @SuppressLint("SdCardPath")
    private void runTethering() {
        String targetIp = text(binding.fUsbarsenalEtUsbnetworkTargetip);
        String command = "usbtethering -o " + text(binding.fUsbarsenalEtUsbnetworkUpstreamiface)
                + " -i " + text(binding.fUsbarsenalEtUsbnetworkUsbfunc)
                + " -A " + targetIp
                + " -B " + targetIp
                + " -C " + text(binding.fUsbarsenalEtUsbnetworkGatewayip)
                + " -D " + text(binding.fUsbarsenalEtUsbnetworkIpsubnetmask);
        console("$ " + command);
        console(getString(R.string.nh_usb_console_launched));
        Intent intent = Bridge.createExecuteIntent(
                "/data/data/com.offsec.nhterm/files/usr/bin/android-su", command);
        startActivity(intent);
    }

    // ---- database (background thread) ---------------------------------------

    private void refreshSwitchInfos() {
        final String target = currentTarget;
        final String function = functionKey();
        final Context appContext = requireContext().getApplicationContext();
        dbExecutor.execute(() -> {
            USBArsenalUSBSwitchModel model = USBArsenalSQL.getInstance(appContext)
                    .getUSBSwitchColumnData(target, function);
            uiHandler.post(() -> {
                if (binding == null) return;
                binding.fUsbarsenalEtIdvendor.setText(model.getidVendor());
                binding.fUsbarsenalEtIdproduct.setText(model.getidProduct());
                binding.fUsbarsenalEtManufacturer.setText(model.getmanufacturer());
                binding.fUsbarsenalEtProduct.setText(model.getproduct());
                binding.fUsbarsenalEtSerialnumber.setText(model.getserialnumber());
            });
        });
    }

    private void refreshNetworkInfos() {
        final int attackMode = networkAttackModePosition();
        final Context appContext = requireContext().getApplicationContext();
        dbExecutor.execute(() -> {
            USBArsenalUSBNetworkModel model = USBArsenalSQL.getInstance(appContext)
                    .getUSBNetworkColumnData(attackMode);
            uiHandler.post(() -> {
                if (binding == null) return;
                binding.fUsbarsenalEtUsbnetworkUpstreamiface.setText(model.getupstream_iface());
                binding.fUsbarsenalEtUsbnetworkUsbfunc.setText(model.getusb_iface());
                binding.fUsbarsenalEtUsbnetworkTargetip.setText(model.getip_address_for_target());
                binding.fUsbarsenalEtUsbnetworkGatewayip.setText(model.getip_gateway());
                binding.fUsbarsenalEtUsbnetworkIpsubnetmask.setText(model.getip_subnetmask());
            });
        });
    }

    private void saveSwitchConfig() {
        if (binding == null || !isAllUSBInfosValid()) return;
        final String target = currentTarget;
        final String function = functionKey();
        final String[] values = new String[] {
                text(binding.fUsbarsenalEtIdvendor),
                text(binding.fUsbarsenalEtIdproduct),
                text(binding.fUsbarsenalEtManufacturer),
                text(binding.fUsbarsenalEtProduct),
                text(binding.fUsbarsenalEtSerialnumber)};
        final String[] labels = new String[] {
                getString(R.string.nh_usb_field_vendor),
                getString(R.string.nh_usb_field_product_id),
                getString(R.string.nh_usb_field_manufacturer),
                getString(R.string.nh_usb_field_product),
                getString(R.string.nh_usb_field_serial)};
        final Context appContext = requireContext().getApplicationContext();
        actionBusy();
        dbExecutor.execute(() -> {
            List<String> failed = new ArrayList<>();
            for (int i = 0; i < values.length; i++) {
                // columns 2..6, values lowercased like the legacy writer
                if (!USBArsenalSQL.getInstance(appContext)
                        .setUSBSwitchColumnData(function, i + 2, target, values[i].toLowerCase())) {
                    failed.add(labels[i]);
                }
            }
            uiHandler.post(() -> {
                if (binding == null) return;
                if (failed.isEmpty()) {
                    actionDone(R.string.nh_usb_action_saved);
                    console(getString(R.string.nh_usb_console_saved));
                } else {
                    actionFailed(null);
                    console(getString(R.string.nh_usb_console_save_failed, TextUtils.join(", ", failed)));
                }
            });
        });
    }

    private void saveNetworkConfig() {
        final int attackMode = networkAttackModePosition();
        final USBArsenalUSBNetworkModel model = new USBArsenalUSBNetworkModel(
                text(binding.fUsbarsenalEtUsbnetworkUpstreamiface),
                text(binding.fUsbarsenalEtUsbnetworkUsbfunc),
                text(binding.fUsbarsenalEtUsbnetworkTargetip),
                text(binding.fUsbarsenalEtUsbnetworkGatewayip),
                text(binding.fUsbarsenalEtUsbnetworkIpsubnetmask));
        final Context appContext = requireContext().getApplicationContext();
        actionBusy();
        dbExecutor.execute(() -> {
            boolean ok = USBArsenalSQL.getInstance(appContext).setUSBNetworkColumnData(attackMode, model);
            uiHandler.post(() -> {
                if (binding == null) return;
                if (ok) {
                    actionDone(R.string.nh_usb_action_saved);
                    console(getString(R.string.nh_usb_console_saved));
                } else {
                    actionFailed(null);
                    console(getString(R.string.nh_usb_console_net_save_failed));
                }
            });
        });
    }

    // ---- menu: backup / restore / reset / remove init ------------------------

    private void showBackupRestoreDialog() {
        String backupPath = String.format(DEFAULT_BACKUP_PATH, NhPaths.APP_SD_SQLBACKUP_PATH);
        TechListDialogs.backupRestore(requireContext(), backupPath,
                () -> runDatabaseOperations(DB_BACKUP, backupPath),
                () -> runDatabaseOperations(DB_RESTORE, backupPath));
    }

    private void runDatabaseOperations(int op, String path) {
        final Context appContext = requireContext().getApplicationContext();
        actionBusy();
        dbExecutor.execute(() -> {
            String error = null;
            boolean ok;
            if (op == DB_BACKUP) {
                error = USBArsenalSQL.getInstance(appContext).backupData(path);
                ok = error == null;
            } else if (op == DB_RESTORE) {
                error = USBArsenalSQL.getInstance(appContext).restoreData(path);
                ok = error == null;
            } else {
                ok = USBArsenalSQL.getInstance(appContext).resetData();
            }
            final String failure = error;
            final boolean success = ok;
            final int operation = op;
            uiHandler.post(() -> {
                if (binding == null || !isAdded()) return;
                if (success) {
                    if (operation == DB_BACKUP) {
                        actionDone(R.string.nh_usb_action_backed_up);
                        console(getString(R.string.nh_usb_console_backed_up, path));
                    } else if (operation == DB_RESTORE) {
                        actionDone(R.string.nh_usb_action_restored);
                        console(getString(R.string.nh_usb_console_restored, path));
                        refreshSwitchInfos();
                        refreshNetworkInfos();
                    } else {
                        actionDone(R.string.nh_usb_action_reset);
                        console(getString(R.string.nh_usb_console_reset));
                        refreshSwitchInfos();
                        refreshNetworkInfos();
                    }
                } else {
                    actionFailed(null);
                    new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                            .setTitle(operation == DB_BACKUP ? R.string.nh_usb_db_backup_failed
                                    : operation == DB_RESTORE ? R.string.nh_usb_db_restore_failed
                                    : R.string.nh_usb_db_reset_failed)
                            .setMessage(failure != null ? failure : "")
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }
            });
        });
    }

    private void confirmReset() {
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_usb_reset_title)
                .setMessage(R.string.nh_usb_reset_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.nh_usb_reset_confirm,
                        (dialog, which) -> runDatabaseOperations(DB_RESET, null))
                .show();
    }

    ////
    // Remove init: confirmation dialog, then a 3 s hold-to-confirm. Never a
    // single tap, and never automatic.
    ////

    private void confirmRemoveInit() {
        AlertDialog dialog = new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_usb_remove_init_title)
                .setMessage(R.string.nh_usb_remove_init_message)
                .setPositiveButton(R.string.nh_usb_remove_init_confirm, null)  // armed below
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> armHoldToConfirm(dialog, AlertDialog.BUTTON_POSITIVE,
                getString(R.string.nh_usb_remove_init_confirm), this::removeInitFile));
        dialog.show();
    }

    private void removeInitFile() {
        actionBusy();
        observe(RootCommand.run(consoleBuffer,
                "mount -o rw,remount /",
                "rm " + INIT_FILE,
                "mount -o ro,remount /"), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            // the file being gone is the real verdict (legacy check)
            boolean removed = !new File(INIT_FILE).exists();
            if (removed) {
                actionDone(R.string.nh_usb_action_removed);
                console(getString(R.string.nh_usb_console_remove_init_done));
                probeInitFile();
            } else {
                actionFailed(result);
                console(getString(R.string.nh_usb_console_remove_init_failed));
            }
        });
    }

    /**
     * Destructive-button guard (STYLE.md): the label counts down from 3 s while
     * held; a plain tap only hints. Screen-reader users (touch exploration)
     * confirm with a tap instead — a hold gesture is not expressible there.
     */
    private void armHoldToConfirm(AlertDialog dialog, int whichButton, String label, Runnable onConfirmed) {
        Button button = dialog.getButton(whichButton);
        if (button == null) return;
        Context context = button.getContext();
        Handler handler = new Handler(Looper.getMainLooper());
        final long[] heldSince = {0L};
        final boolean[] fired = {false};
        String idleLabel = getString(R.string.nh_usb_hold_suffix, label, (int) (HOLD_TO_CONFIRM_MS / 1000L));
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
                button.setText(getString(R.string.nh_usb_hold_suffix, label, Math.max(remain, 1)));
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
            AccessibilityManager am = (AccessibilityManager)
                    context.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null && am.isEnabled() && am.isTouchExplorationEnabled()) {
                fired[0] = true;
                dialog.dismiss();
                onConfirmed.run();
                return;
            }
            NhPaths.showMessage(context, getString(R.string.nh_usb_hold_hint));
        });
    }

    // ---- helpers --------------------------------------------------------------

    private TextInputEditText[] switchFields() {
        return new TextInputEditText[] {
                binding.fUsbarsenalEtIdvendor,
                binding.fUsbarsenalEtIdproduct,
                binding.fUsbarsenalEtManufacturer,
                binding.fUsbarsenalEtProduct,
                binding.fUsbarsenalEtSerialnumber};
    }

    private boolean isAllUSBInfosValid() {
        binding.fUsbarsenalTilIdvendor.setError(null);
        binding.fUsbarsenalTilIdproduct.setError(null);
        binding.fUsbarsenalTilManufacturer.setError(null);
        binding.fUsbarsenalTilProduct.setError(null);
        binding.fUsbarsenalTilSerialnumber.setError(null);
        if (initExists) return true;   // init-managed: fields are read-only
        boolean ok = true;
        if (!text(binding.fUsbarsenalEtIdvendor).matches("^0x[0-9a-fA-F]{4}$")) {
            binding.fUsbarsenalTilIdvendor.setError(getString(R.string.nh_usb_err_vendor_product));
            ok = false;
        }
        if (!text(binding.fUsbarsenalEtIdproduct).matches("^0x[0-9a-fA-F]{4}$")) {
            binding.fUsbarsenalTilIdproduct.setError(getString(R.string.nh_usb_err_vendor_product));
            ok = false;
        }
        if (!text(binding.fUsbarsenalEtManufacturer).matches("^\\w+$|^$")) {
            binding.fUsbarsenalTilManufacturer.setError(getString(R.string.nh_usb_err_word));
            ok = false;
        }
        if (!text(binding.fUsbarsenalEtProduct).matches("^\\w+$|^$")) {
            binding.fUsbarsenalTilProduct.setError(getString(R.string.nh_usb_err_word));
            ok = false;
        }
        if (!text(binding.fUsbarsenalEtSerialnumber).matches("^[0-9A-Z]{10}$|^$")) {
            binding.fUsbarsenalTilSerialnumber.setError(getString(R.string.nh_usb_err_serial));
            ok = false;
        }
        return ok;
    }

    private void setMountButtonsEnabled(boolean enabled) {
        if (binding == null) return;
        binding.fUsbarsenalBtnMountImage.setEnabled(enabled);
        binding.fUsbarsenalBtnUnmountImage.setEnabled(enabled);
    }

    private void actionBusy() {
        if (binding == null) return;
        binding.fUsbarsenalStatusAction.setStatus(TechStatus.RUNNING, getString(R.string.nh_usb_action_busy));
        binding.fUsbarsenalRunbar.setBusy(true);
        binding.fUsbarsenalRunbar.setRunEnabled(false);
    }

    private void actionDone(int wordRes) {
        if (binding == null) return;
        binding.fUsbarsenalStatusAction.setStatus(TechStatus.ON, getString(wordRes));
        binding.fUsbarsenalRunbar.setBusy(false);
        binding.fUsbarsenalRunbar.setRunEnabled(configfsSupported);
        binding.fUsbarsenalRunbar.setStatus(TechStatus.ON, getString(wordRes));
    }

    private void actionFailed(@Nullable CommandResult result) {
        if (binding == null) return;
        binding.fUsbarsenalStatusAction.setStatus(TechStatus.ERROR, getString(R.string.nh_usb_action_failed));
        binding.fUsbarsenalRunbar.setBusy(false);
        binding.fUsbarsenalRunbar.setRunEnabled(configfsSupported);
        binding.fUsbarsenalRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_usb_action_failed));
        if (result != null) console(result.describeFailure());
    }

    private void observe(LiveData<CommandState> live, Observer<CommandState> observer) {
        live.observe(getViewLifecycleOwner(), observer);
    }

    private void console(String line) {
        consoleBuffer.append(line);
    }

    /** HidFragment.logToConsole seam: append a line to this screen's console buffer. */
    void logToConsole(String line) {
        console(line);
    }

    private String currentTarget() {
        return currentTarget;
    }

    /** "Windows"→win, "Linux"→lnx, "Mac OS"→mac (legacy usbarsenal script flags). */
    private String targetFlag() {
        if ("Windows".equals(currentTarget)) return "win";
        if ("Linux".equals(currentTarget)) return "lnx";
        if ("Mac OS".equals(currentTarget)) return "mac";
        return "";
    }

    private String currentFunction() {
        CharSequence t = binding.fUsbarsenalSprUsbfunctions.getText();
        return t == null ? "reset" : t.toString();
    }

    /** DB key for the switch row: function plus the ",adb" suffix when ADB is on. */
    private String functionKey() {
        String function = currentFunction();
        if (binding.fUsbarsenalToggleAdb.isChecked() && !initExists && !"reset".equals(function)) {
            return function + ",adb";
        }
        return function;
    }

    private int networkAttackModePosition() {
        int position = networkModeAdapter.getPosition(text(binding.fUsbarsenalSprNetworkattackmode));
        return position >= 0 ? position : 0;
    }

    private String storageFunctionName() {
        return usbStorageFunctionName != null ? usbStorageFunctionName : STORAGE_FUNC_FALLBACK;
    }

    private static String lunProperty(String function, String property) {
        return "/config/usb_gadget/g1/functions/" + function + "/lun.0/" + property;
    }

    private static String text(TextView view) {
        CharSequence t = view.getText();
        return t == null ? "" : t.toString();
    }
}
