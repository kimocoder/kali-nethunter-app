package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.TextViewCompat;

import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

    final ShellExecuter exe = new ShellExecuter();
    private final ExecutorService executorService = Executors.newCachedThreadPool();
    private Context context;
    private String selected_caniface;
    private String selected_module;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.carsenal_msf, container, false);

        final EditText selected_baud = rootView.findViewById(R.id.baud_speed);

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

        // ELM327 Relay
        ImageButton elm327relayButton = rootView.findViewById(R.id.run_relay);

        elm327relayButton.setOnClickListener(v -> {
            String baudSpeed = selected_baud.getText().toString();

            String baudValue;
            if (!baudSpeed.isEmpty()) {
                baudValue = " -b " + baudSpeed;
            } else {
                baudValue = "";
            }

            run_cmd("/usr/share/metasploit-framework/tools/hardware/elm327_relay.rb -s " + selected_caniface + baudValue);
        });

        // Modules
        final Spinner modulesList = rootView.findViewById(R.id.msf_modules_spinner);

        executorService.submit(() -> {
            String result = exe.RunAsChrootOutput(
                    "basename /usr/share/metasploit-framework/modules/auxiliary/server/local_hwbridge.rb && " +
                             "basename /usr/share/metasploit-framework/modules/auxiliary/client/hwbridge/connect.rb && " +
                             "ls /usr/share/metasploit-framework/modules/post/hardware/automotive/"
            );

            ArrayList<String> module = new ArrayList<>();
            module.add("MSF Modules"); // Non-selectable header

            if (result == null || result.trim().isEmpty()) {
                module.add("Module (None)");
            } else {
                module.addAll(Arrays.asList(result.split("\n")));
            }

            new Handler(Looper.getMainLooper()).post(() -> {
                ArrayAdapter<String> adapter = new ArrayAdapter<String>(requireContext(), android.R.layout.simple_list_item_1, module) {
                    @Override
                    public boolean isEnabled(int position) {
                        return position != 0; // Disable the first item
                    }

                    @Override
                    public View getDropDownView(int position, View convertView, @NonNull ViewGroup parent) {
                        View view = super.getDropDownView(position, convertView, parent);
                        TextView tv = (TextView) view;
                        tv.setTextColor(position == 0 ? Color.GRAY : Color.WHITE);
                        return view;
                    }
                };

                modulesList.setAdapter(adapter);

                modulesList.setSelection(0);  // Set initial selection to "MSF Modules"

                modulesList.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                        if (pos != 0) {
                            selected_module = parentView.getItemAtPosition(pos).toString();
                            sharedpreferences.edit().putInt("selected_module", pos).apply();
                        }
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parentView) {
                        selected_module = "Module (None)";
                    }
                });
            });
        });

        TextView infoText = rootView.findViewById(R.id.module_info_text);
        LinearLayout optionsContainer = rootView.findViewById(R.id.module_options_container);

        // Info button
        Button infoBtn = rootView.findViewById(R.id.info_module);
        infoBtn.setOnClickListener(v -> {
            if (selected_module == null || selected_module.equals("Module (None)")) {
                showToast("Select a module first");
                return;
            }

            String moduleNameKey = selected_module.replace(".rb", "").toLowerCase();
            Integer resIdObj = MODULE_INFO_STRING_IDS.get(moduleNameKey);

            if (resIdObj == null || resIdObj == 0) {
                showToast("No info available for this module");
                return;
            }

            String moduleInfo = getString(resIdObj);

            // Build popup dialog
            new Handler(Looper.getMainLooper()).post(() -> {
                AlertDialog.Builder builder = new AlertDialog.Builder(context);
                builder.setTitle("Module Information");
                builder.setMessage(moduleInfo);
                builder.setPositiveButton("Close", (dialog, which) -> dialog.dismiss());
                AlertDialog dialog = builder.create();
                dialog.show();

                Button closeButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (closeButton != null) {
                    closeButton.setTextColor(Color.WHITE);
                }
            });
        });

        // Set button
        Button setBtn = rootView.findViewById(R.id.set_module);
        setBtn.setOnClickListener(v -> {
            if (selected_module == null || selected_module.equals("Module (None)")) {
                showToast("Select a module first");
                return;
            }

            infoText.setVisibility(View.GONE);

            String moduleKey = selected_module.replace(".rb", "").toLowerCase().trim();
            Integer optionsStringIdObj = MODULE_SET_STRING_IDS.get(moduleKey);

            if (optionsStringIdObj == null || optionsStringIdObj == 0) {
                infoText.setVisibility(View.VISIBLE);
                infoText.setText(R.string.can_no_options_for_module);
                return;
            }

            String optionsText = getString(optionsStringIdObj);
            String[] optionLines = optionsText.split("\n");

            LinearLayout inputLayout = new LinearLayout(requireContext());
            inputLayout.setOrientation(LinearLayout.VERTICAL);
            inputLayout.setPadding(20, 20, 20, 20);

            Map<String, EditText> userInputs = new LinkedHashMap<>();

            for (String line : optionLines) {
                line = line.trim();
                if (line.isEmpty()) continue;

                if (!line.contains("|")) {
                    TextView header = new TextView(requireContext());
                    header.setText(line);
                    TextViewCompat.setTextAppearance(header, android.R.style.TextAppearance_Medium);
                    header.setTypeface(null, Typeface.BOLD);
                    header.setPadding(0, 30, 0, 30);

                    inputLayout.addView(header);
                    continue;
                }

                String[] parts = line.split("\\|");
                String name = parts.length > 0 ? parts[0].trim() : "";
                String defaultVal = parts.length > 1 ? parts[1].trim() : "";
                String required = parts.length > 2 ? parts[2].trim() : "optional";

                if (name.isEmpty()) continue;

                TextView label = new TextView(requireContext());
                label.setText(String.format("%s (%s)", name, required));
                label.setTextSize(14);
                label.setPadding(0, 10, 0, 4);

                EditText input = new EditText(requireContext());
                input.setHint("Enter " + name);
                input.setText(defaultVal);
                input.setTag(name);
                input.setTextSize(14);

                inputLayout.addView(label);
                inputLayout.addView(input);

                userInputs.put(name, input);
            }

            optionsContainer.removeAllViews();
            optionsContainer.addView(inputLayout);
            optionsContainer.setVisibility(View.VISIBLE);
            optionsContainer.setTag(userInputs);
        });

        boolean inappterm;
        inappterm = sharedpreferences.getBoolean("inapp_terminal_enabled", false);
        Button msfBtn = rootView.findViewById(R.id.msfconsole_start);
        msfBtn.setOnClickListener(v -> executorService.submit(() -> {
            if (inappterm) {
                // in-app terminal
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
        }));

        Button runBtn = rootView.findViewById(R.id.run_module);
        runBtn.setOnClickListener(v -> {
            if (selected_module == null || selected_module.equals("Module (None)")) {
                showToast("Select a module first");
                return;
            }

            @SuppressWarnings("unchecked")
            Map<String, EditText> userInputs = (Map<String, EditText>) optionsContainer.getTag();

            if (userInputs == null || userInputs.isEmpty()) {
                showToast("Please press Set and fill options first.");
                return;
            }

            // Build a list of commands (one command per entry)
            List<String> commands = new ArrayList<>();
            String moduleName = selected_module.replace(".rb", "");
            // outside app term handler
            StringBuilder msfCmd = new StringBuilder();

            if (moduleName.equals("connect")) {
                // outside term
                msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use auxiliary/client/hwbridge/")
                        .append(moduleName)
                        .append("`echo -ne '\\015'`");
                // inapp term
                commands.add("use auxiliary/client/hwbridge/" + moduleName);
            } else if (moduleName.equals("local_hwbridge")) {
                // outside term
                msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use auxiliary/server/")
                        .append(moduleName)
                        .append("`echo -ne '\\015'`");
                // inapp term
                commands.add("use auxiliary/server/" + moduleName);
            } else {
                // outside app term append run append module
                msfCmd.append("msfsession=$(screen -ls | awk '/^[[:space:]]*[0-9]+\\.msf/ {print $1}'\n);screen -S $msfsession -X stuff \"use post/hardware/automotive/")
                        .append(moduleName)
                        .append("`echo -ne '\\015'`");
                // inapp term
                commands.add("use post/hardware/automotive/" + moduleName);
            }

            for (Map.Entry<String, EditText> entry : userInputs.entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue().getText().toString().trim();

                if (!value.isEmpty()) {
                    // sanitize single quotes so the value can be safely single-quoted on the shell
                    String sanitized = value.replace("'", "'\"'\"'");
                    // outside term
                    msfCmd.append("set ").append(key.toUpperCase()).append(" '").append(sanitized).append("'`echo -ne '\\015'`");
                    // inapp term
                    commands.add("set " + key.toUpperCase() + " '" + sanitized + "'");
                }
            }

            // final run command
            // outside term
            msfCmd.append("run\"`echo -ne '\\015'`;screen -d -r $msfsession;exit");
            // inapp term
            commands.add("run");

            // execute commands one-by-one on the background executor
            executorService.submit(() -> {
                if (inappterm) {
                    // in-app terminal
                    for (String cmd : commands) {
                        run_cmd_inapp(cmd);
                        try {
                            Thread.sleep(50);
                        } catch (InterruptedException ignored) { }
                    }
                } else {
                    // use screen if inapp disabled
                    run_cmd(msfCmd.toString());
                }
            });
        });

        return rootView;
    }
}
