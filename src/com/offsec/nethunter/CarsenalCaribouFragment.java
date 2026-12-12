package com.offsec.nethunter;

import android.content.Context;
import android.os.Bundle;import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CarsenalCaribouBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalCaribouFragment extends CarsenalShared {
    // Module/submodule names are caringcaribou command tokens, not copy; the
    // spinner hint rows are. Compared literally, so they stay literal.
    private static final String[] MODULES = {
            "Dump", "Fuzzer", "Listener", "module_template", "Send", "UDS", "UDS_Fuzz", "XCP"};

    private final ShellExecuter exe = new ShellExecuter();   // SpinnerUtils legacy parameter
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    private CarsenalCaribouBinding binding;
    private CarsenalCaribouViewModel model;
    private String selectedCaniface = SpinnerUtils.IFACE_HINT;
    private String moduleHint;
    private String subModuleHint;

    private ArrayAdapter<String> createDisabledFirstItemAdapter(String[] items) {
        return new ArrayAdapter<String>(requireContext(), android.R.layout.simple_spinner_item, items) {
            @Override
            public boolean isEnabled(int position) {
                return position != 0;
            }

            @Override
            public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                View view = super.getDropDownView(position, convertView, parent);
                TextView tv = (TextView) view;
                tv.setTextColor(ContextCompat.getColor(requireContext(), position == 0
                        ? R.color.system_tab_text : R.color.md_theme_dark_onSurface));
                return view;
            }
        };
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalCaribouBinding.inflate(inflater, container, false);
        model = new ViewModelProvider(this).get(CarsenalCaribouViewModel.class);
        moduleHint = getString(R.string.nh_cancar_module_hint);
        subModuleHint = getString(R.string.nh_cancar_submodule_hint);
        RootCommand.init(requireContext().getApplicationContext());

        // Real state: probed interface + last action; console holds launch notes
        model.state().observe(getViewLifecycleOwner(), this::renderState);
        binding.console.attachTo(model.console());
        binding.consoleEmpty.setDetail(getString(R.string.nh_cancar_console_empty_detail));
        model.console().live().observe(getViewLifecycleOwner(), this::renderConsoleState);
        binding.paramsEmpty.setDetail(getString(R.string.nh_cancar_params_empty_detail));

        setupUdsSpinners();
        setupInterfacePicker();
        setupModulePickers();

        binding.runbar.setOnRunListener(this::runSelectedModule);
        renderRunBar();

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

    private void renderState(CarsenalCaribouViewModel.State state) {
        if (binding == null) return;
        binding.statusIface.setStatus(state.ifaceStatus, state.ifaceWord);
        binding.statusAction.setStatus(state.actionStatus, state.actionWord);
        renderRunBar();
    }

    private void renderConsoleState(java.util.List<String> lines) {
        if (binding == null) return;
        binding.consoleEmpty.setVisibility(
                lines == null || lines.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ---- run bar: enabled from real readiness, status hints say what's missing --

    private void renderRunBar() {
        if (binding == null) return;
        CarsenalCaribouViewModel.State state = model.state().getValue();
        if (state == null) return;

        boolean ready = readyToRun();
        binding.runbar.setRunEnabled(ready);
        if (state.actionStatus == TechStatus.ERROR) {
            binding.runbar.setStatus(TechStatus.ERROR, state.actionWord);
        } else if (state.actionStatus == TechStatus.ON) {
            binding.runbar.setStatus(TechStatus.ON, state.actionWord);
        } else if (!ifaceReal()) {
            binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_cancar_err_iface));
        } else if (!ready) {
            binding.runbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_cancar_err_module));
        } else {
            binding.runbar.setStatus(TechStatus.UNKNOWN, selectedModuleLabel());
        }
    }

    private boolean ifaceReal() {
        return !selectedCaniface.trim().isEmpty()
                && !SpinnerUtils.IFACE_HINT.equals(selectedCaniface) && !"None".equals(selectedCaniface);
    }

    private boolean modulePicked() {
        String module = (String) binding.moduleSpinner.getSelectedItem();
        return module != null && !moduleHint.equals(module);
    }

    private boolean subModulePicked() {
        String sub = (String) binding.submoduleSpinner.getSelectedItem();
        return sub != null && !subModuleHint.equals(sub);
    }

    private boolean readyToRun() {
        return ifaceReal() && modulePicked() && subModulePicked();
    }

    private String selectedModuleLabel() {
        String module = (String) binding.moduleSpinner.getSelectedItem();
        String sub = (String) binding.submoduleSpinner.getSelectedItem();
        return (module == null ? "" : module) + " " + (sub == null ? "" : sub);
    }

    // ---- inline validation (was toasts) ---------------------------------------

    private void failValidation(int messageRes, Object... args) {
        if (binding == null) return;
        String message = getString(messageRes, args);
        binding.inlineError.setText(message);
        binding.inlineError.setVisibility(View.VISIBLE);
        model.noteError(message);
    }

    private void clearInlineError() {
        if (binding == null) return;
        binding.inlineError.setVisibility(View.GONE);
        binding.messageContainer.setError(null);
    }

    // ---- pickers ---------------------------------------------------------------

    private void setupInterfacePicker() {
        // Browse File
        binding.cariboufilebrowse.setOnClickListener(v -> {
            RootFileBrowserDialog dialog = new RootFileBrowserDialog(requireContext(),
                    filePath -> {
                        if (binding != null) binding.caribouFile.setText(filePath);
                    });
            dialog.show();
        });

        // Interfaces
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                binding.deviceInterface,
                binding.refreshUSB,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> {
                    selectedCaniface = iface == null ? SpinnerUtils.IFACE_HINT : iface;
                    model.noteInterface(selectedCaniface);
                    if (binding != null) {
                        clearInlineError();
                        renderRunBar();
                    }
                });
    }

    private void setupUdsSpinners() {
        // ECU Reset Type
        String[] ecuResetOptions = {
                getString(R.string.nh_cancar_ecu_reset_hint),   // disabled first entry
                "1=hard",
                "2=key off/on",
                "3=soft",
                "4=enable rapid power shutdown",
                "5=disable rapid power shutdown"
        };

        ArrayAdapter<String> ecuResetAdapter = createDisabledFirstItemAdapter(ecuResetOptions);
        ecuResetAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.ecuresetTypeSpinner.setAdapter(ecuResetAdapter);

        // ECU Reset Method
        String[] ecuResetMethodeOptions = {
                getString(R.string.nh_cancar_ecu_reset_method_hint),   // disabled first entry
                "0=once before seed request start",
                "1=before each seed request (default)"
        };

        ArrayAdapter<String> ecuResetMethodeAdapter = createDisabledFirstItemAdapter(ecuResetMethodeOptions);
        ecuResetMethodeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.ecuresetMethodeSpinner.setAdapter(ecuResetMethodeAdapter);

        // security_seed (sessionType)
        String[] sessionTypeOptions = {
                getString(R.string.nh_cancar_session_type_hint),
                "1=defaultSession",
                "2=programmingSession",
                "3=extendedSession",
                "4=safetySession",
                "0x40-0x5F=OEM",
                "0x60-0x7E=Supplier",
                "0x0,0x5-0x3F,0x7F=ISOSAEReserved"
        };

        ArrayAdapter<String> sessionTypeAdapter = createDisabledFirstItemAdapter(sessionTypeOptions);
        sessionTypeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.stypeSpinner.setAdapter(sessionTypeAdapter);
        binding.stypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position > 0) {
                    String selected = (String) binding.stypeSpinner.getSelectedItem();
                    if (selected.contains("-") || selected.contains(",")) {
                        binding.stypeInputContainer.setVisibility(View.VISIBLE);
                    } else {
                        binding.stypeInputContainer.setVisibility(View.GONE);
                    }
                } else {
                    binding.stypeInputContainer.setVisibility(View.GONE);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        // security_seed (securityLevel)
        String[] securityLevelOptions = {
                getString(R.string.nh_cancar_security_level_hint),
                "0x1-0x41=OEM",
                "0x5F=EOLPyrotechnics",
                "0x61-0x7E=Supplier",
                "0x0,0x43-0x5E,0x7F=ISOSAEReserved"
        };

        ArrayAdapter<String> securityLevelAdapter = createDisabledFirstItemAdapter(securityLevelOptions);
        securityLevelAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.levelSpinner.setAdapter(securityLevelAdapter);
        binding.levelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position > 0) {
                    String selected = (String) binding.levelSpinner.getSelectedItem();
                    if (selected.contains("-") || selected.contains(",")) {
                        binding.levelInputContainer.setVisibility(View.VISIBLE);
                    } else {
                        binding.levelInputContainer.setVisibility(View.GONE);
                    }
                } else {
                    binding.levelInputContainer.setVisibility(View.GONE);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void setupModulePickers() {
        final Map<String, String[]> subModulesMap = new HashMap<>();
        subModulesMap.put("Dump", new String[]{subModuleHint, "None"});
        subModulesMap.put("Fuzzer", new String[]{subModuleHint, "brute", "identify", "mutate", "random", "replay"});
        subModulesMap.put("Listener", new String[]{subModuleHint, "None"});
        subModulesMap.put("module_template", new String[]{subModuleHint, "None"});
        subModulesMap.put("Send", new String[]{subModuleHint, "file", "message"});
        subModulesMap.put("UDS", new String[]{subModuleHint, "discovery", "services", "subservices", "ecu_reset", "testerpresent", "security_seed", "dump_dids", "read_mem", "auto"});
        subModulesMap.put("UDS_Fuzz", new String[]{subModuleHint, "delay_fuzzer", "seed_randomness_fuzzer"});
        subModulesMap.put("XCP", new String[]{subModuleHint, "discovery", "info", "commands", "dump"});

        String[] moduleOptions = new String[MODULES.length + 1];
        moduleOptions[0] = moduleHint;
        System.arraycopy(MODULES, 0, moduleOptions, 1, MODULES.length);

        ArrayAdapter<String> moduleAdapter = createDisabledFirstItemAdapter(moduleOptions);
        moduleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.moduleSpinner.setAdapter(moduleAdapter);

        ArrayAdapter<String> emptySubModuleAdapter = createDisabledFirstItemAdapter(new String[]{subModuleHint});
        emptySubModuleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.submoduleSpinner.setAdapter(emptySubModuleAdapter);

        binding.moduleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                String selectedModule = moduleOptions[pos];
                if (subModulesMap.containsKey(selectedModule)) {
                    ArrayAdapter<String> subAdapter = createDisabledFirstItemAdapter(subModulesMap.get(selectedModule));
                    subAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    binding.submoduleSpinner.setAdapter(subAdapter);
                    if (subAdapter.getCount() > 1) {
                        binding.submoduleSpinner.setSelection(1);
                    } else {
                        binding.submoduleSpinner.setSelection(0);
                    }
                } else {
                    binding.submoduleSpinner.setAdapter(emptySubModuleAdapter);
                    binding.submoduleSpinner.setSelection(0);
                }
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        binding.submoduleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String selectedModule = (String) binding.moduleSpinner.getSelectedItem();
                String selectedSubModule = (String) binding.submoduleSpinner.getSelectedItem();
                applyModuleVisibility(selectedModule, selectedSubModule);
                clearInlineError();
                renderRunBar();
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    // ---- parameter visibility (spinner-driven, unchanged rules) ----------------

    /** Every conditional control; the stype/level free-value inputs are nested
     *  in their spinner rows and stay managed by those rows' listeners. */
    private View[] conditionalFields() {
        return new View[]{
                binding.messageContainer, binding.outputContainer, binding.fileContainer,
                binding.spinnerRowEcureset, binding.spinnerRowEcuresetmethode,
                binding.spinnerRowStype, binding.spinnerRowLevel,
                binding.loopContainer, binding.reverseContainer, binding.padContainer,
                binding.candumpContainer, binding.responsesContainer, binding.requestsContainer,
                binding.skipverifyContainer, binding.sprContainer,
                binding.startAddrContainer, binding.timeoutContainer, binding.lengthContainer,
                binding.separateLineContainer, binding.seedContainer, binding.idContainer,
                binding.durationContainer, binding.delayContainer, binding.srcContainer,
                binding.dstContainer, binding.minDidContainer, binding.maxDidContainer,
                binding.minContainer, binding.maxContainer, binding.whitelistArbIDContainer,
                binding.arbIDContainer, binding.dataContainer, binding.numberContainer,
                binding.indexContainer, binding.blacklistContainer, binding.autoBlacklistContainer,
                binding.dtypeContainer, binding.stypeContainer, binding.memLengthContainer,
                binding.memSizeContainer, binding.addrByteSizeContainer, binding.memLengthByteSizeContainer,
                binding.sessionSeqContainer, binding.seedTargetContainer, binding.iterationsContainer,
                binding.interDelayContainer};
    }

    private void applyModuleVisibility(String selectedModule, String selectedSubModule) {
        // Default: hide field
        for (View field : conditionalFields()) {
            field.setVisibility(View.GONE);
        }

        // Show only for specific submodules
        if ("Dump".equals(selectedModule)) {
            if ("None".equals(selectedSubModule)) {
                binding.candumpContainer.setVisibility(View.VISIBLE);
                binding.outputContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
                binding.separateLineContainer.setVisibility(View.VISIBLE);
                binding.whitelistArbIDContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("Fuzzer".equals(selectedModule)) {
            if ("brute".equals(selectedSubModule) || "mutate".equals(selectedSubModule)) {
                binding.outputContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.responsesContainer.setVisibility(View.VISIBLE);
                binding.indexContainer.setVisibility(View.VISIBLE);
                binding.arbIDContainer.setVisibility(View.VISIBLE);
                binding.dataContainer.setVisibility(View.VISIBLE);
            }
            if ("mutate".equals(selectedSubModule)) {
                binding.seedContainer.setVisibility(View.VISIBLE);
            }
            if ("identify".equals(selectedSubModule) || "replay".equals(selectedSubModule)) {
                binding.fileContainer.setVisibility(View.VISIBLE);
                binding.responsesContainer.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
            }
            if ("replay".equals(selectedSubModule)) {
                binding.requestsContainer.setVisibility(View.VISIBLE);
            }
            if ("random".equals(selectedSubModule)) {
                binding.idContainer.setVisibility(View.VISIBLE);
                binding.indexContainer.setVisibility(View.VISIBLE);
                binding.minContainer.setVisibility(View.VISIBLE);
                binding.maxContainer.setVisibility(View.VISIBLE);
                binding.seedContainer.setVisibility(View.VISIBLE);
                binding.dataContainer.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.outputContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("Listener".equals(selectedModule)) {
            if ("None".equals(selectedSubModule)) {
                binding.reverseContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("module_template".equals(selectedModule)) {
            if ("None".equals(selectedSubModule)) {
                binding.idContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("Send".equals(selectedModule)) {
            if ("file".equals(selectedSubModule)) {
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.loopContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
            }
            if ("message".equals(selectedSubModule)) {
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.loopContainer.setVisibility(View.VISIBLE);
                binding.padContainer.setVisibility(View.VISIBLE);
                binding.messageContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("UDS".equals(selectedModule)) {
            if ("discovery".equals(selectedSubModule) || "auto".equals(selectedSubModule)) {
                binding.minContainer.setVisibility(View.VISIBLE);
                binding.maxContainer.setVisibility(View.VISIBLE);
                binding.blacklistContainer.setVisibility(View.VISIBLE);
                binding.autoBlacklistContainer.setVisibility(View.VISIBLE);
                binding.skipverifyContainer.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
            }
            if ("services".equals(selectedSubModule) || "dump_dids".equals(selectedSubModule)) {
                binding.timeoutContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
            if ("subservices".equals(selectedSubModule)) {
                binding.timeoutContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
                binding.stypeContainer.setVisibility(View.VISIBLE);
                binding.dtypeContainer.setVisibility(View.VISIBLE);
            }
            if ("ecu_reset".equals(selectedSubModule)) {
                binding.timeoutContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
                binding.spinnerRowEcureset.setVisibility(View.VISIBLE);
            }
            if ("security_seed".equals(selectedSubModule)) {
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.numberContainer.setVisibility(View.VISIBLE);
                binding.spinnerRowEcureset.setVisibility(View.VISIBLE);
                binding.spinnerRowStype.setVisibility(View.VISIBLE);
                binding.spinnerRowLevel.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
            if ("testerpresent".equals(selectedSubModule)) {
                binding.durationContainer.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.sprContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
            }
            if ("dump_dids".equals(selectedSubModule)) {
                binding.minDidContainer.setVisibility(View.VISIBLE);
                binding.maxDidContainer.setVisibility(View.VISIBLE);
            }
            if ("read_mem".equals(selectedSubModule)) {
                binding.timeoutContainer.setVisibility(View.VISIBLE);
                binding.startAddrContainer.setVisibility(View.VISIBLE);
                binding.memLengthContainer.setVisibility(View.VISIBLE);
                binding.memSizeContainer.setVisibility(View.VISIBLE);
                binding.addrByteSizeContainer.setVisibility(View.VISIBLE);
                binding.memLengthByteSizeContainer.setVisibility(View.VISIBLE);
                binding.outputContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
            if ("auto".equals(selectedSubModule)) {
                binding.timeoutContainer.setVisibility(View.VISIBLE);
                binding.minDidContainer.setVisibility(View.VISIBLE);
                binding.maxDidContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("UDS_Fuzz".equals(selectedModule)) {
            if ("delay_fuzzer".equals(selectedSubModule)) {
                binding.spinnerRowEcureset.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.sessionSeqContainer.setVisibility(View.VISIBLE);
                binding.seedTargetContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
            if ("seed_randomness_fuzzer".equals(selectedSubModule)) {
                binding.spinnerRowEcureset.setVisibility(View.VISIBLE);
                binding.spinnerRowEcuresetmethode.setVisibility(View.VISIBLE);
                binding.delayContainer.setVisibility(View.VISIBLE);
                binding.sessionSeqContainer.setVisibility(View.VISIBLE);
                binding.interDelayContainer.setVisibility(View.VISIBLE);
                binding.iterationsContainer.setVisibility(View.VISIBLE);
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
        }
        if ("XCP".equals(selectedModule)) {
            if ("discovery".equals(selectedSubModule)) {
                binding.minContainer.setVisibility(View.VISIBLE);
                binding.maxContainer.setVisibility(View.VISIBLE);
                binding.blacklistContainer.setVisibility(View.VISIBLE);
                binding.autoBlacklistContainer.setVisibility(View.VISIBLE);
            }
            if ("info".equals(selectedSubModule) || "commands".equals(selectedSubModule)) {
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
            }
            if ("dump".equals(selectedSubModule)) {
                binding.srcContainer.setVisibility(View.VISIBLE);
                binding.dstContainer.setVisibility(View.VISIBLE);
                binding.startAddrContainer.setVisibility(View.VISIBLE);
                binding.lengthContainer.setVisibility(View.VISIBLE);
                binding.outputContainer.setVisibility(View.VISIBLE);
                binding.fileContainer.setVisibility(View.VISIBLE);
            }
        }

        // Section header + empty state follow the selection
        boolean anyVisible = false;
        for (View field : conditionalFields()) {
            if (field.getVisibility() == View.VISIBLE) {
                anyVisible = true;
                break;
            }
        }
        binding.paramsEmpty.setVisibility(anyVisible ? View.GONE : View.VISIBLE);
        binding.paramsSection.setTitle(getString(R.string.nh_cancar_section_params)
                + (modulePicked() && subModulePicked()
                ? " — " + selectedModuleLabel().trim() : ""));
    }

    // ---- command assembly (unchanged grammar) ----------------------------------

    private String getVisibleParam(TextInputLayout container, String prefix) {
        if (container.getVisibility() == View.VISIBLE && container.isEnabled()) {
            EditText editText = container.getEditText();
            if (editText != null) {
                String input = editText.getText().toString().trim();
                if (!input.isEmpty()) {
                    return prefix + input;
                }
            }
        }
        return "";
    }

    private String getVisibleSpinnerValue(Spinner spinner, ViewGroup container, String prefix) {
        if (container != null && container.getVisibility() == View.VISIBLE && container.isEnabled()) {
            int pos = spinner.getSelectedItemPosition();
            if (pos > 0) { // skip the disabled placeholder (like "Select...")
                String selected = (String) spinner.getSelectedItem();

                // If option contains "=", take the part before "="
                if (selected.contains("=")) {
                    selected = selected.split("=")[0].trim();
                }

                return prefix + selected;
            }
        }
        return "";
    }

    private String getVisibleSpinnerOrInputValue(
            Spinner spinner,
            ViewGroup spinnerContainer,
            TextInputLayout inputContainer
    ) {
        if (spinnerContainer.getVisibility() == View.VISIBLE && spinner.getSelectedItemPosition() > 0) {
            String selected = (String) spinner.getSelectedItem();

            // Case 1: Range or list → user must type value
            if (selected.contains("-") || selected.contains(",")) {
                if (inputContainer.getVisibility() == View.VISIBLE) {
                    EditText editText = inputContainer.getEditText();
                    if (editText != null) {
                        String input = editText.getText().toString().trim();
                        if (!input.isEmpty()) {
                            return " " + input;  // e.g. " 0x40"
                        }
                    }
                }
                return ""; // no input provided
            }

            // Case 2: Single discrete value like "1=defaultSession"
            if (selected.contains("=")) {
                return " " + selected.split("=")[0]; // take part before '=' → "1"
            }
            return " " + selected; // fallback
        }
        return "";
    }

    private void runSelectedModule() {
        clearInlineError();
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String module = (String) binding.moduleSpinner.getSelectedItem();
        String subModule = (String) binding.submoduleSpinner.getSelectedItem();
        if (module == null || subModule == null || moduleHint.equals(module) || subModuleHint.equals(subModule)) {
            failValidation(R.string.nh_cancar_err_module);
            return;
        }

        switch (module) {
            case "Dump":
                runDump(subModule);
                break;
            case "Fuzzer":
                runFuzzer(subModule);
                break;
            case "Listener":
                runListener(subModule);
                break;
            case "module_template":
                runModuleTemplate(subModule);
                break;
            case "Send":
                runSend(subModule);
                break;
            case "UDS":
                runUDS(subModule);
                break;
            case "UDS_Fuzz":
                runUDSFuzz(subModule);
                break;
            case "XCP":
                runXCP(subModule);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, module, subModule));
        }
    }

    private void launch(String module, String command) {
        run_cmd_inapp(command);
        model.noteLaunched(module, selectedCaniface, command);
    }

    private void runDump(String dump_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String whitelistValue = getVisibleParam(binding.whitelistArbIDContainer, " ");
        String separateLineValue = getVisibleParam(binding.separateLineContainer, " -s ");
        String outputEnabled = "";
        if (binding.outputContainer.getVisibility() == View.VISIBLE && binding.outputContainer.isChecked()) {
            String filePath = binding.caribouFile.getText().toString().trim();
            if (!filePath.isEmpty()) {
                outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
            }
        }

        String candumpEnabled = "";
        if (binding.candumpContainer.getVisibility() == View.VISIBLE && binding.candumpContainer.isChecked()) {
            candumpEnabled = " -c";
        }

        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " dump";

        if (dump_module.equals("None")) {
            launch("Dump", cmdBase + outputEnabled + candumpEnabled + separateLineValue + whitelistValue);
        } else {
            model.noteError(getString(R.string.nh_cancar_err_unknown, "Dump", dump_module));
        }
    }

    private void runFuzzer(String fuzzer_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String outputEnabled = "";
        if (binding.outputContainer.getVisibility() == View.VISIBLE && binding.outputContainer.isChecked()) {
            String filePath = binding.caribouFile.getText().toString().trim();
            if (!filePath.isEmpty()) {
                outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
            }
        }

        String responsesEnabled = "";
        if (binding.responsesContainer.getVisibility() == View.VISIBLE && binding.responsesContainer.isChecked()) {
            responsesEnabled = " -responses";
        }

        String requestsEnabled = "";
        if (binding.requestsContainer.getVisibility() == View.VISIBLE && binding.requestsContainer.isChecked()) {
            requestsEnabled = " -requests";
        }

        String selected_file = "";
        if (binding.fileContainer.getVisibility() == View.VISIBLE) {
            String text = binding.caribouFile.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_file = text;
            }
        }

        String idValue = getVisibleParam(binding.idContainer, " -id ");
        String seedValue = getVisibleParam(binding.seedContainer, " -seed ");
        String minValue = getVisibleParam(binding.minContainer, " -min ");
        String maxValue = getVisibleParam(binding.maxContainer, " -max ");
        String delayValue = getVisibleParam(binding.delayContainer, " -delay ");
        String indexValue = getVisibleParam(binding.indexContainer, " -index ");
        String arbIDValue = getVisibleParam(binding.arbIDContainer, " ");
        String dataValue = getVisibleParam(binding.dataContainer, " ");
        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " fuzzer ";

        switch (fuzzer_module) {
            case "brute":
                launch("Fuzzer", cmdBase + "brute" + outputEnabled + responsesEnabled + indexValue + delayValue + arbIDValue + dataValue);
                break;
            case "identify":
                if (selected_file.isEmpty()) {
                    failValidation(R.string.nh_cancar_err_file);
                    return;
                }
                launch("Fuzzer", cmdBase + "identify" + responsesEnabled + delayValue + " " + selected_file);
                break;
            case "mutate":
                launch("Fuzzer", cmdBase + "mutate" + responsesEnabled + outputEnabled + seedValue + indexValue + delayValue + arbIDValue + dataValue);
                break;
            case "random":
                launch("Fuzzer", cmdBase + "random" + idValue + dataValue + outputEnabled + minValue + maxValue + indexValue + seedValue + delayValue);
                break;
            case "replay":
                if (selected_file.isEmpty()) {
                    failValidation(R.string.nh_cancar_err_file);
                    return;
                }
                launch("Fuzzer", cmdBase + "replay" + requestsEnabled + responsesEnabled + delayValue + " " + selected_file);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, "Fuzzer", fuzzer_module));
        }
    }

    private void runListener(String listener_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String reverseEnabled = "";
        if (binding.reverseContainer.getVisibility() == View.VISIBLE && binding.reverseContainer.isChecked()) {
            reverseEnabled = " -r";
        }

        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " listener";

        if (listener_module.equals("None")) {
            launch("Listener", cmdBase + reverseEnabled);
        } else {
            model.noteError(getString(R.string.nh_cancar_err_unknown, "Listener", listener_module));
        }
    }

    private void runModuleTemplate(String moduleTemplate_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String idValue = getVisibleParam(binding.idContainer, " -id ");
        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " module_template";

        if (moduleTemplate_module.equals("None")) {
            launch("module_template", cmdBase + idValue);
        } else {
            model.noteError(getString(R.string.nh_cancar_err_unknown, "module_template", moduleTemplate_module));
        }
    }

    private void runSend(String send_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String selected_message = "";
        if (binding.messageContainer.getVisibility() == View.VISIBLE) {
            String text = binding.caribouMessage.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_message = text;
            }
        }
        String selected_file = "";
        if (binding.fileContainer.getVisibility() == View.VISIBLE) {
            String text = binding.caribouFile.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_file = text;
            }
        }
        String loopEnabled = "";
        if (binding.loopContainer.getVisibility() == View.VISIBLE && binding.loopContainer.isChecked()) {
            loopEnabled = " --loop";
        }
        String padEnabled = "";
        if (binding.padContainer.getVisibility() == View.VISIBLE && binding.padContainer.isChecked()) {
            padEnabled = " --pad";
        }
        String delayValue = getVisibleParam(binding.delayContainer, " --delay ");
        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " send ";

        switch (send_module) {
            case "file":
                if (selected_file.isEmpty()) {
                    failValidation(R.string.nh_cancar_err_file);
                    return;
                }
                launch("Send", cmdBase + "file" + delayValue + loopEnabled + " " + selected_file);
                break;
            case "message":
                if (selected_message.isEmpty()) {
                    binding.messageContainer.setError(getString(R.string.nh_cancar_err_message));
                    failValidation(R.string.nh_cancar_err_message);
                    return;
                }
                launch("Send", cmdBase + "message" + padEnabled + delayValue + loopEnabled + " " + selected_message);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, "Send", send_module));
        }
    }

    private void runUDS(String uds_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String skipverifyEnabled = "";
        if (binding.skipverifyContainer.getVisibility() == View.VISIBLE && binding.skipverifyContainer.isChecked()) {
            skipverifyEnabled = " --skipverify";
        }

        String sprEnabled = "";
        if (binding.sprContainer.getVisibility() == View.VISIBLE && binding.sprContainer.isChecked()) {
            sprEnabled = " -spr";
        }

        String outputEnabled = "";
        if (binding.outputContainer.getVisibility() == View.VISIBLE && binding.outputContainer.isChecked()) {
            String filePath = binding.caribouFile.getText().toString().trim();
            if (!filePath.isEmpty()) {
                outputEnabled = " --outfile " + ShellExecuter.shellEscape(filePath);
            }
        }

        String dtypeValue = getVisibleParam(binding.dtypeContainer, " ");
        String stypeValue = getVisibleParam(binding.stypeContainer, " ");
        String srcValue = getVisibleParam(binding.srcContainer, " ");
        String dstValue = getVisibleParam(binding.dstContainer, " ");
        String mindidValue = getVisibleParam(binding.minDidContainer, " --min_did ");
        String maxdidValue = getVisibleParam(binding.maxDidContainer, " --max_did ");
        String minValue = getVisibleParam(binding.minContainer, " -min ");
        String maxValue = getVisibleParam(binding.maxContainer, " -max ");
        String delayValue = getVisibleParam(binding.delayContainer, " -d ");
        String durationValue = getVisibleParam(binding.durationContainer, " --duration ");
        String timeoutValue = getVisibleParam(binding.timeoutContainer, " -t ");
        String numberValue = getVisibleParam(binding.numberContainer, " --num ");
        String blacklistValue = getVisibleParam(binding.blacklistContainer, " --blacklist ");
        String autoBlacklistValue = getVisibleParam(binding.autoBlacklistContainer, " --autoblacklist ");
        String startAddrValue = getVisibleParam(binding.startAddrContainer, " --start_addr ");
        String memLengthValue = getVisibleParam(binding.memLengthContainer, " --mem_length ");
        String memSizeValue = getVisibleParam(binding.memSizeContainer, " --mem_size ");
        String addrByteSizeValue = getVisibleParam(binding.addrByteSizeContainer, " --address_byte_size ");
        String memLengthByteSizeValue = getVisibleParam(binding.memLengthByteSizeContainer, " --memory_length_byte_size ");
        String ecuResetValue = getVisibleSpinnerValue(binding.ecuresetTypeSpinner, binding.spinnerRowEcureset, " ");
        String sessiontypeValue = getVisibleSpinnerOrInputValue(
                binding.stypeSpinner,
                binding.spinnerRowStype,
                binding.stypeInputContainer
        );

        String levelValue = getVisibleSpinnerOrInputValue(
                binding.levelSpinner,
                binding.spinnerRowLevel,
                binding.levelInputContainer
        );

        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " uds ";

        switch (uds_module) {
            case "discovery":
                launch("UDS", cmdBase + "discovery" + minValue + maxValue + delayValue + blacklistValue + autoBlacklistValue + skipverifyEnabled);
                break;
            case "services":
                launch("UDS", cmdBase + "services" + timeoutValue + srcValue + dstValue);
                break;
            case "subservices":
                launch("UDS", cmdBase + "subservices" + timeoutValue + dtypeValue + stypeValue + srcValue + dstValue);
                break;
            case "ecu_reset":
                launch("UDS", cmdBase + "ecu_reset" + timeoutValue + ecuResetValue + srcValue + dstValue);
                break;
            case "testerpresent":
                launch("UDS", cmdBase + "testerpresent" + delayValue + durationValue + sprEnabled + srcValue);
                break;
            case "security_seed":
                String resetValue = getVisibleSpinnerValue(binding.ecuresetTypeSpinner, binding.spinnerRowEcureset, " --reset ");
                launch("UDS", cmdBase + "security_seed" + resetValue + delayValue + numberValue + sessiontypeValue + levelValue + srcValue + dstValue);
                break;
            case "dump_dids":
                launch("UDS", cmdBase + "dump_dids" + timeoutValue + mindidValue + maxdidValue + srcValue + dstValue);
                break;
            case "read_mem":
                launch("UDS", cmdBase + "read_mem" + timeoutValue + startAddrValue + memLengthValue + memSizeValue + addrByteSizeValue + memLengthByteSizeValue + outputEnabled + srcValue + dstValue);
                break;
            case "auto":
                launch("UDS", cmdBase + "auto" + minValue + maxValue + blacklistValue + autoBlacklistValue + skipverifyEnabled + delayValue + timeoutValue + mindidValue + maxdidValue);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, "UDS", uds_module));
        }
    }

    private void runUDSFuzz(String uds_fuzz_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String ecuResetValue = getVisibleSpinnerValue(binding.ecuresetTypeSpinner, binding.spinnerRowEcureset, " --reset ");
        String ecuResetMethodeValue = getVisibleSpinnerValue(binding.ecuresetMethodeSpinner, binding.spinnerRowEcuresetmethode, " --reset_method ");
        String delayValue = getVisibleParam(binding.delayContainer, " -d ");
        String sessionSeqValue = getVisibleParam(binding.sessionSeqContainer, " ");
        String seedTargetValue = getVisibleParam(binding.seedTargetContainer, " ");
        String srcValue = getVisibleParam(binding.srcContainer, " ");
        String dstValue = getVisibleParam(binding.dstContainer, " ");
        String interDelayValue = getVisibleParam(binding.interDelayContainer, " --inter_delay ");
        String iterationsValue = getVisibleParam(binding.iterationsContainer, " --iter ");

        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " uds_fuzz ";

        switch (uds_fuzz_module) {
            case "delay_fuzzer":
                launch("UDS_Fuzz", cmdBase + "delay_fuzzer" + ecuResetValue + delayValue + sessionSeqValue + seedTargetValue + srcValue + dstValue);
                break;
            case "seed_randomness_fuzzer":
                launch("UDS_Fuzz", cmdBase + "seed_randomness_fuzzer" + iterationsValue + ecuResetValue + interDelayValue + ecuResetMethodeValue + delayValue + sessionSeqValue + srcValue + dstValue);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, "UDS_Fuzz", uds_fuzz_module));
        }
    }

    private void runXCP(String xcp_module) {
        if (!ifaceReal()) {
            failValidation(R.string.nh_cancar_err_iface);
            return;
        }

        String outputEnabled = "";
        if (binding.outputContainer.getVisibility() == View.VISIBLE && binding.outputContainer.isChecked()) {
            String filePath = binding.caribouFile.getText().toString().trim();
            if (!filePath.isEmpty()) {
                outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
            }
        }

        String startAddrValue = getVisibleParam(binding.startAddrContainer, " ");
        String lengthValue = getVisibleParam(binding.lengthContainer, " ");
        String srcValue = getVisibleParam(binding.srcContainer, " ");
        String dstValue = getVisibleParam(binding.dstContainer, " ");
        String minValue = getVisibleParam(binding.minContainer, " -min ");
        String maxValue = getVisibleParam(binding.maxContainer, " -max ");
        String blacklistValue = getVisibleParam(binding.blacklistContainer, " -blacklist ");
        String autoBlacklistValue = getVisibleParam(binding.autoBlacklistContainer, " -autoblacklist ");

        String cmdBase = "printf \"[default]\\ninterface = socketcan\\nchannel = " + selectedCaniface + "\" > $HOME/.canrc && caringcaribou -i " + selectedCaniface + " xcp ";

        switch (xcp_module) {
            case "discovery":
                launch("XCP", cmdBase + "discovery" + minValue + maxValue + blacklistValue + autoBlacklistValue);
                break;
            case "info":
                launch("XCP", cmdBase + "info" + srcValue + dstValue);
                break;
            case "commands":
                launch("XCP", cmdBase + "commands" + srcValue + dstValue);
                break;
            case "dump":
                launch("XCP", cmdBase + "dump" + srcValue + dstValue + startAddrValue + lengthValue + outputEnabled);
                break;
            default:
                model.noteError(getString(R.string.nh_cancar_err_unknown, "XCP", xcp_module));
        }
    }
}
