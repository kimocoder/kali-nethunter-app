package com.offsec.nethunter;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.HidBinding;
import com.offsec.nethunter.utils.NhPaths;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

/**
 * HID attacks host: interface status (probed, never guessed), the three payload
 * tabs, one shared command console, and a sticky run bar whose state comes from
 * RootCommand's LiveData. The menu's "Execute attack" is an alias for the run
 * bar's primary button — both drive the same state machine.
 */
public class HidFragment extends Fragment {
    private static final String ARG_SECTION_NUMBER = "section_number";

    /** Keyboard layout codes, indexed like nh_hid_keyboard_layouts. */
    private static final String[] KEYBOARD_LAYOUT_CODES =
            {"us", "be", "uk", "dk", "fr", "de", "it", "no", "pt", "ru", "es", "sv", "cm", "ca", "hu"};
    /** bootkali command suffixes, indexed like nh_hid_uac_platforms. */
    private static final String[] UAC_BYPASS_SUFFIXES = {"", "-elevated-win7", "-elevated-win8", "-elevated-win10"};

    /** Real HID state: both gadget nodes must be world-writable (the check_HID_enable contract). */
    private static final String HID_CHECK_COMMAND =
            "[ \"$(stat -c %a /dev/hidg0 2>/dev/null)\" = 666 ]"
                    + " && [ \"$(stat -c %a /dev/hidg1 2>/dev/null)\" = 666 ] && echo 1 || echo 0";
    /** Why HID is off, in the legacy order: USB Arsenal config, then fixable permissions, then kernel. */
    private static final String HID_TRIAGE_COMMAND =
            "if [ -d /config/usb_gadget/g1 ]; then echo arsenal;"
                    + " elif [ -e /dev/hidg0 ]; then echo fix; else echo kernel; fi";

    private HidBinding binding;
    private SharedPreferences sharedpreferences;
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private ServiceProbe.Monitor hidProbe;
    private LiveData<CommandState> attackRun;
    private LiveData<CommandState> resetRun;
    private CommandState attackState;
    private ServiceStatus hidState = ServiceStatus.UNKNOWN;
    private String configFilePath;
    private boolean attackRunning;      // from CommandState, never from button text
    private boolean attackReported;     // terminal lines land in the console once, not per rotation
    private boolean resetReported;

