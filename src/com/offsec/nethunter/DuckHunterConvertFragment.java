package com.offsec.nethunter;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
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
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.databinding.DuckHunterConvertBinding;
import com.offsec.nethunter.utils.DuckyScriptIO;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class DuckHunterConvertFragment extends Fragment {
    private static final String TAG = "DuckHunterConvert";
    private static final String ARG_IN_PATH = "arg_in_path";
    private static final String PRESET_DIR = "duckyscripts";

    @Nullable
    private DuckHunterConvertBinding binding;
    private String duckyInputFile;
    private Context appContext;
    private boolean isReceiverRegistered;
    private final ConvertDuckyBroadcastReceiver convertDuckyBroadcastReceiver = new ConvertDuckyBroadcastReceiver();

    // Activity Result launcher for picking files
    private final ActivityResultLauncher<Intent> pickFileLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) return;
                if (binding == null) return;
                String FilePath = Objects.requireNonNull(result.getData().getData()).getPath();
                try {
                    binding.editSource.setText(DuckyScriptIO.readFrom(new File(FilePath)));
                    NhPaths.showMessage(getContext(), getString(R.string.nh_duck_loaded));
                } catch (Exception e) {
                    Log.e(TAG, "Error loading picked file", e);
                    NhPaths.showMessage(getContext(), getString(R.string.nh_duck_load_failed,
                            String.valueOf(e.getMessage())));
                }
            });

    public static DuckHunterConvertFragment newInstance(String inFilePath) {
        DuckHunterConvertFragment fragment = new DuckHunterConvertFragment();
        Bundle args = new Bundle();
        args.putString(ARG_IN_PATH, inFilePath);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appContext = requireContext().getApplicationContext();
        Bundle args = getArguments();
        if (args != null) {
            duckyInputFile = args.getString(ARG_IN_PATH);
        }
        if (!isReceiverRegistered) {
            // WRITEDUCKY arrives with the app context so the pipeline survives
            // this tab's view being recycled by the pager (onCreate->onDestroy)
            ContextCompat.registerReceiver(appContext, convertDuckyBroadcastReceiver,
                    new IntentFilter(BuildConfig.APPLICATION_ID + ".WRITEDUCKY"),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            isReceiverRegistered = true;
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        binding = DuckHunterConvertBinding.inflate(inflater, container, false);
        binding.referenceText.setMovementMethod(LinkMovementMethod.getInstance());

        binding.editSource.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                sendShouldConvert(true);
            }

            @Override
            public void afterTextChanged(Editable s) { }
        });

        binding.duckyLoad.setOnClickListener(v -> openPickedFile());
        binding.duckySave.setOnClickListener(v ->
                DuckyScriptIO.showSaveDialog(requireContext(), editorText()));

        setupPresetSpinner();
        return binding.getRoot();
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
                String selected = binding != null
                        ? (String) binding.duckhunterPresetSpinner.getSelectedItem() : null;
                if (selected == null) return;
                getPreset(selected);
                write_ducky();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (isReceiverRegistered && appContext != null) {
            appContext.unregisterReceiver(convertDuckyBroadcastReceiver);
            isReceiverRegistered = false;
        }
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

    private void getPreset(String filename) {
        if (binding == null) return;
        File file = new File(new File(NhPaths.APP_SD_FILES_PATH, PRESET_DIR), filename);
        try {
            binding.editSource.setText(DuckyScriptIO.readFrom(file));
        } catch (IOException e) {
            Log.e(TAG, "Error reading preset file: " + file.getAbsolutePath(), e);
            NhPaths.showMessage(getContext(), getString(R.string.nh_duck_load_failed,
                    String.valueOf(e.getMessage())));
        }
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

    /** Writes the editor content to the converter's input file; the Preview tab converts it. */
    private void write_ducky() {
        if (binding == null || duckyInputFile == null) return;
        try {
            DuckyScriptIO.saveTo(new File(duckyInputFile), editorText());
        } catch (IOException e) {
            Log.e(TAG, "Error writing ducky input file", e);
            NhPaths.showMessage(getContext(), getString(R.string.nh_duck_write_failed,
                    String.valueOf(e.getMessage())));
        }
    }

    private void openPickedFile() {
        if (!DuckyScriptIO.ensureScriptsDir()) {
            NhPaths.showMessage(getContext(), getString(R.string.nh_duck_save_failed,
                    DuckyScriptIO.scriptsDir().getAbsolutePath()));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        Uri selectedUri = Uri.parse(DuckyScriptIO.scriptsDir().getAbsolutePath());
        intent.setDataAndType(selectedUri, "file/*");
        pickFileLauncher.launch(intent);
    }

    private void sendShouldConvert(boolean shouldConvert) {
        Activity activity = getActivity();
        if (activity == null) return;
        activity.sendBroadcast(new Intent().putExtra("ACTION", "SHOULDCONVERT")
                .putExtra("SHOULDCONVERT", shouldConvert)
                .setAction(BuildConfig.APPLICATION_ID + ".SHOULDCONVERT")
                .setPackage(activity.getPackageName()));
    }

    public class ConvertDuckyBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String extra = intent != null ? intent.getStringExtra("ACTION") : null;
            if (Objects.equals(extra, "WRITEDUCKY")) {
                write_ducky();
                Context app = appContext != null ? appContext : context.getApplicationContext();
                app.sendBroadcast(new Intent()
                        .putExtra("ACTION", "PREVIEWDUCKY")
                        .setAction(BuildConfig.APPLICATION_ID + ".PREVIEWDUCKY")
                        .setPackage(app.getPackageName()));
            }
        }
    }
}
