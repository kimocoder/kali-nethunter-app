package com.offsec.nethunter.components;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;
import com.offsec.nethunter.utils.NhPaths;

import java.util.ArrayList;
import java.util.List;

/**
 * Static builders for the CRUD dialogs ~15 screens had cloned (add/edit/delete/
 * move/backup+restore). One MaterialAlertDialogBuilder on the app's
 * DialogStyleCompat theme, one reused field layout (view_tech_dialog_field.xml)
 * with inputs on system_card_button_bg, hairline stroke, sharp corners and
 * Tech.Text.Label labels. Watch builds get the values-watch NhAlertDialog
 * insets automatically.
 *
 * Usage:
 * <pre>
 * TechListDialogs.add(context,
 *     new TechListDialogs.DialogField[] {
 *         DialogField.text(getString(R.string.name), getString(R.string.name_hint)),
 *         DialogField.spinner(getString(R.string.target), targets),
 *         DialogField.checkbox(getString(R.string.background), false) },
 *     values -&gt; save(values.get(0), values.get(1), "true".equals(values.get(2))));
 * </pre>
 */
public final class TechListDialogs {

    private TechListDialogs() {
    }

    /**
     * One input in an add/edit dialog. Build via text()/spinner()/checkbox():
     * text fields report the string as typed, spinner fields the chosen option,
     * checkbox fields "true"/"false".
     */
    public static final class DialogField {
        public final String label;
        public final String hint;
        public final int inputType;      // InputType flags, 0 = plain text
        public final String[] options;   // non-null → dropdown
        public final boolean checkbox;   // true → checkbox row (options ignored)

        private DialogField(String label, String hint, int inputType, String[] options, boolean checkbox) {
            this.label = label;
            this.hint = hint;
            this.inputType = inputType;
            this.options = options;
            this.checkbox = checkbox;
        }

        public static DialogField text(String label, String hint) {
            return new DialogField(label, hint, 0, null, false);
        }

        public static DialogField text(String label, String hint, int inputType) {
            return new DialogField(label, hint, inputType, null, false);
        }

        public static DialogField spinner(String label, String[] options) {
            return new DialogField(label, null, 0, options, false);
        }

        public static DialogField checkbox(String label, boolean checked) {
            return new DialogField(label, null, 0, null, checked);
        }
    }

    /** Values in field order; checkbox rows yield "true"/"false". */
    public interface OnFieldsResult {
        void onResult(List<String> values);
    }

    /** Checked row indexes, ascending. */
    public interface OnIndexesResult {
        void onResult(List<Integer> selectedIndexes);
    }

    /**
     * Move result: the item at fromIndex is re-inserted at toIndex, i.e.
     * list.add(toIndex, list.remove(fromIndex)).
     */
    public interface OnMoveResult {
        void onResult(int fromIndex, int toIndex);
    }

    /** Add dialog: fields empty, OK runs the callback. */
    public static AlertDialog add(Context context, DialogField[] fields, OnFieldsResult onOk) {
        return fieldsDialog(context, context.getString(R.string.nh_ui_dlg_add_title),
                fields, null, onOk);
    }

    /** Edit dialog: fields prefilled from currentValues (same field order). */
    public static AlertDialog edit(Context context, DialogField[] fields, String[] currentValues, OnFieldsResult onOk) {
        return fieldsDialog(context, context.getString(R.string.nh_ui_dlg_edit_title),
                fields, currentValues, onOk);
    }