    public static HidFragment newInstance(int sectionNumber) {
        HidFragment fragment = new HidFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RootCommand.init(requireContext().getApplicationContext());
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = HidBinding.inflate(inflater, container, false);
        sharedpreferences = requireActivity().getSharedPreferences(
                BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        configFilePath = NhPaths.CHROOT_PATH() + "/var/www/html/powersploit-payload";

        binding.pagerHid.setAdapter(new TabsAdapter(this));
        // Console slot copy (component defaults speak of items; this slot streams a transcript)
        binding.hidConsoleEmpty.setTitle(R.string.nh_hid_console_empty_title);
        binding.hidConsoleEmpty.setDetail(R.string.nh_hid_console_empty_detail);
        // Hook menu invalidation to page changes (Source only exists on the PowerSploit tab)
        binding.pagerHid.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                requireActivity().invalidateOptionsMenu();
            }
        });
        new TabLayoutMediator(binding.tabLayoutHid, binding.pagerHid, (tab, position) ->
                tab.setText(tabTitle(position))).attach();

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.hid, menu);
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                if (binding == null) return;
                MenuItem sourceButton = menu.findItem(R.id.source_button);
                if (sourceButton != null) {
                    boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
                    sourceButton.setVisible(binding.pagerHid.getCurrentItem() == 0 && !iswatch);
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.start_service) {
                    onExecuteTapped();
                    return true;
                } else if (id == R.id.admin) {
                    openUacBypassDialog();
                    return true;
                } else if (id == R.id.chooseLanguage) {
                    openLanguageDialog();
                    return true;
                } else if (id == R.id.source_button) {
                    Intent i = new Intent(requireActivity(), EditSourceActivity.class);
                    i.putExtra("path", configFilePath);
                    startActivity(i);
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.hidConsole.attachTo(consoleBuffer);
        // The empty state speaks while the buffer is empty, so a fresh session
        // is never a featureless box (audio/macchanger pattern).
        consoleBuffer.live().observe(getViewLifecycleOwner(), lines -> updateConsoleEmptyState());

        binding.hidRunBar.setRunLabel(R.string.execute_attack);
        binding.hidRunBar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        binding.hidRunBar.setOnRunListener(this::onExecuteTapped);
        binding.hidRunBar.setSecondaryListener(this::resetUsb);

        hidProbe = ServiceProbe.monitor(HID_CHECK_COMMAND);
        hidProbe.live().observe(getViewLifecycleOwner(), this::onHidState);
        hidProbe.refresh();

        // Runs started before rotation keep driving the bar from their LiveData.
        if (attackRun != null) attackRun.observe(getViewLifecycleOwner(), this::onAttackState);
        if (resetRun != null) resetRun.observe(getViewLifecycleOwner(), this::onResetState);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private int tabTitle(int position) {
        switch (position) {
            case 0:
                return R.string.nh_hid_title_powersploit;
            case 1:
                return R.string.nh_hid_title_windows_cmd;
            default:
                return R.string.nh_hid_title_powershell_http;
        }
    }

    /** One console line from a tab (save results); the host owns the console. */
    public void logToConsole(String line) {
        consoleBuffer.append(line);
    }

    /** Console wins as soon as the buffer holds anything; until then the empty copy shows. */
    private void updateConsoleEmptyState() {
        if (binding == null) return;
        boolean showEmpty = consoleBuffer.snapshot().isEmpty();
        binding.hidConsoleEmpty.setVisibility(showEmpty ? View.VISIBLE : View.GONE);
        binding.hidConsole.setVisibility(showEmpty ? View.GONE : View.VISIBLE);
    }

    // ---------- Execute / stop (run bar primary + menu alias) ----------

    private void onExecuteTapped() {
        if (binding == null) return;
        if (attackRunning) {
            stopAttack();
            return;
        }
        if (hidState == ServiceStatus.UNKNOWN) {
            // Probe still in flight; answer with state, not a false start.
            binding.hidRunBar.setStatusText(getString(R.string.nh_hid_checking));
            hidProbe.refresh();
            return;
        }
        if (!hidState.isOn()) {
            guideHidDisabled();
            return;
        }
        startAttack();
    }

    private void startAttack() {
        String command = attackCommand();
        if (command == null || binding == null) return;
        attackReported = false;
        consoleBuffer.append("$ " + command);
        attackRun = RootCommand.run(consoleBuffer, command);
        attackRun.observe(getViewLifecycleOwner(), this::onAttackState);
    }

    /** The bootkali line for the current tab, UAC bypass and keyboard layout; null when there is none. */
    private String attackCommand() {
        if (binding == null) return null;
        int uacIndex = sharedpreferences.getInt("UACBypassIndex", 0);
        if (uacIndex < 0 || uacIndex >= UAC_BYPASS_SUFFIXES.length) {
            consoleBuffer.append(getString(R.string.nh_hid_no_option));
            binding.hidRunBar.setStatus(TechStatus.ERROR, getString(R.string.nh_hid_no_option));
            return null;
        }
        String suffix = UAC_BYPASS_SUFFIXES[uacIndex];
        String lang = keyboardLayoutCode();
        int pageNum = binding.pagerHid.getCurrentItem();
        if (pageNum == 0) {
            return NhPaths.APP_SCRIPTS_PATH + "/bootkali start-rev-met" + suffix + " --" + lang;
        }
        if (pageNum == 1) {
            return NhPaths.APP_SCRIPTS_PATH + "/bootkali hid-cmd" + suffix + " --" + lang;
        }
        // The Powershell HTTP payload is served, not typed; there is no bootkali attack for it.
        consoleBuffer.append(getString(R.string.nh_hid_no_attack_detail));
        binding.hidRunBar.setStatus(TechStatus.ERROR, getString(R.string.nh_hid_no_attack));
        return null;
    }

    private String keyboardLayoutCode() {
        int index = sharedpreferences.getInt("HIDKeyboardLayoutIndex", 0);
        if (index < 0 || index >= KEYBOARD_LAYOUT_CODES.length) index = 0;
        return KEYBOARD_LAYOUT_CODES[index];
    }

    private void stopAttack() {
        if (attackState instanceof CommandState.Running) {
            ((CommandState.Running) attackState).cancel();
        }
    }

    private void onAttackState(CommandState state) {
        if (binding == null) return;
        attackState = state;
        if (state.isRunning()) {
            attackRunning = true;
            binding.hidRunBar.setBusy(true);
            binding.hidRunBar.setRunLabel(R.string.nh_hid_stop_attack);
            binding.hidRunBar.getSecondaryButton().setEnabled(false);
            binding.hidRunBar.setStatusText(((CommandState.Running) state).cancelRequested()
                    ? getString(R.string.nh_hid_attack_stopping)
                    : getString(R.string.nh_hid_attack_running));
            return;
        }
        attackRunning = false;
        binding.hidRunBar.setBusy(false);
        binding.hidRunBar.setRunLabel(R.string.execute_attack);
        binding.hidRunBar.getSecondaryButton().setEnabled(true);
        if (attackReported) return;
        attackReported = true;
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded) {
            binding.hidRunBar.setStatus(TechStatus.ON, getString(R.string.nh_hid_attack_done));
            consoleBuffer.append(getString(R.string.nh_hid_attack_done));
        } else if (state instanceof CommandState.Cancelled) {
            binding.hidRunBar.setStatus(TechStatus.OFF, getString(R.string.nh_hid_attack_stopped));
            consoleBuffer.append(getString(R.string.nh_hid_attack_stopped));
        } else {
            String why = result != null ? result.describeFailure()
                    : getString(R.string.nh_cmd_failed, -1);
            binding.hidRunBar.setStatus(TechStatus.ERROR, why);
            consoleBuffer.append(why);
        }
    }

    // ---------- Reset USB (run bar secondary) ----------

    /**
     * Mirrors BadusbFragment's stop: the modern name first when a full install
     * put it on the root shell's PATH, else the lollipop pair this app ships
     * into its scripts dir. The bare modern name under APP_SCRIPTS_PATH does
     * not exist there and only yields exit 127.
     */
    private static String resetCommand() {
        return "if command -v stop-badusb >/dev/null 2>&1; then stop-badusb; else "
                + OwnedProcess.quote(NhPaths.APP_SCRIPTS_PATH + "/stop-badusb-lollipop") + "; fi";
    }

    private void resetUsb() {
        if (binding == null || attackRunning) return;
        // Real in-flight check from the runner's state, never a sticky boolean.
        if (resetRun != null && !CommandState.finished(resetRun)) return;
        resetReported = false;
        String command = resetCommand();
        consoleBuffer.append("$ " + command);
        resetRun = RootCommand.run(consoleBuffer, command);
        resetRun.observe(getViewLifecycleOwner(), this::onResetState);
        binding.hidRunBar.getSecondaryButton().setEnabled(false);
        binding.hidRunBar.setStatusText(getString(R.string.nh_hid_resetting));
    }

    private void onResetState(CommandState state) {
        if (binding == null) return;
        if (state.isRunning()) {
            binding.hidRunBar.getSecondaryButton().setEnabled(false);
            if (!attackRunning) binding.hidRunBar.setStatusText(getString(R.string.nh_hid_resetting));
            return;
        }
        binding.hidRunBar.getSecondaryButton().setEnabled(true);
        if (resetReported || attackRunning) return;
        resetReported = true;
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded) {
            binding.hidRunBar.setStatus(TechStatus.ON, getString(R.string.nh_hid_reset_done));
            consoleBuffer.append(getString(R.string.nh_hid_reset_done));
        } else {
            String why = result != null ? result.describeFailure()
                    : getString(R.string.nh_cmd_failed, -1);
            binding.hidRunBar.setStatus(TechStatus.ERROR, why);
            consoleBuffer.append(why);
        }
    }

    // ---------- HID interface state ----------

    private void onHidState(ServiceStatus status) {
        hidState = status;
        if (binding == null) return;
        binding.hidInterfaceStatus.setStatus(toTechStatus(status));
    }

    private static TechStatus toTechStatus(ServiceStatus status) {
        switch (status) {
            case ON:
                return TechStatus.ON;
            case OFF:
                return TechStatus.OFF;
            case ERROR:
                return TechStatus.ERROR;
            default:
                return TechStatus.UNKNOWN;
        }
    }

    /** HID is off: run the triage, then follow the legacy guidance in the console. */
    private void guideHidDisabled() {
        RootCommand.run(HID_TRIAGE_COMMAND).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            String out = result != null ? result.stdout.trim() : "";
            if (state instanceof CommandState.Succeeded && out.contains("fix")) {
                fixHidPermissions();
            } else if (state instanceof CommandState.Succeeded && out.contains("arsenal")) {
                guide(getString(R.string.nh_hid_guidance_usb_arsenal));
            } else if (state instanceof CommandState.Succeeded) {
                guide(getString(R.string.nh_hid_guidance_kernel));
            } else {
                String why = result != null ? result.describeFailure()
                        : getString(R.string.nh_cmd_failed, -1);
                consoleBuffer.append(why);
                if (binding != null) binding.hidRunBar.setStatus(TechStatus.ERROR, why);
            }
        });
    }

    private void guide(String message) {
        consoleBuffer.append(message);
        if (binding != null) binding.hidRunBar.setStatusText(message);
    }

    private void fixHidPermissions() {
        consoleBuffer.append(getString(R.string.nh_hid_guidance_fixing));
        if (binding != null) binding.hidRunBar.setStatusText(getString(R.string.nh_hid_guidance_fixing));
        RootCommand.run(consoleBuffer, "chmod 666 /dev/hidg*").observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                consoleBuffer.append(getString(R.string.nh_hid_guidance_fixed));
                // The probe decides whether it actually worked.
                hidProbe.refresh();
            } else {
                CommandResult result = state.result();
                String why = result != null ? result.describeFailure()
                        : getString(R.string.nh_cmd_failed, -1);
                consoleBuffer.append(why);
            }
        });
    }

    // ---------- Preference dialogs ----------

    private void openUacBypassDialog() {
        int checked = sharedpreferences.getInt("UACBypassIndex", 0);
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.admin)
                .setSingleChoiceItems(R.array.nh_hid_uac_platforms, checked, (dialog, which) ->
                        sharedpreferences.edit().putInt("UACBypassIndex", which).apply())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void openLanguageDialog() {
        int checked = sharedpreferences.getInt("HIDKeyboardLayoutIndex", 0);
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.choose_language)
                .setSingleChoiceItems(R.array.nh_hid_keyboard_layouts, checked, (dialog, which) ->
                        sharedpreferences.edit().putInt("HIDKeyboardLayoutIndex", which).apply())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    public static class TabsAdapter extends FragmentStateAdapter {
        public TabsAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case 0:
                    return new HidPowerSploitFragment();
                case 1:
                    return new HidWindowsCmdFragment();
                default:
                    return new HidPowershellHttpFragment();
            }
        }

        @Override
        public int getItemCount() {
            return 3;
        }
    }
}
