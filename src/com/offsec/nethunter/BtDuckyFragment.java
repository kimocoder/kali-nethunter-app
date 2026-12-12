package com.offsec.nethunter;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.BtDuckyBinding;
import com.offsec.nethunter.utils.DuckyScriptIO;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class BtDuckyFragment extends BTFragment {
    private static final String TAG = "BtDuckyFragment";
    private static final String PRESET_DIR = "duckyscripts";
    private static final String TMP_FILE = NhPaths.SD_PATH + "/nh_files/.tmpbtdfile.txt";
    /** Chroot-side BadBT check: prints 1 when a target is connected, 0 when not. */
    private static final String BADBT_CHECK_CMD =
            "bluetoothctl info | grep -q 'Connected: yes' && echo 1 || echo 0";

    @Nullable
    private BtDuckyBinding binding;
    private boolean btConnected;

    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = BtDuckyBinding.inflate(inflater, container, false);

        setupPresetSpinner();
        binding.duckyLoad.setOnClickListener(v -> openFile());
        binding.duckySave.setOnClickListener(v ->
                DuckyScriptIO.showSaveDialog(requireContext(), editorText()));
        binding.duckyInject.setOnClickListener(v -> inject());
        binding.btCheckAgain.setOnClickListener(v -> probeBtServer());
        return binding.getRoot();
    }

    @Override
    public void onResume() {
        super.onResume();
        // Real state on entry and on return from the Bad Bluetooth tab; the
        // inject button is gated on it instead of toasting on failure.
        probeBtServer();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private String editorText() {
        return binding != null && binding.editSource.getText() != null
                ? binding.editSource.getText().toString() : "";
    }

    private void setupPresetSpinner() {
        String[] duckyscriptFiles = getDuckyScriptFiles();
        boolean hasPresets = duckyscriptFiles.length > 0;
        binding.presetBlock.setVisibility(hasPresets ? View.VISIBLE : View.GONE);
        binding.presetEmpty.setVisibility(hasPresets ? View.GONE : View.VISIBLE);
        if (!hasPresets) {
            binding.presetEmpty.setTitle(getString(R.string.nh_duck_preset_empty_title));
            binding.presetEmpty.setDetail(getString(R.string.nh_duck_preset_empty_detail));
            return;
        }


        ArrayAdapter<String> duckyscriptAdapter = new ArrayAdapter<>(requireContext(),
                R.layout.nh_duck_spinner_item, duckyscriptFiles);
        duckyscriptAdapter.setDropDownViewResource(R.layout.nh_duck_spinner_item);
        binding.duckhunterPresetSpinner.setAdapter(duckyscriptAdapter);
        binding.duckhunterPresetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (binding == null) return;
                String selectedPreset = (String) binding.duckhunterPresetSpinner.getSelectedItem();
                if (selectedPreset == null) return;
                File preset = new File(new File(NhPaths.APP_SD_FILES_PATH, PRESET_DIR), selectedPreset);
                try {
                    binding.editSource.setText(DuckyScriptIO.readFrom(preset));
                } catch (IOException e) {
                    Log.e(TAG, "Error reading preset", e);
                    NhPaths.showMessage(getContext(), getString(R.string.nh_duck_load_failed,
                            String.valueOf(e.getMessage())));
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private String[] getDuckyScriptFiles() {
        List<String> result = new ArrayList<>();
        File script_folder = new File(NhPaths.APP_SD_FILES_PATH, PRESET_DIR);
        File[] filesInFolder = script_folder.listFiles();
        if (filesInFolder == null) {
            return new String[0];
        }
        for (File file : filesInFolder) {
            if (!file.isDirectory()) {
                result.add(file.getName());
            }
        }
        Collections.sort(result);
        return result.toArray(new String[0]);
    }

    /** Reads the real BadBT connection state; never guesses from the button. */
    private void probeBtServer() {
        if (binding == null) return;
        btConnected = false;
        binding.duckyInject.setEnabled(false);
        binding.btServerStatus.setStatus(TechStatus.RUNNING, getString(R.string.nh_duck_bt_server_checking));

        LiveData<CommandState> run = RootCommand.runChroot(BADBT_CHECK_CMD);
        run.observe(getViewLifecycleOwner(), state -> {
            if (binding == null || state.isRunning()) return;
            CommandResult result = state.result();
            boolean connected = state instanceof CommandState.Succeeded
                    && result != null && "1".equals(result.stdout.trim());
            if (connected) {
                btConnected = true;
                binding.btServerStatus.setStatus(TechStatus.ON,
                        getString(R.string.nh_duck_bt_server_connected));
                binding.btServerHint.setVisibility(View.GONE);
                binding.duckyInject.setEnabled(true);
            } else {
                btConnected = false;
                boolean errored = !(state instanceof CommandState.Succeeded);
                binding.btServerStatus.setStatus(errored ? TechStatus.ERROR : TechStatus.OFF,
                        getString(errored ? R.string.nh_ui_status_error
                                : R.string.nh_duck_bt_server_disconnected));
                String hint = getString(R.string.nh_duck_bt_server_hint);
                if (errored && result != null) {
                    hint += "\n" + result.describeFailure();
                }
                binding.btServerHint.setText(hint);
                binding.btServerHint.setVisibility(View.VISIBLE);
                binding.duckyInject.setEnabled(false);
            }
        });
    }

    private void inject() {
        if (!btConnected) return;   // gated by the disabled state; the hint says why
        try {
            DuckyScriptIO.saveTo(new File(TMP_FILE), editorText());
        } catch (IOException e) {
            Log.e(TAG, "Error writing tmp script", e);
            NhPaths.showMessage(getContext(), getString(R.string.nh_duck_write_failed,
                    String.valueOf(e.getMessage())));
            return;
        }
        run_cmd("python3 /root/badbt/ducky.py -d " + TMP_FILE + "; exit");
    }

    private final ActivityResultLauncher<String[]> openFileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null || binding == null) return;
                try {
                    binding.editSource.setText(DuckyScriptIO.readFrom(requireContext(), uri));
                } catch (IOException e) {
                    Log.e(TAG, "Error reading file", e);
                    NhPaths.showMessage(getContext(), getString(R.string.nh_duck_load_failed,
                            String.valueOf(e.getMessage())));
                }
            });

    private void openFile() {
        openFileLauncher.launch(new String[]{"*/*"});
    }
}
