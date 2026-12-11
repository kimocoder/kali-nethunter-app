package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.databinding.HidWindowsCmdBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

/**
 * Windows CMD payload tab: the monospace script editor the hid-cmd attack
 * types. Update/load/save all report through RootCommand state and the host
 * console; the config save never blocks the main thread on su.
 */
public class HidWindowsCmdFragment extends Fragment {
    private HidWindowsCmdBinding binding;
    private String configFilePath;
    private String loadFilePath;       // relative to APP_SD_FILES_PATH
    private LiveData<CommandState> saveRun;      // per-tab save state, from the runner
    private boolean saveReported;                // the result line lands once, not per rotation

    private final ActivityResultLauncher<Intent> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
                        || result.getData().getData() == null) return;
                String filePath = result.getData().getData().getPath();
                if (filePath == null || filePath.isEmpty()) return;
                loadPickedScript(filePath);
            });

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Use relative path here; join with base where needed
        configFilePath = NhPaths.APP_SD_FILES_PATH + "/configs/hid-cmd.conf";
        loadFilePath = "scripts/hid";
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = HidWindowsCmdBinding.inflate(inflater, container, false);
        SharedPreferences sharedpreferences = requireActivity().getSharedPreferences(
                BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        if (sharedpreferences.getBoolean("running_on_wearos", false)) {
            // Round screens get the short title instead of the long description.
            binding.hidWincmdDesc.setText(R.string.nh_hid_title_windows_cmd);
        }
        binding.windowsCmdUpdate.setOnClickListener(v -> saveSource());
        binding.windowsCmdLoad.setOnClickListener(v -> openScriptPicker());
        binding.windowsCmdSave.setOnClickListener(v -> promptSaveAs());
        // Skip the reload when recreating, so unsaved edits survive rotation.
        if (savedInstanceState == null) loadConfig();
        // A save started before rotation keeps driving the button from its LiveData.
        if (saveRun != null) saveRun.observe(getViewLifecycleOwner(), this::onSaveState);
        return binding.getRoot();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    /** Writes the editor contents to the config the hid-cmd attack reads. */
    private void saveSource() {
        if (binding == null) return;
        // Real in-flight check from the runner's state, never a sticky boolean.
        if (saveRun != null && !CommandState.finished(saveRun)) return;
        saveReported = false;
        String text = binding.windowsCmdSource.getText().toString();
        log(getString(R.string.nh_hid_saving));
        saveRun = RootCommand.run("cat << 'NH_EOF' > " + configFilePath, text, "NH_EOF");
        saveRun.observe(getViewLifecycleOwner(), this::onSaveState);
    }

    private void onSaveState(CommandState state) {
        if (binding == null) return;
        binding.windowsCmdUpdate.setEnabled(!state.isRunning());
        if (state.isRunning() || saveReported) return;
        saveReported = true;
        if (state instanceof CommandState.Succeeded) {
            log(getString(R.string.nh_hid_source_saved, configFilePath));
        } else {
            CommandResult result = state.result();
            log(result != null ? result.describeFailure()
                    : getString(R.string.nh_cmd_failed, -1));
        }
    }

    private void loadConfig() {
        RootCommand.run("cat " + configFilePath).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            if (state instanceof CommandState.Succeeded) {
                binding.windowsCmdSource.setText(state.result().stdout);
            }
        });
    }

    private void loadPickedScript(String filePath) {
        RootCommand.run("cat " + OwnedProcess.quote(filePath)).observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            if (state instanceof CommandState.Succeeded) {
                binding.windowsCmdSource.setText(state.result().stdout);
                log(getString(R.string.nh_hid_script_loaded, filePath));
            } else {
                CommandResult result = state.result();
                log(result != null ? result.describeFailure()
                        : getString(R.string.nh_cmd_failed, -1));
            }
        });
    }

    private void openScriptPicker() {
        try {
            File scriptsDir = new File(NhPaths.APP_SD_FILES_PATH, loadFilePath);
            if (!scriptsDir.exists() && !scriptsDir.mkdirs()) {
                log(getString(R.string.nh_hid_mkdir_failed, scriptsDir.getAbsolutePath()));
                return;
            }
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setDataAndType(Uri.fromFile(scriptsDir), "file/*");
            filePickerLauncher.launch(intent);
        } catch (Exception e) {
            // file:// picker URIs are rejected on modern targets; say so instead of crashing.
            log(getString(R.string.nh_hid_picker_failed));
        }
    }

    private void promptSaveAs() {
        Context context = requireContext();
        View field = LayoutInflater.from(context).inflate(R.layout.view_tech_dialog_field, null);
        TextInputLayout layout = field.findViewById(R.id.tech_dialog_text_layout);
        TextInputEditText input = field.findViewById(R.id.tech_dialog_text);
        layout.setHint(getString(R.string.nh_hid_script_name_label));
        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_hid_save_script_title)
                .setMessage(R.string.nh_hid_script_name_message)
                .setView(field)
                .setPositiveButton(android.R.string.ok, (dialog, which) ->
                        saveScriptAs(input.getText().toString()))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Plain file write under the app's sdcard tree (no root involved). */
    private void saveScriptAs(String name) {
        name = name.trim();
        if (name.isEmpty() || !name.matches("[A-Za-z0-9._-]+")) {
            log(getString(R.string.nh_hid_bad_name));
            return;
        }
        try {
            File scriptsDir = new File(NhPaths.APP_SD_FILES_PATH, loadFilePath);
            if (!scriptsDir.exists() && !scriptsDir.mkdirs()) {
                log(getString(R.string.nh_hid_mkdir_failed, scriptsDir.getAbsolutePath()));
                return;
            }
            // Save under APP_SD_FILES_PATH/scripts/hid
            File scriptFile = new File(scriptsDir, name + ".conf");
            if (scriptFile.exists()) {
                log(getString(R.string.nh_hid_file_exists, scriptFile.getAbsolutePath()));
                return;
            }
            if (binding == null) return;
            if (!scriptFile.createNewFile()) {
                log(getString(R.string.nh_hid_file_create_failed, scriptFile.getAbsolutePath()));
                return;
            }
            String text = binding.windowsCmdSource.getText().toString();
            try (FileOutputStream fOut = new FileOutputStream(scriptFile);
                 OutputStreamWriter writer = new OutputStreamWriter(fOut)) {
                writer.append(text);
            }
            log(getString(R.string.nh_hid_script_saved, scriptFile.getAbsolutePath()));
        } catch (Exception e) {
            log(getString(R.string.nh_hid_file_write_failed, String.valueOf(e.getMessage())));
        }
    }

    private void log(String line) {
        Fragment parent = getParentFragment();
        if (parent instanceof HidFragment) ((HidFragment) parent).logToConsole(line);
    }
}
