package com.offsec.nethunter;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CarsenalMsfBinding;
import com.offsec.nethunter.databinding.NhCansimOptionFieldBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * CARsenal MSF tab: ELM327 relay + Metasploit automotive modules. The module
 * list loads through RootCommand (loading/error states are real), option
 * fields are generated into a TechFormSection, and every run action keeps its
 * terminal routing — in-app terminal when the preference says so — with an
 * honest launched/sent state instead of a success toast.
 */
public class CarsenalMsfFragment extends CarsenalShared {
    // Map module keys (derived from selected_module without .rb, lowercased) to string resources
    private static final Map<String, Integer> MODULE_INFO_STRING_IDS = new HashMap<>();
    private static final Map<String, Integer> MODULE_SET_STRING_IDS = new HashMap<>();
    static {
        // Info strings
        MODULE_INFO_STRING_IDS.put("local_hwbridge", R.string.module_info_local_hwbridge);
        MODULE_INFO_STRING_IDS.put("connect", R.string.module_info_connect);
        MODULE_INFO_STRING_IDS.put("can_flood", R.string.module_info_can_flood);
        MODULE_INFO_STRING_IDS.put("canprobe", R.string.module_info_canprobe);
        MODULE_INFO_STRING_IDS.put("diagnostic_state", R.string.module_info_diagnostic_state);
        MODULE_INFO_STRING_IDS.put("ecu_hard_reset", R.string.module_info_ecu_hard_reset);
        MODULE_INFO_STRING_IDS.put("getvinfo", R.string.module_info_getvinfo);
        MODULE_INFO_STRING_IDS.put("identifymodules", R.string.module_info_identifymodules);
        MODULE_INFO_STRING_IDS.put("malibu_overheat", R.string.module_info_malibu_overheat);
        MODULE_INFO_STRING_IDS.put("mazda_ic_mover", R.string.module_info_mazda_ic_mover);
        MODULE_INFO_STRING_IDS.put("pdt", R.string.module_info_pdt);

        // Options strings
        MODULE_SET_STRING_IDS.put("local_hwbridge", R.string.module_set_local_hwbridge);
        MODULE_SET_STRING_IDS.put("connect", R.string.module_set_connect);
        MODULE_SET_STRING_IDS.put("can_flood", R.string.module_set_can_flood);
        MODULE_SET_STRING_IDS.put("canprobe", R.string.module_set_canprobe);
        MODULE_SET_STRING_IDS.put("diagnostic_state", R.string.module_set_diagnostic_state);
        MODULE_SET_STRING_IDS.put("ecu_hard_reset", R.string.module_set_ecu_hard_reset);
        MODULE_SET_STRING_IDS.put("getvinfo", R.string.module_set_getvinfo);
        MODULE_SET_STRING_IDS.put("identifymodules", R.string.module_set_identifymodules);
        MODULE_SET_STRING_IDS.put("malibu_overheat", R.string.module_set_malibu_overheat);
        MODULE_SET_STRING_IDS.put("mazda_ic_mover", R.string.module_set_mazda_ic_mover);
        MODULE_SET_STRING_IDS.put("pdt", R.string.module_set_pdt);
    }

    private static final String MODULES_CMD =
            "basename /usr/share/metasploit-framework/modules/auxiliary/server/local_hwbridge.rb && "
                    + "basename /usr/share/metasploit-framework/modules/auxiliary/client/hwbridge/connect.rb && "
                    + "ls /usr/share/metasploit-framework/modules/post/hardware/automotive/";

