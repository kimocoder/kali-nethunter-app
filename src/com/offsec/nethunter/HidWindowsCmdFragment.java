package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class HidWindowsCmdFragment extends HidFragment implements OnClickListener {
    private Context context;
    private Activity activity;
    private String configFilePath;
    private String loadFilePath;
    final ShellExecuter exe = new ShellExecuter();

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
        activity = getActivity();
        configFilePath = NhPaths.APP_SD_FILES_PATH + "/configs/hid-cmd.conf";
        // Use relative path here; join with base where needed
        loadFilePath = "scripts/hid";
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.hid_windows_cmd, container, false);
        TextView wincmdDescription = rootView.findViewById(R.id.hid_wincmd_desc);
        SharedPreferences sharedpreferences = activity.getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
        if (iswatch) wincmdDescription.setText("Windows CMD");
        EditText source = rootView.findViewById(R.id.windowsCmdSource);
        exe.ReadFile_ASYNC(configFilePath, source);
        Button b = rootView.findViewById(R.id.windowsCmdUpdate);
        Button b1 = rootView.findViewById(R.id.windowsCmdLoad);
        Button b2 = rootView.findViewById(R.id.windowsCmdSave);
        b.setOnClickListener(this);
        b1.setOnClickListener(this);
        b2.setOnClickListener(this);
        return rootView;
    }

    public void onClick(View v) {
        int id = v.getId();
        if (id == R.id.windowsCmdUpdate) {
            if (getView() == null) {
                return;
            }
            EditText source = getView().findViewById(R.id.windowsCmdSource);
            String text = source.getText().toString();
            boolean isSaved = exe.SaveFileContents(text, configFilePath);
            if (isSaved) {
                NhPaths.showMessage(context, "Source updated");
            }
        } else if (id == R.id.windowsCmdLoad) {
            try {
                File scriptsDir = new File(NhPaths.APP_SD_FILES_PATH, loadFilePath);
                if (!scriptsDir.exists() && !scriptsDir.mkdirs()) {
                    NhPaths.showMessage(context, "Failed to create directory: " + scriptsDir.getAbsolutePath());
                }
            } catch (Exception e) {
                NhPaths.showMessage(context, e.getMessage());
            }
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            Uri selectedUri = Uri.fromFile(new File(NhPaths.APP_SD_FILES_PATH, loadFilePath));
            intent.setDataAndType(selectedUri, "file/*");
            this.filePickerLauncher.launch(intent);
        } else if (id == R.id.windowsCmdSave) {
            try {
                File scriptsDir = new File(NhPaths.APP_SD_FILES_PATH, loadFilePath);
                if (!scriptsDir.exists() && !scriptsDir.mkdirs()) {
                    NhPaths.showMessage(context, "Failed to create directory: " + scriptsDir.getAbsolutePath());
                }
            } catch (Exception e) {
                NhPaths.showMessage(context, e.getMessage());
            }
            MaterialAlertDialogBuilder alert = getMaterialAlertDialogBuilder();
            alert.setNegativeButton("Cancel", (dialog, whichButton) -> {
                ///Do nothing
            });
            alert.show();
        } else {
            NhPaths.showMessage(context, "Unknown click");
        }
    }

    @NonNull
    private MaterialAlertDialogBuilder getMaterialAlertDialogBuilder() {
        MaterialAlertDialogBuilder alert = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat);

        alert.setTitle("Name");
        alert.setMessage("Please enter a name for your script.");

        // Set an EditText view to get user input
        final EditText input = new EditText(activity);
        alert.setView(input);

        alert.setPositiveButton("Ok", (dialog, whichButton) -> {
            String value = input.getText().toString();
            if (!value.isEmpty()) {
                // Save under APP_SD_FILES_PATH/scripts/hid
                File scriptsDir = new File(NhPaths.APP_SD_FILES_PATH, loadFilePath);
                File scriptFile = new File(scriptsDir, value + ".conf");
                if (!scriptFile.exists()) {
                    try {
                        if (getView() == null) {
                            return;
                        }
                        EditText source1 = getView().findViewById(R.id.windowsCmdSource);
                        String text1 = source1.getText().toString();
                        if (!scriptFile.createNewFile()) {
                            NhPaths.showMessage(context, "Could not create file: " + scriptFile.getAbsolutePath());
                            return;
                        }
                        FileOutputStream fOut = new FileOutputStream(scriptFile);
                        OutputStreamWriter myOutWriter = new OutputStreamWriter(fOut);
                        myOutWriter.append(text1);
                        myOutWriter.close();
                        fOut.close();
                        NhPaths.showMessage(context,"Script saved");
                    } catch (Exception e) {
                        NhPaths.showMessage(context, e.getMessage());
                    }
                } else {
                    NhPaths.showMessage(context,"File already exists");
                }
            } else {
                NhPaths.showMessage(context,"Wrong name provided");
            }
        });
        return alert;
    }
}