    /** Delete dialog: checkbox list, confirm gets the checked indexes. */
    public static AlertDialog delete(Context context, CharSequence[] items, OnIndexesResult onConfirm) {
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
        int padSm = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        list.setPadding(pad, padSm, pad, padSm);

        final List<MaterialCheckBox> boxes = new ArrayList<>();
        for (CharSequence item : items) {
            MaterialCheckBox box = new MaterialCheckBox(context);
            box.setText(item);
            box.setMinHeight(context.getResources().getDimensionPixelSize(R.dimen.system_touch_target));
            TextViewCompat.setTextAppearance(box, R.style.Tech_Text_Label);
            box.setButtonTintList(androidx.core.content.ContextCompat
                    .getColorStateList(context, R.color.tech_checkbox_tint));
            list.addView(box);
            boxes.add(box);
        }
        ScrollView scroll = new ScrollView(context);
        scroll.addView(list);

        return new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ui_dlg_delete_title)
                .setMessage(R.string.nh_ui_dlg_delete_message)
                .setView(scroll)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete, (dialog, which) -> {
                    List<Integer> selected = new ArrayList<>();
                    for (int i = 0; i < boxes.size(); i++) {
                        if (boxes.get(i).isChecked()) selected.add(i);
                    }
                    onConfirm.onResult(selected);
                })
                .show();
    }

    /** Move dialog: item dropdown + numbered position dropdown. */
    public static AlertDialog move(Context context, CharSequence[] items, OnMoveResult onConfirm) {
        String[] positions = new String[items.length];
        for (int i = 0; i < items.length; i++) positions[i] = String.valueOf(i + 1);

        LinearLayout body = dialogBody(context);
        LinearLayout rowItem = inflateField(context, body, 0);
        LinearLayout rowPos = inflateField(context, body, 1);
        MaterialAutoCompleteTextView itemField = (MaterialAutoCompleteTextView)
                rowItem.findViewById(R.id.tech_dialog_dropdown);
        MaterialAutoCompleteTextView posField = (MaterialAutoCompleteTextView)
                rowPos.findViewById(R.id.tech_dialog_dropdown);
        bindDropdown(context, rowItem, context.getString(R.string.nh_ui_dlg_move_item), toStrings(items), null, itemField);
        bindDropdown(context, rowPos, context.getString(R.string.nh_ui_dlg_move_position), positions, null, posField);

        // validate before dismissing: same-position moves are a no-op
        AlertDialog dialog = new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ui_dlg_move_title)
                .setView(body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.move, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int from = indexOf(items, itemField.getText().toString());
            int to = -1;
            String posText = posField.getText().toString().trim();
            if (!posText.isEmpty()) {
                try { to = Integer.parseInt(posText) - 1; }
                catch (NumberFormatException typed) { to = -1; }   // free text: keep the dialog open
            }
            if (from < 0 || to < 0) return;
            if (from == to) {
                NhPaths.showMessage(context, context.getString(R.string.nh_ui_dlg_move_same));
                return;
            }
            dialog.dismiss();
            onConfirm.onResult(from, to);
        }));
        dialog.show();
        return dialog;
    }

    /** Backup/restore dialog: shows the current path, two actions. */
    public static AlertDialog backupRestore(Context context, String currentPath, Runnable onBackup, Runnable onRestore) {
        LinearLayout body = dialogBody(context);
        MaterialTextView caption = new MaterialTextView(context);
        TextViewCompat.setTextAppearance(caption, R.style.Tech_Text_Label);
        caption.setText(R.string.nh_ui_dlg_backup_current);
        body.addView(caption);
        MaterialTextView path = new MaterialTextView(context);
        TextViewCompat.setTextAppearance(path, R.style.Tech_Text_Mono);
        path.setText(currentPath);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int gap = context.getResources().getDimensionPixelSize(R.dimen.system_space_xs);
        lp.topMargin = gap;
        path.setLayoutParams(lp);
        body.addView(path);

        return new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ui_dlg_backup_title)
                .setView(body)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.nh_ui_restore, (dialog, which) -> onRestore.run())
                .setPositiveButton(R.string.nh_ui_backup, (dialog, which) -> onBackup.run())
                .show();
    }

    /** Path-taking backup/restore action: gets the path as typed (trimmed). */
    public interface OnPathResult {
        void onResult(String path);
    }

    /**
     * Backup/restore dialog with an editable path field prefilled with
     * defaultPath — the SQL-backed screens let the user pick where the DB copy
     * goes (upstream behavior); both actions get the field's current value.
     */
    public static AlertDialog backupRestore(Context context, String defaultPath,
                                            OnPathResult onBackup, OnPathResult onRestore) {
        LinearLayout body = dialogBody(context);
        LinearLayout row = inflateField(context, body, 0);
        TextInputLayout layout = row.findViewById(R.id.tech_dialog_text_layout);
        TextInputEditText edit = row.findViewById(R.id.tech_dialog_text);
        layout.setVisibility(View.VISIBLE);
        layout.setHint(context.getString(R.string.nh_ui_dlg_backup_path));
        edit.setSingleLine(true);
        edit.setText(defaultPath);

        return new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ui_dlg_backup_title)
                .setView(body)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.nh_ui_restore, (dialog, which) -> onRestore.onResult(pathOf(edit, defaultPath)))
                .setPositiveButton(R.string.nh_ui_backup, (dialog, which) -> onBackup.onResult(pathOf(edit, defaultPath)))
                .show();
    }

    // an emptied field falls back to the default rather than writing to ""
    private static String pathOf(TextInputEditText edit, String defaultPath) {
        String path = edit.getText() == null ? "" : edit.getText().toString().trim();
        return path.isEmpty() ? defaultPath : path;
    }

    // ---- shared plumbing ----------------------------------------------------

    private static AlertDialog fieldsDialog(Context context, String title, DialogField[] fields,
                                            String[] currentValues, OnFieldsResult onOk) {
        LinearLayout body = dialogBody(context);
        List<Object> inputs = new ArrayList<>();
        for (int i = 0; i < fields.length; i++) {
            DialogField field = fields[i];
            LinearLayout row = inflateField(context, body, i);
            String current = currentValues != null && i < currentValues.length ? currentValues[i] : null;
            if (field.checkbox) {
                MaterialCheckBox box = row.findViewById(R.id.tech_dialog_checkbox);
                box.setVisibility(View.VISIBLE);
                box.setText(field.label);
                box.setChecked(current != null ? Boolean.parseBoolean(current) : false);
                inputs.add(box);
            } else if (field.options != null) {
                MaterialAutoCompleteTextView dropdown = row.findViewById(R.id.tech_dialog_dropdown);
                bindDropdown(context, row, field.label, field.options, current, dropdown);
                inputs.add(dropdown);
            } else {
                TextInputEditText edit = row.findViewById(R.id.tech_dialog_text);
                TextInputLayout layout = row.findViewById(R.id.tech_dialog_text_layout);
                layout.setVisibility(View.VISIBLE);
                layout.setHint(field.label);
                // Example text as the layout's placeholder: an edit-text hint would draw
                // over the floating label (both sit in the same spot while empty).
                if (field.hint != null) layout.setPlaceholderText(field.hint);
                if (field.inputType != 0) edit.setInputType(field.inputType);
                if (current != null) edit.setText(current);
                inputs.add(edit);
            }
        }
        return new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(title)
                .setView(body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    List<String> values = new ArrayList<>();
                    for (Object input : inputs) {
                        if (input instanceof TextInputEditText) {
                            values.add(((TextInputEditText) input).getText().toString());
                        } else if (input instanceof MaterialAutoCompleteTextView) {
                            values.add(((MaterialAutoCompleteTextView) input).getText().toString());
                        } else {
                            values.add(String.valueOf(((MaterialCheckBox) input).isChecked()));
                        }
                    }
                    onOk.onResult(values);
                })
                .show();
    }

    private static LinearLayout dialogBody(Context context) {
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = context.getResources().getDimensionPixelSize(R.dimen.system_space_md);
        body.setPadding(pad, context.getResources().getDimensionPixelSize(R.dimen.system_space_sm), pad, 0);
        return body;
    }

    private static LinearLayout inflateField(Context context, LinearLayout body, int index) {
        LinearLayout row = (LinearLayout) LayoutInflater.from(context)
                .inflate(R.layout.view_tech_dialog_field, body, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (index > 0) lp.topMargin = context.getResources().getDimensionPixelSize(R.dimen.system_space_sm);
        row.setLayoutParams(lp);
        body.addView(row);
        return row;
    }

    private static void bindDropdown(Context context, LinearLayout row, String label, String[] options,
                                      String current, MaterialAutoCompleteTextView dropdown) {
        row.findViewById(R.id.tech_dialog_dropdown_layout).setVisibility(View.VISIBLE);
        ((TextInputLayout) row.findViewById(R.id.tech_dialog_dropdown_layout)).setHint(label);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context, android.R.layout.simple_list_item_1, options);
        dropdown.setAdapter(adapter);
        dropdown.setText(current != null && contains(options, current) ? current : options[0], false);
    }

    private static String[] toStrings(CharSequence[] items) {
        String[] out = new String[items.length];
        for (int i = 0; i < items.length; i++) out[i] = items[i].toString();
        return out;
    }

    private static boolean contains(String[] options, String value) {
        for (String o : options) if (o.equals(value)) return true;
        return false;
    }

    private static int indexOf(CharSequence[] items, String value) {
        for (int i = 0; i < items.length; i++) if (items[i].toString().equals(value)) return i;
        return -1;
    }
}