    private final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private CarsenalMsfBinding binding;
    private String selected_caniface;
    private String selected_module;
    private final Map<String, TextInputEditText> moduleOptionInputs = new LinkedHashMap<>();
    private final List<View> generatedOptionViews = new ArrayList<>();

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalMsfBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext());

        // Device interface spinner + refresh (shared util keeps the ids load-bearing)
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                binding.deviceInterface,
                binding.refreshUSB,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> selected_caniface = iface
        );

        // ELM327 relay: terminal routing, honest launched state
        binding.runRelay.setOnClickListener(v -> runElm327Relay());

        loadModules();

        binding.infoModule.setOnClickListener(v -> showModuleInfoDialog());
        binding.setModule.setOnClickListener(v -> setModuleOptions());

        binding.runbar.setOnRunListener(this::runModule);
        binding.runbar.setSecondaryListener(this::startMsfConsole);

        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Override
    public void onDestroy() {
        executorService.shutdown();
        super.onDestroy();
    }

    ////
    //// Module list: RootCommand chroot run with a real loading state
    ////

    private void loadModules() {
        binding.msfModulesStatus.setStatus(TechStatus.UNKNOWN,
                getString(R.string.nh_cansim_msf_modules_loading));
        binding.msfModulesSpinner.setAdapter(
                headerAdapter(getString(R.string.nh_cansim_msf_loading_item)));
        binding.msfModulesSpinner.setSelection(0);
        resetOptionsEmptyState();

        RootCommand.runChroot(MODULES_CMD).observe(getViewLifecycleOwner(), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            if (state instanceof CommandState.Succeeded) {
                List<String> modules = parseModules(result.stdout);
                populateModules(modules);
                if (modules.isEmpty()) {
                    binding.msfModulesStatus.setStatus(TechStatus.OFF,
                            getString(R.string.nh_cansim_msf_modules_none));
                } else {
                    binding.msfModulesStatus.setStatus(TechStatus.ON,
                            getString(R.string.nh_cansim_msf_modules_count, modules.size()));
                }
            } else {
                selected_module = null;
                binding.msfModulesSpinner.setAdapter(
                        headerAdapter(getString(R.string.nh_cansim_msf_module_none)));
                binding.msfModulesStatus.setStatus(TechStatus.ERROR,
                        getString(R.string.nh_cansim_msf_modules_failed));
                showModuleInfo(result != null
                        ? result.describeFailure() : getString(R.string.nh_cansim_msf_modules_failed));
                // the options empty state doubles as the error state with a retry
                binding.moduleOptionsEmpty.setTone(TechEmptyView.TONE_ERROR);
                binding.moduleOptionsEmpty.setTitle(getString(R.string.nh_cansim_msf_modules_failed));
                binding.moduleOptionsEmpty.setDetail(result != null
                        ? result.describeFailure() : getString(R.string.nh_cansim_msf_modules_failed));
                binding.moduleOptionsEmpty.setRetryListener(this::loadModules);
            }
        });
    }

    private void resetOptionsEmptyState() {
        binding.moduleOptionsEmpty.setTone(TechEmptyView.TONE_EMPTY);
        binding.moduleOptionsEmpty.setTitle(getString(R.string.nh_cansim_msf_options_empty_title));
        binding.moduleOptionsEmpty.setDetail(getString(R.string.nh_cansim_msf_options_empty_detail));
        binding.moduleOptionsEmpty.setRetryListener(null);
    }

    private static List<String> parseModules(String stdout) {
        List<String> modules = new ArrayList<>();
        if (stdout == null) return modules;
        for (String line : stdout.split("\n")) {
            String name = line.trim();
            if (!name.isEmpty()) modules.add(name);
        }
        return modules;
    }

    private void populateModules(List<String> modules) {
        ArrayList<String> entries = new ArrayList<>();
        entries.add(getString(R.string.nh_cansim_msf_spinner_prompt));
        if (modules.isEmpty()) {
            entries.add(getString(R.string.nh_cansim_msf_module_none));
        } else {
            entries.addAll(modules);
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                android.R.layout.simple_spinner_item, entries) {
            @Override
            public boolean isEnabled(int position) { return position != 0; }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                TextView tv = (TextView) view;
                tv.setTextColor(ContextCompat.getColor(getContext(),
                        position == 0 ? R.color.system_tab_text : R.color.md_theme_dark_onSurface));
                return view;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.msfModulesSpinner.setAdapter(adapter);

        // restore the last pick; the listener records it again
        int saved = sharedpreferences.getInt("selected_module", 0);
        if (saved > 0 && saved < entries.size()) {
            binding.msfModulesSpinner.setSelection(saved);
        } else {
            binding.msfModulesSpinner.setSelection(0);
        }

        binding.msfModulesSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                if (pos != 0) {
                    selected_module = parentView.getItemAtPosition(pos).toString();
                    sharedpreferences.edit().putInt("selected_module", pos).apply();
                    // stale options from the previous module must not survive a switch
                    clearGeneratedOptions();
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
                selected_module = null;
            }
        });

        // the listener misses the programmatic restore above; adopt it now
        int restoredPos = binding.msfModulesSpinner.getSelectedItemPosition();
        if (restoredPos > 0 && restoredPos < entries.size()) {
            selected_module = entries.get(restoredPos);
        }
    }

    /** Prompt-only adapter used while loading and after a failed listing. */
    @NonNull
    private ArrayAdapter<String> headerAdapter(String secondEntry) {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(),
                android.R.layout.simple_spinner_item,
                new String[]{getString(R.string.nh_cansim_msf_spinner_prompt), secondEntry}) {
            @Override
            public boolean isEnabled(int position) { return false; }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    ////
    //// Info / Set
    ////

    private void showModuleInfoDialog() {
        String noneItem = getString(R.string.nh_cansim_msf_module_none);
        if (selected_module == null || selected_module.equals(noneItem)) {
            showModuleInfo(getString(R.string.nh_cansim_msf_select_module));
            return;
        }

        String moduleNameKey = selected_module.replace(".rb", "").toLowerCase();
        Integer resIdObj = MODULE_INFO_STRING_IDS.get(moduleNameKey);
        if (resIdObj == null || resIdObj == 0) {
            showModuleInfo(getString(R.string.nh_cansim_msf_no_info));
            return;
        }

        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_cansim_msf_info_title)
                .setMessage(resIdObj)
                .setPositiveButton(R.string.nh_cansim_msf_close, null)
                .show();
    }

    private void setModuleOptions() {
        String noneItem = getString(R.string.nh_cansim_msf_module_none);
        if (selected_module == null || selected_module.equals(noneItem)) {
            showModuleInfo(getString(R.string.nh_cansim_msf_select_module));
            return;
        }

        String moduleKey = selected_module.replace(".rb", "").toLowerCase().trim();
        Integer optionsStringIdObj = MODULE_SET_STRING_IDS.get(moduleKey);
        if (optionsStringIdObj == null || optionsStringIdObj == 0) {
            showModuleInfo(getString(R.string.can_no_options_for_module));
            return;
        }

        generateOptionFields(getString(optionsStringIdObj).split("\n"));
    }

    /** Turns the module's "name|default|required" lines into Tech form rows. */
    private void generateOptionFields(String[] optionLines) {
        clearGeneratedOptions();
        binding.moduleOptionsEmpty.setVisibility(View.GONE);
        binding.moduleInfoText.setVisibility(View.GONE);

        for (String line : optionLines) {
            line = line.trim();
            if (line.isEmpty()) continue;

            if (!line.contains("|")) {
                MaterialTextView header = new MaterialTextView(requireContext());
                header.setText(line);
                TextViewCompat.setTextAppearance(header, R.style.Tech_Text_Caption);
                addOptionView(header);
                continue;
            }

            String[] parts = line.split("\\|");
            String name = parts.length > 0 ? parts[0].trim() : "";
            String defaultVal = parts.length > 1 ? parts[1].trim() : "";
            String required = parts.length > 2 ? parts[2].trim() : "optional";
            if (name.isEmpty()) continue;

            NhCansimOptionFieldBinding field = NhCansimOptionFieldBinding.inflate(
                    getLayoutInflater(), binding.moduleOptionsContainer, false);
            field.optionInputLayout.setHint(getString(R.string.nh_cansim_option_label, name, required));
            field.optionInput.setText(defaultVal);
            moduleOptionInputs.put(name, field.optionInput);
            addOptionView(field.getRoot());
        }
    }

    /** Generated rows sit above the info line; removal is tracked, not blanket. */
    private void addOptionView(View view) {
        int infoIndex = binding.moduleOptionsContainer.indexOfChild(binding.moduleInfoText);
        binding.moduleOptionsContainer.addView(view, Math.max(infoIndex, 0));
        generatedOptionViews.add(view);
    }

    private void clearGeneratedOptions() {
        for (View view : generatedOptionViews) {
            binding.moduleOptionsContainer.removeView(view);
        }
        generatedOptionViews.clear();
        moduleOptionInputs.clear();
        binding.moduleOptionsEmpty.setVisibility(View.VISIBLE);
    }

    /** Mono status line under the options: honest messages, no toasts. */
    private void showModuleInfo(CharSequence message) {
        binding.moduleInfoText.setVisibility(View.VISIBLE);
        binding.moduleInfoText.setText(message);
    }

    ////
    //// Run actions — terminal routing preserved
    ////

    private void runElm327Relay() {
        if (selected_caniface == null || selected_caniface.isEmpty()
                || selected_caniface.equals("Interfaces")) {
            setRunBarNotice(getString(R.string.nh_cansim_select_iface), TechStatus.ERROR);
            return;
        }
        String baudSpeed = binding.baudSpeed.getText() != null
                ? binding.baudSpeed.getText().toString() : "";
        String baudValue = baudSpeed.isEmpty() ? "" : " -b " + baudSpeed;

        // busy while the routing dispatches; launched once the terminal owns it
        binding.runbar.setBusy(true);
        binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_cansim_relay_launching));
        run_cmd("/usr/share/metasploit-framework/tools/hardware/elm327_relay.rb -s "
                + selected_caniface + baudValue);
        setRunBarNotice(getString(R.string.nh_cansim_relay_launched), TechStatus.RUNNING);
    }

    private void startMsfConsole() {
        boolean inappterm = sharedpreferences.getBoolean("inapp_terminal_enabled", false);
        // busy while the routing dispatches; launched once the terminal owns it
        binding.runbar.setBusy(true);
        binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_cansim_msf_launching));
        if (inappterm) {
            run_cmd_inapp("msfconsole -q");
        } else {
            // use screen if inapp disabled
            String externalCmd =
                    "msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n); "
                            + "if [ -n \"$msfsession\" ]; then "
                            + "screen -wipe; screen -d \"$msfsession\"; screen -r \"$msfsession\"; "
                            + "else screen -wipe; screen -S msf -m msfconsole; exit; fi";
            run_cmd(externalCmd);
        }
        setRunBarNotice(getString(R.string.nh_cansim_msf_launched), TechStatus.RUNNING);
    }

    private void runModule() {
        String noneItem = getString(R.string.nh_cansim_msf_module_none);
        if (selected_module == null || selected_module.equals(noneItem)) {
            showModuleInfo(getString(R.string.nh_cansim_msf_select_module));
            return;
        }

        if (moduleOptionInputs.isEmpty()) {
            showModuleInfo(getString(R.string.nh_cansim_msf_set_first));
            return;
        }

        boolean inappterm = sharedpreferences.getBoolean("inapp_terminal_enabled", false);
        String moduleName = selected_module.replace(".rb", "");

        // One command per option entry; in-app lines go to the terminal, the
        // outside-terminal flavor stuffs them into the screen msf session.
        List<String> commands = new ArrayList<>();
        StringBuilder msfCmd = new StringBuilder();

        if (moduleName.equals("connect")) {
            msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use auxiliary/client/hwbridge/")
                    .append(moduleName)
                    .append("`echo -ne '\\015'`");
            commands.add("use auxiliary/client/hwbridge/" + moduleName);
        } else if (moduleName.equals("local_hwbridge")) {
            msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use auxiliary/server/")
                    .append(moduleName)
                    .append("`echo -ne '\\015'`");
            commands.add("use auxiliary/server/" + moduleName);
        } else {
            msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use post/hardware/automotive/")
                    .append(moduleName)
                    .append("`echo -ne '\\015'`");
            commands.add("use post/hardware/automotive/" + moduleName);
        }

        for (Map.Entry<String, TextInputEditText> entry : moduleOptionInputs.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue().getText().toString().trim();

            if (!value.isEmpty()) {
                // sanitize single quotes so the value can be safely single-quoted on the shell
                String sanitized = value.replace("'", "'\"'\"'");
                msfCmd.append("set ").append(key.toUpperCase()).append(" '").append(sanitized).append("'`echo -ne '\\015'`");
                commands.add("set " + key.toUpperCase() + " '" + sanitized + "'");
            }
        }

        // final run command
        msfCmd.append("run\"`echo -ne '\\015'`;screen -d -r $msfsession;exit");
        commands.add("run");

        if (inappterm) {
            binding.runbar.setBusy(true);
            binding.runbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_cansim_msf_sending));
            executorService.submit(() -> {
                for (String cmd : commands) {
                    run_cmd_inapp(cmd);
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                mainHandler.post(() -> {
                    if (binding == null) return;
                    binding.runbar.setBusy(false);
                    setRunBarNotice(getString(R.string.nh_cansim_msf_sent), TechStatus.RUNNING);
                });
            });
        } else {
            run_cmd(msfCmd.toString());
            setRunBarNotice(getString(R.string.nh_cansim_msf_sent), TechStatus.RUNNING);
        }
    }

    private void setRunBarNotice(CharSequence notice, TechStatus tone) {
        binding.runbar.setBusy(false);
        binding.runbar.setStatus(tone, notice);
    }
}
