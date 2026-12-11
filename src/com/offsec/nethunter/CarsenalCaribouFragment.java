package com.offsec.nethunter;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarsenalCaribouFragment extends CarsenalShared {
    final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private EditText SelectedFile;
    private EditText SelectedMessage;
    private Spinner ecuResetTypeSpinner, ecuResetMethodeSpinner, sessionTypeSpinner, securityLevelSpinner;
    private String selected_caniface = "";
    private TextInputLayout seedContainer, minContainer, maxContainer, srcContainer, dstContainer;
    private TextInputLayout delayContainer, lengthContainer, startAddrContainer, idContainer, separateLineContainer;
    private TextInputLayout whitelistContainer, indexContainer, arbIDContainer, dataContainer, blacklistContainer;
    private TextInputLayout dtypeContainer, stypeContainer, messageContainer, timeoutContainer, autoBlacklistContainer;
    private TextInputLayout durationContainer, mindidContainer, maxdidContainer, numberContainer, interDelayContainer, iterationsContainer;
    private TextInputLayout memLengthContainer, memSizeContainer, addrByteSizeContainer, memLengthByteSizeContainer;
    private TextInputLayout sessionTypeInputContainer, securityLevelInputContainer, sessionSeqContainer, seedTargetContainer;
    private ViewGroup loopContainer, padContainer, outputContainer, fileContainer, reverseContainer;
    private ViewGroup requestsContainer, candumpContainer, responsesContainer, skipverifyContainer;
    private ViewGroup sprContainer, ecuResetTypeContainer, ecuResetMethodeContainer, sessionTypeContainer, securityLevelContainer;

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
                if (position == 0) {
                    tv.setTextColor(Color.GRAY);
                } else {
                    tv.setTextColor(Color.WHITE);
                }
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
        View rootView = inflater.inflate(R.layout.carsenal_caribou, container, false);

        seedContainer = rootView.findViewById(R.id.seed_container);
        minContainer = rootView.findViewById(R.id.min_container);
        maxContainer = rootView.findViewById(R.id.max_container);
        srcContainer = rootView.findViewById(R.id.src_container);
        dstContainer = rootView.findViewById(R.id.dst_container);
        mindidContainer = rootView.findViewById(R.id.min_did_container);
        maxdidContainer = rootView.findViewById(R.id.max_did_container);
        stypeContainer = rootView.findViewById(R.id.stype_container);
        dtypeContainer = rootView.findViewById(R.id.dtype_container);
        delayContainer = rootView.findViewById(R.id.delay_container);
        lengthContainer = rootView.findViewById(R.id.length_container);
        startAddrContainer = rootView.findViewById(R.id.start_addr_container);
        separateLineContainer = rootView.findViewById(R.id.separate_line_container);
        idContainer = rootView.findViewById(R.id.id_container);
        whitelistContainer = rootView.findViewById(R.id.whitelist_arbID_container);
        indexContainer = rootView.findViewById(R.id.index_container);
        arbIDContainer = rootView.findViewById(R.id.arbID_container);
        dataContainer = rootView.findViewById(R.id.data_container);
        blacklistContainer = rootView.findViewById(R.id.blacklist_container);
        autoBlacklistContainer = rootView.findViewById(R.id.autoBlacklist_container);
        timeoutContainer = rootView.findViewById(R.id.timeout_container);
        durationContainer = rootView.findViewById(R.id.duration_container);
        memLengthContainer = rootView.findViewById(R.id.memLength_container);
        memSizeContainer = rootView.findViewById(R.id.memSize_container);
        addrByteSizeContainer = rootView.findViewById(R.id.addrByteSize_container);
        memLengthByteSizeContainer = rootView.findViewById(R.id.memLengthByteSize_container);
        sessionSeqContainer = rootView.findViewById(R.id.sessionSeq_container);
        seedTargetContainer = rootView.findViewById(R.id.seedTarget_container);
        interDelayContainer = rootView.findViewById(R.id.interDelay_container);
        iterationsContainer = rootView.findViewById(R.id.iterations_container);
        sprContainer = rootView.findViewById(R.id.spr_container);
        skipverifyContainer = rootView.findViewById(R.id.skipverify_container);
        loopContainer = rootView.findViewById(R.id.loop_container);
        padContainer = rootView.findViewById(R.id.pad_container);
        outputContainer = rootView.findViewById(R.id.output_container);
        responsesContainer = rootView.findViewById(R.id.responses_container);
        requestsContainer = rootView.findViewById(R.id.requests_container);
        candumpContainer = rootView.findViewById(R.id.candump_container);
        messageContainer = rootView.findViewById(R.id.message_container);
        SelectedMessage = rootView.findViewById(R.id.caribou_message);
        fileContainer = rootView.findViewById(R.id.file_container);
        SelectedFile = rootView.findViewById(R.id.caribou_file);
        numberContainer = rootView.findViewById(R.id.number_container);
        reverseContainer = rootView.findViewById(R.id.reverse_container);

        // Spinner for ECU Reset Type
        ecuResetTypeContainer = rootView.findViewById(R.id.spinner_row_ecureset);
        ecuResetTypeSpinner = rootView.findViewById(R.id.ecureset_type_spinner);

        // Spinner for ECU Reset Methode
        ecuResetMethodeContainer = rootView.findViewById(R.id.spinner_row_ecuresetmethode);
        ecuResetMethodeSpinner = rootView.findViewById(R.id.ecureset_methode_spinner);

        // Spinner for security_seed (sessionType)
        sessionTypeContainer = rootView.findViewById(R.id.spinner_row_stype);
        sessionTypeSpinner = rootView.findViewById(R.id.stype_spinner);
        sessionTypeInputContainer = rootView.findViewById(R.id.stype_input_container);

        // Spinner for security_seed (securityLevel)
        securityLevelContainer = rootView.findViewById(R.id.spinner_row_level);
        securityLevelSpinner = rootView.findViewById(R.id.level_spinner);
        securityLevelInputContainer = rootView.findViewById(R.id.level_input_container);

        // Spinner for ECU Reset Type
        String[] ecuResetOptions = {
                "Select ECU Reset Type",  // disabled first entry
                "1=hard",
                "2=key off/on",
                "3=soft",
                "4=enable rapid power shutdown",
                "5=disable rapid power shutdown"
        };

        ArrayAdapter<String> ecuResetAdapter = createDisabledFirstItemAdapter(ecuResetOptions);
        ecuResetAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        ecuResetTypeSpinner.setAdapter(ecuResetAdapter);

        // Spinner for EcuResetMethode
        String[] ecuResetMethodeOptions = {
                "Select ECU Reset Methode",  // disabled first entry
                "0=once before seed request start",
                "1=before each seed request (default)"
        };

        ArrayAdapter<String> ecuResetMethodeAdapter = createDisabledFirstItemAdapter(ecuResetMethodeOptions);
        ecuResetMethodeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        ecuResetMethodeSpinner.setAdapter(ecuResetMethodeAdapter);

        // Spinner for security_seed (sessionType)
        String[] sessionTypeOptions = {
                "Select Session Type",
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
        sessionTypeSpinner.setAdapter(sessionTypeAdapter);
        sessionTypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position > 0) {
                    String selected = (String) sessionTypeSpinner.getSelectedItem();
                    if (selected.contains("-") || selected.contains(",")) {
                        sessionTypeInputContainer.setVisibility(View.VISIBLE);
                    } else {
                        sessionTypeInputContainer.setVisibility(View.GONE);
                    }
                } else {
                    sessionTypeInputContainer.setVisibility(View.GONE);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        // Spinner for security_seed (securityLevel)
        String[] securityLevelOptions = {
                "Select Security Level",
                "0x1-0x41=OEM",
                "0x5F=EOLPyrotechnics",
                "0x61-0x7E=Supplier",
                "0x0,0x43-0x5E,0x7F=ISOSAEReserved"
        };

        ArrayAdapter<String> securityLevelAdapter = createDisabledFirstItemAdapter(securityLevelOptions);
        securityLevelAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        securityLevelSpinner.setAdapter(securityLevelAdapter);
        securityLevelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position > 0) {
                    String selected = (String) securityLevelSpinner.getSelectedItem();
                    if (selected.contains("-") || selected.contains(",")) {
                        securityLevelInputContainer.setVisibility(View.VISIBLE);
                    } else {
                        securityLevelInputContainer.setVisibility(View.GONE);
                    }
                } else {
                    securityLevelInputContainer.setVisibility(View.GONE);
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        // Browse File
        ImageButton browseButton = rootView.findViewById(R.id.cariboufilebrowse);
        browseButton.setOnClickListener(v -> {
            RootFileBrowserDialog dialog = new RootFileBrowserDialog(requireContext(), SelectedFile::setText);
            dialog.show();
        });

        // Interfaces
        Spinner spinner = rootView.findViewById(R.id.device_interface);
        ImageButton refreshBtn = rootView.findViewById(R.id.refreshUSB);
        SpinnerUtils.setupDeviceInterfaceSpinner(
                requireContext(),
                executorService,
                exe,
                spinner,
                refreshBtn,
                sharedpreferences,
                "selected_usb",
                false,
                iface -> selected_caniface = iface
        );

        // Module and SubModule spinners
        final Spinner moduleSpinner = rootView.findViewById(R.id.module_spinner);
        final Spinner subModuleSpinner = rootView.findViewById(R.id.submodule_spinner);
        final Button startButton = rootView.findViewById(R.id.start_button);
        final String[] modules = {"Modules", "Dump", "Fuzzer", "Listener", "module_template", "Send", "UDS", "UDS_Fuzz", "XCP"};
        final Map<String, String[]> subModulesMap = new HashMap<>();
        subModulesMap.put("Dump", new String[]{"Sub-Modules", "None"});
        subModulesMap.put("Fuzzer", new String[]{"Sub-Modules", "brute", "identify", "mutate", "random", "replay"});
        subModulesMap.put("Listener", new String[]{"Sub-Modules", "None"});
        subModulesMap.put("module_template", new String[]{"Sub-Modules", "None"});
        subModulesMap.put("Send", new String[]{"Sub-Modules", "file", "message"});
        subModulesMap.put("UDS", new String[]{"Sub-Modules", "discovery", "services", "subservices", "ecu_reset", "testerpresent", "security_seed", "dump_dids", "read_mem", "auto"});
        subModulesMap.put("UDS_Fuzz", new String[]{"Sub-Modules", "delay_fuzzer", "seed_randomness_fuzzer"});
        subModulesMap.put("XCP", new String[]{"Sub-Modules", "discovery", "info", "commands", "dump"});

        ArrayAdapter<String> moduleAdapter = createDisabledFirstItemAdapter(modules);
        moduleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        moduleSpinner.setAdapter(moduleAdapter);

        ArrayAdapter<String> emptySubModuleAdapter = createDisabledFirstItemAdapter(new String[]{"Sub-Modules"});
        emptySubModuleAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        subModuleSpinner.setAdapter(emptySubModuleAdapter);

        moduleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                String selectedModule = modules[pos];
                if (subModulesMap.containsKey(selectedModule)) {
                    ArrayAdapter<String> subAdapter = createDisabledFirstItemAdapter(subModulesMap.get(selectedModule));
                    subAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    subModuleSpinner.setAdapter(subAdapter);
                    if (subAdapter.getCount() > 1) {
                        subModuleSpinner.setSelection(1);
                    } else {
                        subModuleSpinner.setSelection(0);
                    }
                } else {
                    subModuleSpinner.setAdapter(emptySubModuleAdapter);
                    if (emptySubModuleAdapter.getCount() > 1) {
                        subModuleSpinner.setSelection(1);
                    } else {
                        subModuleSpinner.setSelection(0);
                    }
                }
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        subModuleSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String selectedModule = (String) moduleSpinner.getSelectedItem();
                String selectedSubModule = (String) subModuleSpinner.getSelectedItem();

                // Default: hide field
                idContainer.setVisibility(View.GONE);
                minContainer.setVisibility(View.GONE);
                maxContainer.setVisibility(View.GONE);
                srcContainer.setVisibility(View.GONE);
                dstContainer.setVisibility(View.GONE);
                mindidContainer.setVisibility(View.GONE);
                maxdidContainer.setVisibility(View.GONE);
                seedContainer.setVisibility(View.GONE);
                outputContainer.setVisibility(View.GONE);
                messageContainer.setVisibility(View.GONE);
                loopContainer.setVisibility(View.GONE);
                fileContainer.setVisibility(View.GONE);
                padContainer.setVisibility(View.GONE);
                candumpContainer.setVisibility(View.GONE);
                reverseContainer.setVisibility(View.GONE);
                lengthContainer.setVisibility(View.GONE);
                separateLineContainer.setVisibility(View.GONE);
                startAddrContainer.setVisibility(View.GONE);
                delayContainer.setVisibility(View.GONE);
                whitelistContainer.setVisibility(View.GONE);
                responsesContainer.setVisibility(View.GONE);
                requestsContainer.setVisibility(View.GONE);
                indexContainer.setVisibility(View.GONE);
                arbIDContainer.setVisibility(View.GONE);
                dataContainer.setVisibility(View.GONE);
                blacklistContainer.setVisibility(View.GONE);
                autoBlacklistContainer.setVisibility(View.GONE);
                skipverifyContainer.setVisibility(View.GONE);
                timeoutContainer.setVisibility(View.GONE);
                stypeContainer.setVisibility(View.GONE);
                dtypeContainer.setVisibility(View.GONE);
                messageContainer.setVisibility(View.GONE);
                timeoutContainer.setVisibility(View.GONE);
                durationContainer.setVisibility(View.GONE);
                sprContainer.setVisibility(View.GONE);
                ecuResetTypeContainer.setVisibility(View.GONE);
                ecuResetMethodeContainer.setVisibility(View.GONE);
                numberContainer.setVisibility(View.GONE);
                securityLevelContainer.setVisibility(View.GONE);
                sessionTypeContainer.setVisibility(View.GONE);
                memLengthContainer.setVisibility(View.GONE);
                memSizeContainer.setVisibility(View.GONE);
                addrByteSizeContainer.setVisibility(View.GONE);
                memLengthByteSizeContainer.setVisibility(View.GONE);
                sessionSeqContainer.setVisibility(View.GONE);
                seedTargetContainer.setVisibility(View.GONE);
                interDelayContainer.setVisibility(View.GONE);
                iterationsContainer.setVisibility(View.GONE);

                // Show only for specific submodules
                if ("Dump".equals(selectedModule)) {
                    if ("None".equals(selectedSubModule)) {
                        candumpContainer.setVisibility(View.VISIBLE);
                        outputContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                        separateLineContainer.setVisibility(View.VISIBLE);
                        whitelistContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("Fuzzer".equals(selectedModule)) {
                    if ("brute".equals(selectedSubModule) || "mutate".equals(selectedSubModule)) {
                        outputContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                        responsesContainer.setVisibility(View.VISIBLE);
                        indexContainer.setVisibility(View.VISIBLE);
                        arbIDContainer.setVisibility(View.VISIBLE);
                        dataContainer.setVisibility(View.VISIBLE);
                    }
                    if ("mutate".equals(selectedSubModule)) {
                        seedContainer.setVisibility(View.VISIBLE);
                    }
                    if ("identify".equals(selectedSubModule) || "replay".equals(selectedSubModule)) {
                        fileContainer.setVisibility(View.VISIBLE);
                        responsesContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                    }
                    if ("replay".equals(selectedSubModule)) {
                        requestsContainer.setVisibility(View.VISIBLE);
                    }
                    if ("random".equals(selectedSubModule)) {
                        idContainer.setVisibility(View.VISIBLE);
                        indexContainer.setVisibility(View.VISIBLE);
                        minContainer.setVisibility(View.VISIBLE);
                        maxContainer.setVisibility(View.VISIBLE);
                        seedContainer.setVisibility(View.VISIBLE);
                        dataContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                        outputContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("Listener".equals(selectedModule)) {
                    if ("None".equals(selectedSubModule)) {
                        reverseContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("module_template".equals(selectedModule)) {
                    if ("None".equals(selectedSubModule)) {
                        idContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("Send".equals(selectedModule)) {
                    if ("file".equals(selectedSubModule)) {
                        delayContainer.setVisibility(View.VISIBLE);
                        loopContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                    }
                    if ("message".equals(selectedSubModule)) {
                        delayContainer.setVisibility(View.VISIBLE);
                        loopContainer.setVisibility(View.VISIBLE);
                        padContainer.setVisibility(View.VISIBLE);
                        messageContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("UDS".equals(selectedModule)) {
                    if ("discovery".equals(selectedSubModule) || "auto".equals(selectedSubModule)) {
                        minContainer.setVisibility(View.VISIBLE);
                        maxContainer.setVisibility(View.VISIBLE);
                        blacklistContainer.setVisibility(View.VISIBLE);
                        autoBlacklistContainer.setVisibility(View.VISIBLE);
                        skipverifyContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                    }
                    if ("services".equals(selectedSubModule) || "dump_dids".equals(selectedSubModule)) {
                        timeoutContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                    if ("subservices".equals(selectedSubModule)) {
                        timeoutContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                        stypeContainer.setVisibility(View.VISIBLE);
                        dtypeContainer.setVisibility(View.VISIBLE);
                    }
                    if ("ecu_reset".equals(selectedSubModule)) {
                        timeoutContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                        ecuResetTypeContainer.setVisibility(View.VISIBLE);
                    }
                    if ("security_seed".equals(selectedSubModule)) {
                        delayContainer.setVisibility(View.VISIBLE);
                        numberContainer.setVisibility(View.VISIBLE);
                        ecuResetTypeContainer.setVisibility(View.VISIBLE);
                        sessionTypeContainer.setVisibility(View.VISIBLE);
                        securityLevelContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                    if ("testerpresent".equals(selectedSubModule)) {
                        durationContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                        sprContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                    }
                    if ("dump_dids".equals(selectedSubModule)) {
                        mindidContainer.setVisibility(View.VISIBLE);
                        maxdidContainer.setVisibility(View.VISIBLE);
                    }
                    if ("read_mem".equals(selectedSubModule)) {
                        timeoutContainer.setVisibility(View.VISIBLE);
                        startAddrContainer.setVisibility(View.VISIBLE);
                        memLengthContainer.setVisibility(View.VISIBLE);
                        memSizeContainer.setVisibility(View.VISIBLE);
                        addrByteSizeContainer.setVisibility(View.VISIBLE);
                        memLengthByteSizeContainer.setVisibility(View.VISIBLE);
                        outputContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                    if ("auto".equals(selectedSubModule)) {
                        timeoutContainer.setVisibility(View.VISIBLE);
                        mindidContainer.setVisibility(View.VISIBLE);
                        maxdidContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("UDS_Fuzz".equals(selectedModule)) {
                    if ("delay_fuzzer".equals(selectedSubModule)) {
                        ecuResetTypeContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                        sessionSeqContainer.setVisibility(View.VISIBLE);
                        seedTargetContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                    if ("seed_randomness_fuzzer".equals(selectedSubModule)) {
                        ecuResetTypeContainer.setVisibility(View.VISIBLE);
                        ecuResetMethodeContainer.setVisibility(View.VISIBLE);
                        delayContainer.setVisibility(View.VISIBLE);
                        sessionSeqContainer.setVisibility(View.VISIBLE);
                        interDelayContainer.setVisibility(View.VISIBLE);
                        iterationsContainer.setVisibility(View.VISIBLE);
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                }
                if ("XCP".equals(selectedModule)) {
                    if ("discovery".equals(selectedSubModule)) {
                        minContainer.setVisibility(View.VISIBLE);
                        maxContainer.setVisibility(View.VISIBLE);
                        blacklistContainer.setVisibility(View.VISIBLE);
                        autoBlacklistContainer.setVisibility(View.VISIBLE);
                    }
                    if ("info".equals(selectedSubModule) || "commands".equals(selectedSubModule)) {
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                    }
                    if ("dump".equals(selectedSubModule)) {
                        srcContainer.setVisibility(View.VISIBLE);
                        dstContainer.setVisibility(View.VISIBLE);
                        startAddrContainer.setVisibility(View.VISIBLE);
                        lengthContainer.setVisibility(View.VISIBLE);
                        outputContainer.setVisibility(View.VISIBLE);
                        fileContainer.setVisibility(View.VISIBLE);
                    }
                }
            }

            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        startButton.setOnClickListener(v -> {
            String module = (String) moduleSpinner.getSelectedItem();
            String subModule = (String) subModuleSpinner.getSelectedItem();

            if ("Modules".equals(module) || "Sub-Modules".equals(subModule)) {
                showToast("Please select a Module and Sub-Module.");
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
                    showToast("Unknown module selected.");
            }
        });

        return rootView;
    }

    private String getVisibleParam(EditText editText, String prefix) {
        if (editText != null) {
            View container = (View) editText.getParent().getParent();
            if (container.getVisibility() == View.VISIBLE && container.isEnabled()) {
                String input = editText.getText().toString().trim();
                if (!input.isEmpty() && !input.equals(editText.getHint().toString())) {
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

    private void runDump(String dump_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String whitelistValue = getVisibleParam(whitelistContainer.getEditText(), " ");
        String separateLineValue = getVisibleParam(separateLineContainer.getEditText(), " -s ");
        String outputEnabled = "";
        if (outputContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat outputSwitch = outputContainer.findViewById(R.id.btn_toggle_output);
            if (outputSwitch != null && outputSwitch.isChecked()) {
                String filePath = SelectedFile.getText().toString().trim();
                if (!filePath.isEmpty()) {
                    outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
                }
            }
        }

        String candumpEnabled = "";
        if (candumpContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat candumpSwitch = candumpContainer.findViewById(R.id.btn_toggle_candump);
            if (candumpSwitch != null && candumpSwitch.isChecked()) {
                candumpEnabled = " -c";
            }
        }

        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " dump";

        if (dump_module.equals("None")) {
            run_cmd(cmdBase + outputEnabled + candumpEnabled + separateLineValue + whitelistValue);
        } else {
            showToast("Unknown dump submodule: " + dump_module);
        }
    }

    private void runFuzzer(String fuzzer_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String outputEnabled = "";
        if (outputContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat outputSwitch = outputContainer.findViewById(R.id.btn_toggle_output);
            if (outputSwitch != null && outputSwitch.isChecked()) {
                String filePath = SelectedFile.getText().toString().trim();
                if (!filePath.isEmpty()) {
                    outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
                }
            }
        }

        String responsesEnabled = "";
        if (responsesContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat responsesSwitch = responsesContainer.findViewById(R.id.btn_toggle_responses);
            if (responsesSwitch != null && responsesSwitch.isChecked()) {
                responsesEnabled = " -responses";
            }
        }

        String requestsEnabled = "";
        if (requestsContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat requestsSwitch = requestsContainer.findViewById(R.id.btn_toggle_requests);
            if (requestsSwitch != null && requestsSwitch.isChecked()) {
                requestsEnabled = " -requests";
            }
        }

        String selected_file = "";
        if (fileContainer.getVisibility() == View.VISIBLE) {
            String text = SelectedFile.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_file = text;
            }
        }

        String idValue = getVisibleParam(idContainer.getEditText(), " -id ");
        String seedValue = getVisibleParam(seedContainer.getEditText(), " -seed ");
        String minValue = getVisibleParam(minContainer.getEditText(), " -min ");
        String maxValue = getVisibleParam(minContainer.getEditText(), " -max ");
        String delayValue = getVisibleParam(delayContainer.getEditText(), " -delay ");
        String indexValue = getVisibleParam(indexContainer.getEditText(), " -index ");
        String arbIDValue = getVisibleParam(arbIDContainer.getEditText(), " ");
        String dataValue = getVisibleParam(dataContainer.getEditText(), " ");
        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " fuzzer ";

        switch (fuzzer_module) {
            case "brute":
                run_cmd(cmdBase + "brute" + outputEnabled + responsesEnabled + indexValue + delayValue + arbIDValue + dataValue);
                break;
            case "identify":
                run_cmd(cmdBase + "identify" + responsesEnabled + delayValue + " " + selected_file);
                break;
            case "mutate":
                run_cmd(cmdBase + "mutate" + responsesEnabled + outputEnabled + seedValue + indexValue + delayValue + arbIDValue + dataValue);
                break;
            case "random":
                run_cmd(cmdBase + "random" + idValue + dataValue + outputEnabled + minValue + maxValue + indexValue + seedValue + delayValue);
                break;
            case "replay":
                run_cmd(cmdBase + "replay" + requestsEnabled + responsesEnabled + delayValue + " " + selected_file);
                break;
            default:
                showToast("Unknown fuzzer submodule: " + fuzzer_module);
        }
    }

    private void runListener(String listener_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String reverseEnabled = "";
        if (reverseContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat reverseSwitch = reverseContainer.findViewById(R.id.btn_toggle_reverse);
            if (reverseSwitch != null && reverseSwitch.isChecked()) {
                reverseEnabled = " -r";
            }
        }

        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " listener";

        if (listener_module.equals("None")) {
            run_cmd(cmdBase + reverseEnabled);
        } else {
            showToast("Unknown listener submodule: " + listener_module);
        }
    }

    private void runModuleTemplate(String moduleTemplate_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String idValue = getVisibleParam(idContainer.getEditText(), " -id ");
        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " module_template";

        if (moduleTemplate_module.equals("None")) {
            run_cmd(cmdBase + idValue);
        } else {
            showToast("Unknown module_template submodule: " + moduleTemplate_module);
        }
    }

    private void runSend(String send_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String selected_message = "";
        if (messageContainer.getVisibility() == View.VISIBLE) {
            String text = SelectedMessage.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_message = text;
            }
        }
        String selected_file = "";
        if (fileContainer.getVisibility() == View.VISIBLE) {
            String text = SelectedFile.getText().toString().trim();
            if (!text.isEmpty()) {
                selected_file = text;
            }
        }
        String loopEnabled = "";
        if (loopContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat loopSwitch = loopContainer.findViewById(R.id.btn_toggle_loop);
            if (loopSwitch != null && loopSwitch.isChecked()) {
                loopEnabled = " --loop";
            }
        }
        String padEnabled = "";
        if (padContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat padSwitch = padContainer.findViewById(R.id.btn_toggle_pad);
            if (padSwitch != null && padSwitch.isChecked()) {
                padEnabled = " --pad";
            }
        }
        String delayValue = getVisibleParam(delayContainer.getEditText(), " --delay ");
        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " send ";

        switch (send_module) {
            case "file":
                run_cmd(cmdBase + "file" + delayValue + loopEnabled + " " + selected_file);
                break;
            case "message":
                run_cmd(cmdBase + "message" + padEnabled + delayValue + loopEnabled + " " + selected_message);
                break;
            default:
                showToast("Unknown send submodule: " + send_module);
        }
    }

    private void runUDS(String uds_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String skipverifyEnabled = "";
        if (skipverifyContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat skipverifySwitch = skipverifyContainer.findViewById(R.id.btn_toggle_skipverify);
            if (skipverifySwitch != null && skipverifySwitch.isChecked()) {
                skipverifyEnabled = " --skipverify";
            }
        }

        String sprEnabled = "";
        if (sprContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat sprSwitch = sprContainer.findViewById(R.id.btn_toggle_spr);
            if (sprSwitch != null && sprSwitch.isChecked()) {
                sprEnabled = " -spr";
            }
        }

        String outputEnabled = "";
        if (outputContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat outputSwitch = outputContainer.findViewById(R.id.btn_toggle_output);
            if (outputSwitch != null && outputSwitch.isChecked()) {
                String filePath = SelectedFile.getText().toString().trim();
                if (!filePath.isEmpty()) {
                    outputEnabled = " --outfile " + ShellExecuter.shellEscape(filePath);
                }
            }
        }

        String dtypeValue = getVisibleParam(dtypeContainer.getEditText(), " ");
        String stypeValue = getVisibleParam(stypeContainer.getEditText(), " ");
        String srcValue = getVisibleParam(srcContainer.getEditText(), " ");
        String dstValue = getVisibleParam(dstContainer.getEditText(), " ");
        String mindidValue = getVisibleParam(mindidContainer.getEditText(), " --min_did ");
        String maxdidValue = getVisibleParam(maxdidContainer.getEditText(), " --max_did ");
        String minValue = getVisibleParam(minContainer.getEditText(), " -min ");
        String maxValue = getVisibleParam(maxContainer.getEditText(), " -max ");
        String delayValue = getVisibleParam(delayContainer.getEditText(), " -d ");
        String durationValue = getVisibleParam(durationContainer.getEditText(), " --duration ");
        String timeoutValue = getVisibleParam(timeoutContainer.getEditText(), " -t ");
        String numberValue = getVisibleParam(numberContainer.getEditText(), " --num ");
        String blacklistValue = getVisibleParam(blacklistContainer.getEditText(), " --blacklist ");
        String autoBlacklistValue = getVisibleParam(autoBlacklistContainer.getEditText(), " --autoblacklist ");
        String startAddrValue = getVisibleParam(startAddrContainer.getEditText(), " --start_addr ");
        String memLengthValue = getVisibleParam(memLengthContainer.getEditText(), " --mem_length ");
        String memSizeValue = getVisibleParam(memSizeContainer.getEditText(), " --mem_size ");
        String addrByteSizeValue = getVisibleParam(addrByteSizeContainer.getEditText(), " --address_byte_size ");
        String memLengthByteSizeValue = getVisibleParam(memLengthByteSizeContainer.getEditText(), " --memory_length_byte_size ");
        String ecuResetValue = getVisibleSpinnerValue(ecuResetTypeSpinner, ecuResetTypeContainer, " ");
        String sessiontypeValue = getVisibleSpinnerOrInputValue(
                sessionTypeSpinner,
                sessionTypeContainer,
                sessionTypeInputContainer
        );

        String levelValue = getVisibleSpinnerOrInputValue(
                securityLevelSpinner,
                securityLevelContainer,
                securityLevelInputContainer
        );

        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " uds ";

        switch (uds_module) {
            case "discovery":
                run_cmd(cmdBase + "discovery" + minValue + maxValue + delayValue + blacklistValue + autoBlacklistValue + skipverifyEnabled);
                break;
            case "services":
                run_cmd(cmdBase + "services" + timeoutValue + srcValue + dstValue);
                break;
            case "subservices":
                run_cmd(cmdBase + "subservices" + timeoutValue + dtypeValue + stypeValue + srcValue + dstValue);
                break;
            case "ecu_reset":
                run_cmd(cmdBase + "ecu_reset" + timeoutValue + ecuResetValue + srcValue + dstValue);
                break;
            case "testerpresent":
                run_cmd(cmdBase + "testerpresent" + delayValue + durationValue + sprEnabled + srcValue);
                break;
            case "security_seed":
                String resetValue = getVisibleSpinnerValue(ecuResetTypeSpinner, ecuResetTypeContainer, " --reset ");
                run_cmd(cmdBase + "security_seed" + resetValue + delayValue + numberValue + sessiontypeValue + levelValue + srcValue + dstValue);
                break;
            case "dump_dids":
                run_cmd(cmdBase + "dump_dids" + timeoutValue + mindidValue + maxdidValue + srcValue + dstValue);
                break;
            case "read_mem":
                run_cmd(cmdBase + "read_mem" + timeoutValue + startAddrValue + memLengthValue + memSizeValue + addrByteSizeValue + memLengthByteSizeValue + outputEnabled + srcValue + dstValue);
                break;
            case "auto":
                run_cmd(cmdBase + "auto" + minValue + maxValue + blacklistValue + autoBlacklistValue + skipverifyEnabled + delayValue + timeoutValue + mindidValue + maxdidValue);
                break;
            default:
                showToast("Unknown UDS submodule: " + uds_module);
        }
    }

    private void runUDSFuzz(String uds_fuzz_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String ecuResetValue = getVisibleSpinnerValue(ecuResetTypeSpinner, ecuResetTypeContainer, " --reset ");
        String ecuResetMethodeValue = getVisibleSpinnerValue(ecuResetMethodeSpinner, ecuResetMethodeContainer, " --reset_method ");
        String delayValue = getVisibleParam(delayContainer.getEditText(), " -d ");
        String sessionSeqValue = getVisibleParam(sessionSeqContainer.getEditText(), " ");
        String seedTargetValue = getVisibleParam(seedTargetContainer.getEditText(), " ");
        String srcValue = getVisibleParam(srcContainer.getEditText(), " ");
        String dstValue = getVisibleParam(dstContainer.getEditText(), " ");
        String interDelayValue = getVisibleParam(interDelayContainer.getEditText(), " --inter_delay ");
        String iterationsValue = getVisibleParam(iterationsContainer.getEditText(), " --iter ");

        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " uds_fuzz ";

        switch (uds_fuzz_module) {
            case "delay_fuzzer":
                run_cmd(cmdBase + "delay_fuzzer" + ecuResetValue + delayValue + sessionSeqValue + seedTargetValue + srcValue + dstValue);
                break;
            case "seed_randomness_fuzzer":
                run_cmd(cmdBase + "seed_randomness_fuzzer" + iterationsValue + ecuResetValue + interDelayValue + ecuResetMethodeValue + delayValue + sessionSeqValue + srcValue + dstValue);
                break;
            default:
                showToast("Unknown UDS_Fuzz submodule: " + uds_fuzz_module);
        }
    }

    private void runXCP(String xcp_module) {
        if (selected_caniface == null || selected_caniface.isEmpty() || selected_caniface.equals("Interfaces")) {
            showToast("Please choose a CAN Interface!");
            return;
        }

        String outputEnabled = "";
        if (outputContainer.getVisibility() == View.VISIBLE) {
            SwitchCompat outputSwitch = outputContainer.findViewById(R.id.btn_toggle_output);
            if (outputSwitch != null && outputSwitch.isChecked()) {
                String filePath = SelectedFile.getText().toString().trim();
                if (!filePath.isEmpty()) {
                    outputEnabled = " -f " + ShellExecuter.shellEscape(filePath);
                }
            }
        }

        String startAddrValue = getVisibleParam(startAddrContainer.getEditText(), " ");
        String lengthValue = getVisibleParam(lengthContainer.getEditText(), " ");
        String srcValue = getVisibleParam(srcContainer.getEditText(), " ");
        String dstValue = getVisibleParam(dstContainer.getEditText(), " ");
        String minValue = getVisibleParam(minContainer.getEditText(), " -min ");
        String maxValue = getVisibleParam(maxContainer.getEditText(), " -max ");
        String blacklistValue = getVisibleParam(blacklistContainer.getEditText(), " -blacklist ");
        String autoBlacklistValue = getVisibleParam(autoBlacklistContainer.getEditText(), " -autoblacklist ");

        String cmdBase = "printf \"[default]\ninterface = socketcan\nchannel = " + selected_caniface + "\" > $HOME/.canrc && caringcaribou -i " + selected_caniface + " xcp ";

        switch (xcp_module) {
            case "discovery":
                run_cmd(cmdBase + "discovery" + minValue + maxValue + blacklistValue + autoBlacklistValue);
                break;
            case "info":
                run_cmd(cmdBase + "info" + srcValue + dstValue);
                break;
            case "commands":
                run_cmd(cmdBase + "commands" + srcValue + dstValue);
                break;
            case "dump":
                run_cmd(cmdBase + "dump" + srcValue + dstValue + startAddrValue + lengthValue + outputEnabled);
                break;
            default:
                showToast("Unknown XCP submodule: " + xcp_module);
        }
    }
}
