package com.offsec.nethunter.utils;

import android.content.Context;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.R;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;

/**
 * One home for the "save this duckyscript under a name" flow the DuckHunter
 * convert tab and the BT Ducky tab used to duplicate: the name dialog, the
 * {@code <name>.conf} write into nh_files/scripts/ducky, and the plain file
 * reads/writes both tabs need.
 *
 * HidWindowsCmdFragment keeps its own copy of the dialog on the HID screen;
 * if that tab ever wants to share, the semantics here match.
 */
public final class DuckyScriptIO {

    private static final String SCRIPTS_DIR = "scripts/ducky";
    private static final String SCRIPT_SUFFIX = ".conf";

    private DuckyScriptIO() {
    }

    /** Where named duckyscripts live: nh_files/scripts/ducky. */
    @NonNull
    public static File scriptsDir() {
        return new File(new File(NhPaths.APP_SD_FILES_PATH, "scripts"), "ducky");
    }

    /** The file a saved name maps to; callers validate the name first. */
    @NonNull
    public static File fileFor(@NonNull String name) {
        return new File(scriptsDir(), name + SCRIPT_SUFFIX);
    }

    /** Creates the scripts dir when missing; false (with a log) when it cannot be made. */
    public static boolean ensureScriptsDir() {
        File dir = scriptsDir();
        return dir.isDirectory() || dir.mkdirs();
    }

    /**
     * The shared save dialog: ask for a name, then write the content to
     * {@code scripts/ducky/<name>.conf}. Refuses to overwrite an existing
     * script, exactly like the two screens this replaces.
     */
    public static void showSaveDialog(@NonNull Context context, @NonNull String content) {
        LinearLayout body = (LinearLayout) LayoutInflater.from(context)
                .inflate(R.layout.view_tech_dialog_field, null, false);
        body.setPadding(context.getResources().getDimensionPixelSize(R.dimen.system_space_md),
                context.getResources().getDimensionPixelSize(R.dimen.system_space_sm),
                context.getResources().getDimensionPixelSize(R.dimen.system_space_md), 0);
        TextInputLayout fieldLayout = body.findViewById(R.id.tech_dialog_text_layout);
        TextInputEditText field = body.findViewById(R.id.tech_dialog_text);
        fieldLayout.setVisibility(View.VISIBLE);
        fieldLayout.setHint(context.getString(R.string.nh_duck_save_field_label));

        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_duck_save_title)
                .setMessage(R.string.nh_duck_save_message)
                .setView(body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) ->
                        saveNamed(context, field.getText().toString(), content))
                .show();
    }

    private static void saveNamed(Context context, String rawName, String content) {
        String name = rawName.trim();
        if (name.isEmpty()) {
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_save_empty));
            return;
        }
        if (name.contains("/") || name.contains("\\")) {
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_save_invalid));
            return;
        }
        if (!ensureScriptsDir()) {
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_save_failed,
                    scriptsDir().getAbsolutePath()));
            return;
        }
        File scriptFile = fileFor(name);
        if (scriptFile.exists()) {
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_save_exists));
            return;
        }
        try {
            saveTo(scriptFile, content);
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_saved));
        } catch (IOException e) {
            NhPaths.showMessage(context, context.getString(R.string.nh_duck_save_failed,
                    String.valueOf(e.getMessage())));
        }
    }

    /** Plain write, no dialog; throws so callers can narrate the failure. */
    public static void saveTo(@NonNull File file, @NonNull String content) throws IOException {
        OutputStream stream = new FileOutputStream(file);
        BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(stream));
        try {
            writer.write(content);
        } finally {
            writer.close();
            stream.close();
        }
    }

    /** Reads a whole file as text, one line per \n; throws so callers can narrate. */
    @NonNull
    public static String readFrom(@NonNull File file) throws IOException {
        return readStream(new FileInputStream(file));
    }

    /** Reads via the content resolver (file pickers); throws so callers can narrate. */
    @NonNull
    public static String readFrom(@NonNull Context context, @NonNull Uri uri) throws IOException {
        InputStream stream = context.getContentResolver().openInputStream(uri);
        if (stream == null) throw new IOException("no stream for " + uri);
        return readStream(stream);
    }

    private static String readStream(@NonNull InputStream stream) throws IOException {
        StringBuilder text = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }
        } finally {
            reader.close();
            stream.close();
        }
        return text.toString();
    }
}
