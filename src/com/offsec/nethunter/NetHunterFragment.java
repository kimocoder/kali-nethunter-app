package com.offsec.nethunter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.RecyclerViewAdapter.NethunterRecyclerViewAdapter;
import com.offsec.nethunter.RecyclerViewData.NethunterData;
import com.offsec.nethunter.SQL.NethunterSQL;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechListDialogs;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechStatusRow;
import com.offsec.nethunter.databinding.NethunterAddBottomsheetBinding;
import com.offsec.nethunter.databinding.NethunterBinding;
import com.offsec.nethunter.databinding.NethunterDeleteBottomsheetBinding;
import com.offsec.nethunter.databinding.NethunterMoveBottomsheetBinding;
import com.offsec.nethunter.models.NethunterModel;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SearchView;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.recyclerview.widget.LinearLayoutManager;

import static com.offsec.nethunter.R.id.f_nethunter_action_search;
import static com.offsec.nethunter.R.id.f_nethunter_action_snowfall;

public class NetHunterFragment extends Fragment {
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String TAG = "NetHunterFragment";
    private static final AtomicBoolean NH_FILES_COPY_SCHEDULED = new AtomicBoolean(false);

    /** DB backup/restore/reset file work; quick, but disk-bound belongs off the main thread. */
    private static final ExecutorService DB_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "nh-home-db");
        thread.setDaemon(true);
        return thread;
    });

    private final android.os.Handler nhHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private NethunterBinding binding;
    private NethunterRecyclerViewAdapter nethunterRecyclerViewAdapter;
    private MenuItem snowfallButton;
    private SharedPreferences sharedpreferences;

    public static NetHunterFragment newInstance(int sectionNumber) {
        NetHunterFragment fragment = new NetHunterFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ensureNhFilesOnSdcard();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = NethunterBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        RootCommand.init(requireContext());

        androidx.core.view.MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new androidx.core.view.MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.nethunter, menu);
                MenuItem searchItem = menu.findItem(R.id.f_nethunter_action_search);

                boolean iswatch = WatchUi.isWatch(requireContext());
                if (iswatch) searchItem.setVisible(false);

                snowfallButton = menu.findItem(R.id.f_nethunter_action_snowfall);
                // the watch layout has no SnowfallView at all, so no toggle there
                if (iswatch) snowfallButton.setVisible(false);
                syncSnowfallMenuItem();

                SearchView searchView = (SearchView) searchItem.getActionView();
                if (searchView != null) {
                    searchView.setOnSearchClickListener(v -> menu.setGroupVisible(R.id.f_nethunter_menu_group1, false));
                    searchView.setOnCloseListener(() -> {
                        menu.setGroupVisible(R.id.f_nethunter_menu_group1, true);
                        return false;
                    });
                    searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                        @Override public boolean onQueryTextSubmit(String query) { return false; }
                        @Override public boolean onQueryTextChange(String newText) {
                            if (nethunterRecyclerViewAdapter != null) {
                                nethunterRecyclerViewAdapter.getFilter().filter(newText);
                            }
                            return false;
                        }
                    });
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == f_nethunter_action_search) return true;
                if (id == f_nethunter_action_snowfall) {
                    trigger_snowfall();
                    return true;
                }
                if (id == R.id.f_nethunter_menu_backupDB || id == R.id.f_nethunter_menu_restoreDB) {
                    showBackupRestoreDialog();
                    return true;
                }
                if (id == R.id.f_nethunter_menu_ResetToDefault) {
                    confirmResetToDefault();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner());

        binding.fNethunterRecyclerview.setLayoutManager(new LinearLayoutManager(getContext()));
        // watch: rows scale/fade around the screen centre like the section menu;
        // top/bottom room lets the first and last block reach the centre
        boolean iswatch = WatchUi.isWatch(requireContext());
        if (iswatch) {
            float dp = getResources().getDisplayMetrics().density;
            binding.fNethunterRecyclerview.setPadding(0, (int) (12 * dp), 0,
                    getResources().getDisplayMetrics().heightPixels / 2 - (int) (40 * dp));
            WatchUi.scaleFromCentre(binding.fNethunterRecyclerview, true);
        }

        List<NethunterModel> initList = NethunterData.getInstance().getNethunterModels(requireContext()).getValue();
        if (initList == null) initList = new ArrayList<>();
        nethunterRecyclerViewAdapter = new NethunterRecyclerViewAdapter(getContext(), initList);
        // Phones render the seeded probe items as rows in the status cards, so
        // they leave the list; on the watch the cards stay hidden and the list
        // keeps every item (pre-existing Wear OS choice).
        nethunterRecyclerViewAdapter.setHideStatusCardItems(!iswatch);
        nethunterRecyclerViewAdapter.setOnItemEditListener(this::showEditItemSheet);
        binding.fNethunterRecyclerview.setAdapter(nethunterRecyclerViewAdapter);

        binding.fNethunterEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.fNethunterEmpty.setTitle(R.string.nh_home_empty_title);
        binding.fNethunterEmpty.setDetail(R.string.nh_home_empty_detail);

        // Observe data changes and notify adapter
        NethunterData.getInstance().getNethunterModels(requireContext()).observe(getViewLifecycleOwner(), list -> {
            if (nethunterRecyclerViewAdapter != null) nethunterRecyclerViewAdapter.refresh();
            renderStatusCards();
            updateEmptyState();
        });
        renderStatusCards();
        updateEmptyState();

        binding.fNethunterRefreshButton.setOnClickListener(v -> NethunterData.getInstance().refreshData());
        binding.fNethunterAddItemButton.setOnClickListener(v -> showAddItemSheet());
        binding.fNethunterDeleteItemButton.setOnClickListener(v -> onDeleteItem());
        binding.fNethunterMoveItemButton.setOnClickListener(v -> onMoveItem());

        sharedpreferences = requireActivity().getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        // WearOS optimisation: keep the home screen a clean list (pre-existing choice)
        sharedpreferences.edit().putBoolean("running_on_wearos", iswatch).apply();
        if (iswatch) {
            binding.fNethunterSystemCard.setVisibility(View.GONE);
            binding.fNethunterInterfacesCard.setVisibility(View.GONE);
            binding.fNethunterStatusCard.setVisibility(View.GONE);
            binding.fNethunterActionbar.setVisibility(View.GONE);
        } else {
            // edge-to-edge: keep the action row above the gesture/nav area
            int basePad = getResources().getDimensionPixelSize(R.dimen.system_space_md);
            ViewCompat.setOnApplyWindowInsetsListener(binding.fNethunterActionbar, (v, insets) -> {
                androidx.core.graphics.Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), basePad + bars.bottom);
                return insets;
            });
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        NethunterData.getInstance().refreshData();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        nethunterRecyclerViewAdapter = null;
        snowfallButton = null;
    }

    /** Empty state per STYLE.md: the list and the empty card never show at once. */
    private void updateEmptyState() {
        if (binding == null || nethunterRecyclerViewAdapter == null) return;
        boolean empty = nethunterRecyclerViewAdapter.getItemCount() == 0;
        binding.fNethunterEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.fNethunterRecyclerview.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    // ---- status cards (seeded probe items rendered as compact rows) -----------

    /**
     * Render the six seeded probe items (NethunterSQL rows 1-6) as rows in the
     * System / Interfaces cards. Values read straight from the full model list,
     * never the (search-filtered) live list, so a filter never blanks a row.
     * Labels are sans, machine strings mono, states go through TechStatusRow
     * pills; the probe's human sentences ("Please enable in USB Arsenal.") keep
     * a sans caption under their row.
     */
    private void renderStatusCards() {
        if (binding == null || WatchUi.isWatch(requireContext())) return;

        renderValueRow(binding.fNethunterRowKernel, binding.fNethunterValueKernel,
                NethunterSQL.TITLE_KERNEL_VERSION);
        renderValueRow(binding.fNethunterRowBusybox, binding.fNethunterValueBusybox,
                NethunterSQL.TITLE_BUSYBOX_VERSION);

        NethunterModel root = findItem(NethunterSQL.TITLE_ROOT_STATUS);
        if (bindStatusRow(binding.fNethunterStatusRoot, root)) {
            String value = firstValueLine(root);
            binding.fNethunterStatusRoot.setStatus(value == null
                    ? TechStatus.UNKNOWN : TechStatus.ON,
                    value == null ? getString(R.string.nh_home_value_pending) : value);
        }

        NethunterModel terminal = findItem(NethunterSQL.TITLE_TERMINAL_STATUS);
        if (bindStatusRow(binding.fNethunterStatusTerminal, terminal)) {
            String value = firstValueLine(terminal);
            if (value == null) {
                binding.fNethunterStatusTerminal.setStatus(TechStatus.UNKNOWN,
                        getString(R.string.nh_home_value_pending));
            } else if (value.toLowerCase(Locale.ROOT).contains("not installed")) {
                // The seed's own English wording - locale-independent by contract.
                binding.fNethunterStatusTerminal.setStatus(TechStatus.ERROR,
                        getString(R.string.nh_home_status_not_installed));
            } else {
                binding.fNethunterStatusTerminal.setStatus(TechStatus.ON,
                        value.toLowerCase(Locale.ROOT).contains("installed")
                                ? getString(R.string.nh_home_status_installed) : value);
            }
        }

        renderInterfaceRow(binding.fNethunterStatusHid, binding.fNethunterHidHint,
                NethunterSQL.TITLE_HID_STATUS);
        renderInterfaceRow(binding.fNethunterStatusCan, binding.fNethunterCanHint,
                NethunterSQL.TITLE_CAN_STATUS);
    }

    /** Label/value row for a machine string: dim dash while probing, long value truncates. */
    private void renderValueRow(LinearLayout row, MaterialTextView value, String title) {
        NethunterModel model = findItem(title);
        if (model == null) {
            row.setVisibility(View.GONE); // user deleted the item: the row goes with it
            return;
        }
        row.setVisibility(View.VISIBLE);
        bindRowLongPress(row, model);
        String line = firstValueLine(model);
        if (line == null) {
            value.setText(R.string.nh_home_value_pending);
            value.setTextColor(ContextCompat.getColor(requireContext(), R.color.system_tab_text));
            value.setOnLongClickListener(null); // a dash is not data to copy
        } else {
            value.setText(line);
            value.setTextColor(ContextCompat.getColor(requireContext(), R.color.md_theme_dark_onSurface));
            value.setOnLongClickListener(v -> {
                copyToClipboard(line);
                return true;
            });
        }
    }

    /**
     * HID/CAN rows: device or interface list = ON pill (machine word); the
     * seed's "not found" echo = ERROR pill plus the prose tail (e.g. "Please
     * enable in USB Arsenal.") as a sans caption below the row.
     */
    private void renderInterfaceRow(TechStatusRow row, MaterialTextView hint, String title) {
        NethunterModel model = findItem(title);
        if (model == null) {
            row.setVisibility(View.GONE);
            hint.setVisibility(View.GONE);
            return;
        }
        row.setVisibility(View.VISIBLE);
        bindRowLongPress(row, model);
        String value = firstValueLine(model);
        if (value == null) {
            row.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_home_value_pending));
            hint.setVisibility(View.GONE);
        } else if (value.toLowerCase(Locale.ROOT).contains("not found")) {
            row.setStatus(TechStatus.ERROR, getString(R.string.nh_home_status_not_found));
            String tail = tailLines(model);
            if (tail.isEmpty()) {
                hint.setVisibility(View.GONE);
            } else {
                hint.setText(tail);
                hint.setVisibility(View.VISIBLE);
            }
        } else {
            row.setStatus(TechStatus.ON, value);
            hint.setVisibility(View.GONE);
        }
    }

    /** Show/hide + edit gesture for a status row; false when the row is hidden. */
    private boolean bindStatusRow(TechStatusRow row, @Nullable NethunterModel model) {
        if (model == null) {
            row.setVisibility(View.GONE);
            return false;
        }
        row.setVisibility(View.VISIBLE);
        bindRowLongPress(row, model);
        return true;
    }

    /** Long-press on a row opens the item's edit sheet - the list title's old gesture. */
    private void bindRowLongPress(View row, NethunterModel model) {
        row.setOnLongClickListener(v -> {
            List<NethunterModel> full = NethunterData.getInstance().nethunterModelListFull;
            int fullIndex = full == null ? -1 : full.indexOf(model);
            if (fullIndex >= 0) showEditItemSheet(fullIndex);
            return true;
        });
    }

    /** Find a model by its (untranslated, DB-seeded) title in the FULL list. */
    @Nullable
    private NethunterModel findItem(String title) {
        List<NethunterModel> full = NethunterData.getInstance().nethunterModelListFull;
        if (full == null) return null;
        for (NethunterModel model : full) {
            if (title.equals(model.getTitle())) return model;
        }
        return null;
    }

    /** First non-blank result line, or null while the probe has nothing to show. */
    @Nullable
    private static String firstValueLine(@Nullable NethunterModel model) {
        if (model == null || model.getResult() == null) return null;
        for (String line : model.getResult()) {
            if (line != null && !line.trim().isEmpty()) return line.trim();
        }
        return null;
    }

    /** The non-blank lines after the first one, joined - the probe's prose tail. */
    private static String tailLines(NethunterModel model) {
        StringBuilder tail = new StringBuilder();
        boolean pastFirst = false;
        for (String line : model.getResult() == null ? new String[0] : model.getResult()) {
            if (line == null || line.trim().isEmpty()) continue;
            if (!pastFirst) {
                pastFirst = true;
                continue;
            }
            if (tail.length() > 0) tail.append('\n');
            tail.append(line.trim());
        }
        return tail.toString();
    }

    /** Long-press copy on a value, mirroring the result lines' gesture. */
    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("text", text));
        NhPaths.showMessage(requireContext(), getString(R.string.nh_home_copied_to_clipboard, text));
    }

    // ---- item CRUD sheets ----------------------------------------------------

    /** Add sheet: fields + insert position relative to an existing item. */
    private void showAddItemSheet() {
        showAddOrEditSheet(-1);
    }

    /** Edit sheet (long press on an item): same fields, position section hidden. */
    private void showEditItemSheet(int fullListPosition) {
        List<NethunterModel> fullList = NethunterData.getInstance().nethunterModelListFull;
        if (fullList == null || fullListPosition < 0 || fullListPosition >= fullList.size()) {
            return; // list changed under us; nothing sane left to edit
        }
        showAddOrEditSheet(fullListPosition);
    }

    /**
     * One sheet for add (position < 0) and edit (position >= 0, index into
     * nethunterModelListFull). The insert-position section only applies to adds.
     */
    private void showAddOrEditSheet(final int editPosition) {
        final boolean isEdit = editPosition >= 0;
        List<NethunterModel> fullList = NethunterData.getInstance().nethunterModelListFull;
        List<NethunterModel> snapshot = (fullList == null) ? new ArrayList<>() : new ArrayList<>(fullList);

        // Build titles for dropdown from snapshot
        ArrayList<String> titles = new ArrayList<>();
        for (NethunterModel model : snapshot) titles.add(model.getTitle());

        NethunterAddBottomsheetBinding sheet = NethunterAddBottomsheetBinding.inflate(LayoutInflater.from(requireContext()));
        sheet.addSheetTitle.setText(isEdit ? R.string.nh_home_edit_sheet_title : R.string.nh_home_add_sheet_title);

        if (isEdit) {
            NethunterModel current = snapshot.get(editPosition);
            sheet.addTitleEt.setText(current.getTitle());
            sheet.addCommandEt.setText(current.getCommand());
            sheet.addDelimiterEt.setText(current.getDelimiter());
            sheet.addRunCheckbox.setChecked("1".equals(current.getRunOnCreate()));
            sheet.addInsertLabel.setVisibility(View.GONE);
            sheet.addTargetTil.setVisibility(View.GONE);
            sheet.addPositionGroup.setVisibility(View.GONE);
        } else {
            ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, titles);
            sheet.addTargetActv.setAdapter(adapter);
            // Defaults
            if (!titles.isEmpty()) sheet.addTargetActv.setText(titles.get(0), false);
            sheet.addPositionGroup.check(R.id.add_after);
        }

        // The three field explanations the legacy edit dialog buried behind FABs
        sheet.addHowtoBtn.setOnClickListener(x -> {
            new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_home_howto_title)
                    .setMessage(getString(R.string.nethunter_howtouse_cmd) + "\n\n"
                            + getString(R.string.nethunter_howtouse_delimiter) + "\n\n"
                            + getString(R.string.nethunter_howtouse_runoncreate))
                    .setNegativeButton(R.string.nh_home_close, null)
                    .show();
        });

        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(sheet.getRoot());

        sheet.addCancelBtn.setOnClickListener(x -> dialog.dismiss());
        sheet.addSaveBtn.setOnClickListener(x -> {
            // Clear previous errors
            sheet.addTitleTil.setError(null);
            sheet.addCommandTil.setError(null);
            sheet.addDelimiterTil.setError(null);

            String titleString = sheet.addTitleEt.getText() == null ? "" : sheet.addTitleEt.getText().toString().trim();
            String commandString = sheet.addCommandEt.getText() == null ? "" : sheet.addCommandEt.getText().toString().trim();
            String delimiterString = sheet.addDelimiterEt.getText() == null ? "" : sheet.addDelimiterEt.getText().toString().trim();
            String runOnCreateString = sheet.addRunCheckbox.isChecked() ? "1" : "0";

            boolean hasError = false;
            String required = getString(R.string.nh_home_field_required);
            if (titleString.isEmpty()) { sheet.addTitleTil.setError(required); hasError = true; }
            if (commandString.isEmpty()) { sheet.addCommandTil.setError(required); hasError = true; }
            if (delimiterString.isEmpty()) { sheet.addDelimiterTil.setError(required); hasError = true; }
            if (hasError) return;

            ArrayList<String> dataArrayList = new ArrayList<>();
            dataArrayList.add(titleString);
            dataArrayList.add(commandString);
            dataArrayList.add(delimiterString);
            dataArrayList.add(runOnCreateString);

            if (isEdit) {
                NethunterData.getInstance().editData(editPosition, dataArrayList, NethunterSQL.getInstance(requireContext()));
            } else {
                // Use current data size at click time to avoid captured non-final variable
                List<NethunterModel> current = NethunterData.getInstance().nethunterModelListFull;
                int size = (current == null) ? 0 : current.size();

                String tgtTitle = String.valueOf(sheet.addTargetActv.getText());
                int targetItemIndex = titles.indexOf(tgtTitle); // -1 if not found in snapshot

                boolean placeBefore = sheet.addPositionGroup.getCheckedButtonId() == R.id.add_before;

                int targetPositionId; // 1-based for DB
                if (size == 0) {
                    targetPositionId = 1; // first insert
                } else {
                    if (targetItemIndex < 0) {
                        NhPaths.showMessage(requireContext(), getString(R.string.nh_home_select_target));
                        return;
                    }
                    // 0-based
                    targetPositionId = targetItemIndex + 1 + (placeBefore ? 0 : 1);
                    if (targetPositionId < 1) targetPositionId = 1;
                    if (targetPositionId > size + 1) targetPositionId = size + 1;
                }

                NethunterData.getInstance().addData(targetPositionId, dataArrayList, NethunterSQL.getInstance(requireContext()));
            }
            dialog.dismiss();
        });

        dialog.show();
    }

    private void onMoveItem() {
        List<NethunterModel> fullList = NethunterData.getInstance().nethunterModelListFull;
        if (fullList == null || fullList.isEmpty()) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_home_nothing_to_move));
            return;
        }

        // Build titles for dropdowns
        ArrayList<String> titles = new ArrayList<>();
        for (NethunterModel model : fullList) titles.add(model.getTitle());

        NethunterMoveBottomsheetBinding sheet = NethunterMoveBottomsheetBinding.inflate(LayoutInflater.from(requireContext()));

        // Setup dropdown adapters
        ArrayAdapter<String> adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, titles);
        sheet.moveSourceActv.setAdapter(adapter);
        sheet.moveTargetActv.setAdapter(adapter);

        // Sensible defaults: source first item, target second (or first if only one)
        int defaultSource = 0;
        int defaultTarget = Math.min(1, titles.size() - 1);
        if (!titles.isEmpty()) sheet.moveSourceActv.setText(titles.get(defaultSource), false);
        if (!titles.isEmpty()) sheet.moveTargetActv.setText(titles.get(defaultTarget), false);

        // Default to After for a more natural append-like move
        sheet.movePositionGroup.check(R.id.move_after);

        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(sheet.getRoot());

        sheet.moveCancelBtn.setOnClickListener(x -> dialog.dismiss());
        sheet.moveConfirmBtn.setOnClickListener(x -> {
            String srcTitle = String.valueOf(sheet.moveSourceActv.getText());
            String tgtTitle = String.valueOf(sheet.moveTargetActv.getText());

            if (srcTitle.isEmpty()) { sheet.moveSourceActv.setError(getString(R.string.nh_home_select_item)); return; }
            if (tgtTitle.isEmpty()) { sheet.moveTargetActv.setError(getString(R.string.nh_home_select_target_item)); return; }

            int originalIndex = adapter.getPosition(srcTitle);
            int targetItemIndex = adapter.getPosition(tgtTitle);
            if (originalIndex < 0 || targetItemIndex < 0) {
                NhPaths.showMessage(requireContext(), getString(R.string.nh_home_invalid_selection));
                return;
            }

            boolean placeBefore = sheet.movePositionGroup.getCheckedButtonId() == R.id.move_before;
            int targetIndex = targetItemIndex + (placeBefore ? 0 : 1);

            // Clamp to [0, size]
            int size = fullList.size();
            if (targetIndex < 0) targetIndex = 0;
            if (targetIndex > size) targetIndex = size;

            // No-op checks: moving an item before itself or after just itself yields same order
            if (originalIndex == targetItemIndex && (placeBefore || originalIndex + 1 == targetIndex)) {
                NhPaths.showMessage(requireContext(), getString(R.string.nh_home_no_change));
                dialog.dismiss();
                return;
            }

            NethunterData.getInstance().moveData(originalIndex, targetIndex, NethunterSQL.getInstance(requireContext()));
            dialog.dismiss();
        });

        dialog.show();
    }

    private void onDeleteItem() {
        List<NethunterModel> fullList = NethunterData.getInstance().nethunterModelListFull;
        if (fullList == null || fullList.isEmpty()) {
            NhPaths.showMessage(requireContext(), getString(R.string.nh_home_nothing_to_delete));
            return;
        }

        NethunterDeleteBottomsheetBinding sheet = NethunterDeleteBottomsheetBinding.inflate(LayoutInflater.from(requireContext()));
        LinearLayout container = sheet.deleteListContainer;

        // Add a checkbox per item
        int touchTarget = getResources().getDimensionPixelSize(R.dimen.system_touch_target);
        for (int i = 0; i < fullList.size(); i++) {
            MaterialCheckBox cb = new MaterialCheckBox(requireContext());
            cb.setText(fullList.get(i).getTitle());
            cb.setChecked(false);
            cb.setTag(i); // store 0-based position index
            cb.setMinHeight(touchTarget);
            TextViewCompat.setTextAppearance(cb, R.style.Tech_Text_Label);
            cb.setButtonTintList(ContextCompat.getColorStateList(requireContext(), R.color.tech_checkbox_tint));
            container.addView(cb);
        }

        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        dialog.setContentView(sheet.getRoot());

        sheet.deleteCancelBtn.setOnClickListener(x -> dialog.dismiss());
        sheet.deleteConfirmBtn.setOnClickListener(x -> {
            ArrayList<Integer> selectedPositionsIndex = new ArrayList<>();
            ArrayList<Integer> selectedTargetIds = new ArrayList<>();

            final int childCount = container.getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = container.getChildAt(i);
                if (child instanceof MaterialCheckBox) {
                    MaterialCheckBox cb = (MaterialCheckBox) child;
                    if (cb.isChecked()) {
                        Object tag = cb.getTag();
                        if (tag instanceof Integer) {
                            int pos = (Integer) tag; // 0-based adapter/index
                            selectedPositionsIndex.add(pos);
                            selectedTargetIds.add(pos + 1); // DB id is 1-based
                        }
                    }
                }
            }

            if (selectedPositionsIndex.isEmpty()) {
                NhPaths.showMessage(requireContext(), getString(R.string.nh_home_select_one));
                return;
            }

            NethunterData.getInstance().deleteData(selectedPositionsIndex, selectedTargetIds, NethunterSQL.getInstance(requireContext()));
            dialog.dismiss();
        });

        dialog.show();
    }

    // ---- database backup / restore / reset (menu) ----------------------------

    /** Backup and restore share one dialog (TechListDialogs) over a fixed path. */
    private void showBackupRestoreDialog() {
        final String backupPath = NhPaths.APP_SD_SQLBACKUP_PATH + "/NethunterFragment.db";
        final String doneBackup = getString(R.string.nh_home_backup_done, backupPath);
        final String doneRestore = getString(R.string.nh_home_restore_done, backupPath);
        final NethunterSQL sql = NethunterSQL.getInstance(requireContext());
        final Context appContext = requireContext().getApplicationContext();

        TechListDialogs.backupRestore(requireContext(), backupPath,
                () -> runDbIo(appContext, doneBackup, R.string.nh_home_backup_failed, () -> {
                    new File(NhPaths.APP_SD_SQLBACKUP_PATH).mkdirs();
                    return NethunterData.getInstance().backupData(sql, backupPath);
                }),
                () -> runDbIo(appContext, doneRestore, R.string.nh_home_restore_failed, () ->
                        NethunterData.getInstance().restoreData(sql, backupPath)));
    }

    /** Reset wipes every custom item: confirm before the DB tables are rebuilt. */
    private void confirmResetToDefault() {
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_home_reset_confirm_title)
                .setMessage(R.string.nh_home_reset_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.nh_home_reset_action, (dialog, which) -> {
                    final NethunterSQL sql = NethunterSQL.getInstance(requireContext());
                    final Context appContext = requireContext().getApplicationContext();
                    DB_EXECUTOR.execute(() -> {
                        try {
                            NethunterData.getInstance().resetData(sql);
                        } catch (Exception e) {
                            Log.e(TAG, "resetData failed", e);
                            return;
                        }
                        nhHandler.post(() -> NhPaths.showMessage(appContext,
                                appContext.getString(R.string.nh_home_reset_done)));
                    });
                })
                .show();
    }

    /**
     * DB file copies off the main thread; null return means success, anything
     * else is the failure detail from the SQL layer.
     */
    private void runDbIo(Context appContext, String successText, int failRes, Callable<String> work) {
        DB_EXECUTOR.execute(() -> {
            String error = null;
            try {
                error = work.call();
            } catch (Exception e) {
                Log.e(TAG, "database io failed", e);
                error = String.valueOf(e);
            }
            final String message = error == null
                    ? successText
                    : appContext.getString(failRes) + "\n" + error;
            nhHandler.post(() -> NhPaths.showMessage(appContext, message));
        });
    }

    // ---- nh_files sync to SD card ---------------------------------------------

    private void ensureNhFilesOnSdcard() {
        if (!NH_FILES_COPY_SCHEDULED.compareAndSet(false, true)) {
            Log.d(TAG, "nh_files copy already scheduled; skipping.");
            return;
        }
        // captured while attached: the delayed runnable may outlive this view
        final Context appContext = requireContext().getApplicationContext();
        final boolean iswatch = WatchUi.isWatch(requireContext());
        if (nhFilesExists()) {
            Log.i(TAG, "nh_files exists on SD; will perform a safe sync to ensure content is present.");
        } else {
            Log.i(TAG, "nh_files not found on SD; will create and sync.");
        }
        Log.i(TAG, "Deferring nh_files sync by 10s to wait for storage permission.");
        nhHandler.postDelayed(() -> {
            if (!isStoragePermissionGranted(appContext, iswatch)) {
                Log.w(TAG, "Storage permission not granted after delay; skipping nh_files sync.");
                NH_FILES_COPY_SCHEDULED.set(false);
                return;
            }
            try {
                // Always perform a safe sync; it only adds missing/newer files
                syncNhFilesToSdcard(appContext);
            } catch (Exception e) {
                Log.e(TAG, "Exception while syncing nh_files: ", e);
                NH_FILES_COPY_SCHEDULED.set(false);
            }
        }, 10_000);
    }

    private boolean nhFilesExists() {
        File nhFilesDir = new File(android.os.Environment.getExternalStorageDirectory().getPath() + "/nh_files");
        return nhFilesDir.exists() && nhFilesDir.isDirectory();
    }

    private boolean isStoragePermissionGranted(Context ctx, boolean iswatch) {
        if (iswatch && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                    ctx, android.Manifest.permission.READ_MEDIA_IMAGES
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    || android.os.Environment.isExternalStorageManager();
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            return android.os.Environment.isExternalStorageManager();
        } else {
            if (ctx == null) return false;
            return ContextCompat.checkSelfPermission(
                    ctx, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
    }

    /**
     * Safely mirror internal nh_files to /sdcard/nh_files without overwriting
     * user changes. The root copy runs on the command runner's worker thread —
     * the legacy version blocked the main looper with su + busybox cp on every
     * app start. Fire-and-forget: the observer only exists to log and release
     * the schedule flag.
     */
    private void syncNhFilesToSdcard(final Context appContext) {
        RootCommand.init(appContext);
        final String src = NhPaths.APP_NHFILES_PATH;
        final String dst = NhPaths.SD_PATH + "/nh_files";

        String bb = NhPaths.BUSYBOX != null ? NhPaths.BUSYBOX.trim() : "";
        final String copyCmd;
        if (!bb.isEmpty()) {
            copyCmd = bb + " cp -au '" + src + "/.' '" + dst + "/'";
        } else {
            // Fallback: do not overwrite existing files
            copyCmd = "sh -c 'cp -rn " + src + "/. " + dst + "/'";
        }

        final LiveData<CommandState> run = RootCommand.run("mkdir -p '" + dst + "'", copyCmd);
        final Observer<CommandState> release = new Observer<CommandState>() {
            @Override
            public void onChanged(CommandState state) {
                if (state == null || state.isRunning()) return;
                run.removeObserver(this);
                NH_FILES_COPY_SCHEDULED.set(false);
                CommandResult result = state.result();
                if (result != null && result.isSuccess()) {
                    Log.i(TAG, "nh_files present on /sdcard and synced.");
                } else {
                    Log.e(TAG, "nh_files sync failed: "
                            + (result == null ? "no result" : result.describeFailure()));
                }
            }
        };
        run.observeForever(release);
    }

    // ---- snowfall (X5) --------------------------------------------------------

    /** Snowfall lives on the drawer host's window; outside it there is nothing to drive. */
    private AppNavHomeActivity snowfallHost() {
        return requireActivity() instanceof AppNavHomeActivity
                ? (AppNavHomeActivity) requireActivity() : null;
    }

    private void trigger_snowfall() {
        AppNavHomeActivity activity = snowfallHost();
        if (activity == null) return;
        if (activity.isReducedMotionActive()) {
            // animator scale 0: the snow stays parked, pref untouched (HO HO HO
            // resumes on its own once animations are allowed again)
            syncSnowfallMenuItem();
            android.widget.Toast.makeText(activity, R.string.nh_x5_snowfall_reduced_motion_toast, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        activity.setSnowfallPref(!activity.isSnowfallPrefOn());
        boolean on = activity.applySnowfall();
        syncSnowfallMenuItem();
        android.widget.Toast.makeText(activity, on ? R.string.nh_x5_snowfall_on_toast : R.string.nh_x5_snowfall_off_toast, android.widget.Toast.LENGTH_SHORT).show();
    }

    /** Keep the menu item saying what the window actually shows, not just the pref. */
    private void syncSnowfallMenuItem() {
        if (snowfallButton == null) return;
        AppNavHomeActivity activity = snowfallHost();
        if (activity == null) return;
        boolean on = activity.isSnowfallWanted();
        snowfallButton.setChecked(on);
        snowfallButton.setIcon(on ? R.drawable.snowflake_trigger : R.drawable.snowflake_trigger_bw);
        snowfallButton.setTitle(activity.isReducedMotionActive()
                ? R.string.nh_x5_snowfall_reduced_motion
                : R.string.nh_x5_snowfall);
    }
}
