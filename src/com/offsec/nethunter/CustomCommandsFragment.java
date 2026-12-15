package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SearchView;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.RecyclerViewAdapter.CustomCommandsRecyclerViewAdapter;
import com.offsec.nethunter.RecyclerViewData.CustomCommandsData;
import com.offsec.nethunter.SQL.CustomCommandsSQL;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechListDialogs;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CustomcommandsBinding;
import com.offsec.nethunter.models.CustomCommandsModel;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;
import com.offsec.nethunter.viewmodels.CustomCommandsViewModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Custom Commands screen. Rows are Tech cards: label (long press to edit),
 * command in monospace, env/mode/boot badges and a Run button. Interactive
 * commands launch a terminal — the in-app one or the NeoTerm bridge, per the
 * inapp_terminal_enabled pref SettingsFragment writes (the SearchSploit
 * helper reads a stale prefs name and always misses that toggle). Background
 * commands run through RootCommand; the status card and the row follow the
 * real RUNNING/SUCCEEDED/FAILED result, never a blind success.
 */
public class CustomCommandsFragment extends Fragment {
    public static final String TAG = "CustomCommandsFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String DEFAULT_BACKUP_PATH = "%s/FragmentCustomCommands";
    /** The prefs file SettingsFragment writes; reading any other name silently misses the toggle. */
    private static final String PREF_FILE = "com.offsec.nethunter";
    private static final String PREF_INAPP_TERMINAL = "inapp_terminal_enabled";

    private CustomcommandsBinding binding;
    private CustomCommandsRecyclerViewAdapter customCommandsRecyclerViewAdapter;
    private CustomCommandsViewModel customCommandsViewModel;

    public static CustomCommandsFragment newInstance(int sectionNumber) {
        CustomCommandsFragment fragment = new CustomCommandsFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, final ViewGroup parent, Bundle savedInstanceState) {
        binding = CustomcommandsBinding.inflate(inflater, parent, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());

        customCommandsViewModel = new ViewModelProvider(this).get(CustomCommandsViewModel.class);
        customCommandsViewModel.init(requireContext());
        customCommandsRecyclerViewAdapter = new CustomCommandsRecyclerViewAdapter(requireContext(),
                customCommandsViewModel.getLiveDataCustomCommandsModelList().getValue());
        customCommandsRecyclerViewAdapter.setListener(new CustomCommandsRecyclerViewAdapter.Listener() {
            @Override
            public void onRunCommand(CustomCommandsModel model) {
                runCommand(model);
            }

            @Override
            public void onEditCommand(CustomCommandsModel model) {
                showEditDialog(model);
            }
        });

        RecyclerView recyclerView = binding.fCustomcommandsRecyclerview;
        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.VERTICAL, false));
        recyclerView.setAdapter(customCommandsRecyclerViewAdapter);
        customCommandsRecyclerViewAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                updateDerivedState();
            }
        });

        customCommandsViewModel.getLiveDataCustomCommandsModelList().observe(getViewLifecycleOwner(),
                customCommandsModelList -> {
                    if (customCommandsRecyclerViewAdapter != null) {
                        customCommandsRecyclerViewAdapter.notifyDataSetChanged();
                    }
                });

        CustomCommandsData.getInstance().getLastRun().observe(getViewLifecycleOwner(), this::onRunStateChanged);
        binding.fCustomcommandsStatusLastrun.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ccmd_lastrun_none));
        binding.fCustomcommandsRunbar.setOnRunListener(this::showAddDialog);

        // WearOS optimisation: the description does not fit the round screen
        if (WatchUi.isWatch(requireContext())) {
            binding.fCustomcommandsBanner.setVisibility(View.GONE);
        }

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.custom_commands, menu);
                MenuItem searchItem = menu.findItem(R.id.f_customcommands_action_search);
                SearchView searchView = (SearchView) searchItem.getActionView();
                if (WatchUi.isWatch(requireActivity())) searchItem.setVisible(false);
                if (searchView != null) {
                    searchView.setQueryHint(getString(R.string.nh_ccmd_search_hint));
                    searchView.setOnSearchClickListener(v -> menu.setGroupVisible(R.id.f_customcommands_menu_group1, false));
                    searchView.setOnCloseListener(() -> {
                        menu.setGroupVisible(R.id.f_customcommands_menu_group1, true);
                        return false;
                    });
                    searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                        @Override public boolean onQueryTextSubmit(String query) { return false; }
                        @Override public boolean onQueryTextChange(String newText) {
                            if (customCommandsRecyclerViewAdapter != null) {
                                customCommandsRecyclerViewAdapter.getFilter().filter(newText);
                            }
                            return false;
                        }
                    });
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.f_customcommands_menu_deleteItems) {
                    showDeleteDialog();
                    return true;
                } else if (id == R.id.f_customcommands_menu_moveItem) {
                    showMoveDialog();
                    return true;
                } else if (id == R.id.f_customcommands_menu_backupRestore) {
                    showBackupRestoreDialog();
                    return true;
                } else if (id == R.id.f_customcommands_menu_ResetToDefault) {
                    confirmReset();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        updateDerivedState();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        customCommandsRecyclerViewAdapter = null;
    }

    /** Status card + run bar + row state, all from the command's real outcome. */
    private void onRunStateChanged(CustomCommandsData.RunInfo runInfo) {
        if (binding == null) return;
        CommandState state = runInfo == null ? null : runInfo.state;
        boolean running = state != null && state.isRunning();
        binding.fCustomcommandsRunbar.setBusy(running);
        if (state == null) {
            binding.fCustomcommandsStatusLastrun.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ccmd_lastrun_none));
            binding.fCustomcommandsRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ccmd_lastrun_none));
            return;
        }
        if (running) {
            binding.fCustomcommandsStatusLastrun.setStatus(TechStatus.RUNNING, getString(R.string.nh_ccmd_lastrun_running));
            binding.fCustomcommandsRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_ccmd_lastrun_running));
        } else if (state instanceof CommandState.Succeeded) {
            binding.fCustomcommandsStatusLastrun.setStatus(TechStatus.ON, getString(R.string.nh_ccmd_lastrun_success));
            binding.fCustomcommandsRunbar.setStatus(TechStatus.ON, getString(R.string.nh_ccmd_lastrun_success));
        } else {
            CommandResult result = state.result();
            String failed = getString(R.string.nh_ccmd_lastrun_failed, result == null ? -1 : result.exitCode);
            binding.fCustomcommandsStatusLastrun.setStatus(TechStatus.ERROR, failed);
            binding.fCustomcommandsRunbar.setStatus(TechStatus.ERROR, failed);
        }
        if (customCommandsRecyclerViewAdapter != null) {
            customCommandsRecyclerViewAdapter.setRunState(runInfo.model, state);
        }
    }

    /** Empty state, derived from the live list (search-aware). */
    private void updateDerivedState() {
        if (binding == null || customCommandsRecyclerViewAdapter == null) return;
        boolean empty = customCommandsRecyclerViewAdapter.getItemCount() == 0;
        binding.fCustomcommandsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.fCustomcommandsRecyclerview.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty && customCommandsRecyclerViewAdapter.isFilterActive()) {
            binding.fCustomcommandsEmpty.setTitle(getString(R.string.nh_ccmd_empty_search_title));
            binding.fCustomcommandsEmpty.setDetail(getString(R.string.nh_ccmd_empty_search_detail));
        } else {
            binding.fCustomcommandsEmpty.setTitle(getString(R.string.nh_ccmd_empty_title));
            binding.fCustomcommandsEmpty.setDetail(getString(R.string.nh_ccmd_empty_detail));
        }
    }

    // ---- run -----------------------------------------------------------------

    private void runCommand(CustomCommandsModel model) {
        String command = model == null ? null : model.getCommand();
        if (command == null || command.trim().isEmpty()) return;
        if (CustomCommandsData.MODE_INTERACTIVE.equals(model.getExecutionMode())) {
            launchInteractive(model, command);
        } else {
            CustomCommandsData.getInstance().runBackgroundCommand(model, requireContext());
        }
    }

    /**
     * Interactive commands open a terminal. The inapp_terminal_enabled pref
     * decides between the in-app terminal and the NeoTerm bridge; it lives in
     * the com.offsec.nethunter prefs file SettingsFragment writes.
     */
    private void launchInteractive(CustomCommandsModel model, String command) {
        SharedPreferences sp = requireContext().getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE);
        boolean kali = CustomCommandsData.ENV_KALI.equals(model.getRuntimeEnv());
        // The in-app terminal is always a Kali chroot shell; Android-env commands
        // keep going to the android-su bridge so they run on the host.
        if (kali && sp.getBoolean(PREF_INAPP_TERMINAL, false) && runInAppTerminal(command)) return;
        Intent intent = kali
                ? Bridge.createExecuteNHIntent(command)
                : Bridge.createExecuteSuIntent(command);
        startActivity(intent);
    }

    /** In-app terminal with the command pre-typed; false when it cannot be opened. */
    private boolean runInAppTerminal(String command) {
        Activity act = getActivity();
        try {
            if (act instanceof AppCompatActivity) {
                AppCompatActivity app = (AppCompatActivity) act;
                TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, command);
                app.getSupportFragmentManager()
                        .beginTransaction()
                        .replace(R.id.container, tf)
                        .addToBackStack(null)
                        .commitAllowingStateLoss();
                return true;
            }
        } catch (Throwable t) {
            // fall through to the bridge
        }
        return false;
    }

    // ---- CRUD dialogs (TechListDialogs shells) ------------------------------

    private void showAddDialog() {
        final Context context = getContext();
        if (context == null || binding == null) return;
        List<CustomCommandsModel> full = CustomCommandsData.getInstance().customCommandsModelListFull;
        if (full == null) return;
        final String[] labels = commandLabels(full);

        List<TechListDialogs.DialogField> fields = new ArrayList<>();
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ccmd_field_label), getString(R.string.nh_ccmd_field_label_hint)));
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ccmd_field_command), getString(R.string.nh_ccmd_field_command_hint)));
        fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_env), envOptions()));
        fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_mode), modeOptions()));
        fields.add(TechListDialogs.DialogField.checkbox(getString(R.string.nh_ccmd_field_run_on_boot), false));
        fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_insert_at), insertOptions(labels.length > 0)));
        if (labels.length > 0) {
            fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_relative_to), labels));
        }
        final boolean hasRelativeField = labels.length > 0;

        TechListDialogs.add(context, fields.toArray(new TechListDialogs.DialogField[0]), values -> {
            // label, command, env, mode, runOnBoot, insertAt, [relativeTo]
            if (isBlank(values.get(0)) || isBlank(values.get(1))) {
                NhPaths.showMessage(context, getString(R.string.nh_ccmd_error_required));
                showAddDialog();
                return;
            }
            int targetPositionId = insertPositionId(values, hasRelativeField, full);
            ArrayList<String> dataArrayList = new ArrayList<>();
            dataArrayList.add(values.get(0));
            dataArrayList.add(values.get(1));
            dataArrayList.add(values.get(2));
            dataArrayList.add(values.get(3));
            dataArrayList.add("true".equals(values.get(4)) ? "1" : "0");
            CustomCommandsData.getInstance().addData(targetPositionId, dataArrayList, CustomCommandsSQL.getInstance(context));
        });
    }

    private void showEditDialog(final CustomCommandsModel model) {
        final Context context = getContext();
        if (context == null) return;
        TechListDialogs.DialogField[] fields = {
                TechListDialogs.DialogField.text(getString(R.string.nh_ccmd_field_label), getString(R.string.nh_ccmd_field_label_hint)),
                TechListDialogs.DialogField.text(getString(R.string.nh_ccmd_field_command), getString(R.string.nh_ccmd_field_command_hint)),
                TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_env), envOptions()),
                TechListDialogs.DialogField.spinner(getString(R.string.nh_ccmd_field_mode), modeOptions()),
                TechListDialogs.DialogField.checkbox(getString(R.string.nh_ccmd_field_run_on_boot), false)
        };
        // env/mode are raw DB tokens; they must round-trip untranslated
        String[] currentValues = {
                model.getCommandLabel() == null ? "" : model.getCommandLabel(),
                model.getCommand() == null ? "" : model.getCommand(),
                model.getRuntimeEnv() == null ? CustomCommandsData.ENV_ANDROID : model.getRuntimeEnv(),
                model.getExecutionMode() == null ? CustomCommandsData.MODE_INTERACTIVE : model.getExecutionMode(),
                "1".equals(model.getRunOnBoot()) ? "true" : "false"
        };
        TechListDialogs.edit(context, fields, currentValues, values -> {
            if (isBlank(values.get(0)) || isBlank(values.get(1))) {
                NhPaths.showMessage(context, getString(R.string.nh_ccmd_error_required));
                return;
            }
            ArrayList<String> dataArrayList = new ArrayList<>();
            dataArrayList.add(values.get(0));
            dataArrayList.add(values.get(1));
            dataArrayList.add(values.get(2));
            dataArrayList.add(values.get(3));
            dataArrayList.add("true".equals(values.get(4)) ? "1" : "0");
            CustomCommandsData.getInstance().editData(model, dataArrayList, CustomCommandsSQL.getInstance(context));
        });
    }

    private void showDeleteDialog() {
        final Context context = getContext();
        if (context == null) return;
        List<CustomCommandsModel> full = CustomCommandsData.getInstance().customCommandsModelListFull;
        if (full == null || full.isEmpty()) return;
        TechListDialogs.delete(context, commandLabels(full), selectedIndexes -> {
            if (selectedIndexes.isEmpty()) return;
            CustomCommandsData.getInstance().deleteData(selectedIndexes, CustomCommandsSQL.getInstance(context));
            NhPaths.showMessage(context, getString(R.string.nh_ccmd_deleted, selectedIndexes.size()));
        });
    }

    private void showMoveDialog() {
        final Context context = getContext();
        if (context == null) return;
        List<CustomCommandsModel> full = CustomCommandsData.getInstance().customCommandsModelListFull;
        if (full == null || full.size() < 2) return;
        TechListDialogs.move(context, commandLabels(full), (from, to) -> {
            // The dialog reports the item's final index; moveData removes first and then
            // inserts into the shortened list, so the final index is the insertion index.
            int target = to;
            CustomCommandsData.getInstance().moveData(from, target, CustomCommandsSQL.getInstance(context));
        });
    }

    private void showBackupRestoreDialog() {
        final Context context = getContext();
        if (context == null) return;
        String backupPath = String.format(DEFAULT_BACKUP_PATH, NhPaths.APP_SD_SQLBACKUP_PATH);
        TechListDialogs.backupRestore(context, backupPath,
                path -> {
                    String res = CustomCommandsData.getInstance().backupData(CustomCommandsSQL.getInstance(context), path);
                    if (res == null) {
                        NhPaths.showMessage(context, getString(R.string.nh_ccmd_backup_done, path));
                    } else {
                        showFailureDialog(context, R.string.nh_ccmd_backup_failed_title, res);
                    }
                },
                path -> {
                    String res = CustomCommandsData.getInstance().restoreData(CustomCommandsSQL.getInstance(context), path);
                    if (res == null) {
                        NhPaths.showMessage(context, getString(R.string.nh_ccmd_restore_done, path));
                    } else {
                        showFailureDialog(context, R.string.nh_ccmd_restore_failed_title, res);
                    }
                });
    }

    private void confirmReset() {
        final Context context = getContext();
        if (context == null) return;
        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ccmd_reset_confirm_title)
                .setMessage(R.string.nh_ccmd_reset_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.nh_ccmd_reset, (dialog, which) ->
                        CustomCommandsData.getInstance().resetData(CustomCommandsSQL.getInstance(context)))
                .show();
    }

    private void showFailureDialog(Context context, int titleRes, String detail) {
        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(titleRes)
                .setMessage(detail)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    // ---- helpers --------------------------------------------------------------

    private static String[] commandLabels(List<CustomCommandsModel> full) {
        String[] labels = new String[full.size()];
        for (int i = 0; i < full.size(); i++) {
            labels[i] = full.get(i).getCommandLabel() == null ? "" : full.get(i).getCommandLabel();
        }
        return labels;
    }

    /** Raw DB tokens — localizing them would corrupt the RuntimeEnv/ExecutionMode columns. */
    private String[] envOptions() {
        return new String[] { CustomCommandsData.ENV_ANDROID, CustomCommandsData.ENV_KALI };
    }

    private String[] modeOptions() {
        return new String[] { CustomCommandsData.MODE_INTERACTIVE, CustomCommandsData.MODE_BACKGROUND };
    }

    private String[] insertOptions(boolean hasCommands) {
        return hasCommands
                ? new String[] { getString(R.string.nh_ccmd_insert_top), getString(R.string.nh_ccmd_insert_bottom),
                        getString(R.string.nh_ccmd_insert_before), getString(R.string.nh_ccmd_insert_after) }
                : new String[] { getString(R.string.nh_ccmd_insert_top), getString(R.string.nh_ccmd_insert_bottom) };
    }

    /** 1-based target position for ADDDATA from the dialog's insert choices. */
    private int insertPositionId(List<String> values, boolean hasRelativeField, List<CustomCommandsModel> full) {
        String insertAt = values.get(5);
        String relativeTo = hasRelativeField ? values.get(6) : null;
        if (getString(R.string.nh_ccmd_insert_bottom).equals(insertAt)) {
            return full.size() + 1;
        }
        if (relativeTo != null) {
            int relativeIndex = -1;
            for (int i = 0; i < full.size(); i++) {
                String label = full.get(i).getCommandLabel() == null ? "" : full.get(i).getCommandLabel();
                if (label.equals(relativeTo)) { relativeIndex = i; break; }
            }
            if (relativeIndex >= 0) {
                return getString(R.string.nh_ccmd_insert_after).equals(insertAt) ? relativeIndex + 2 : relativeIndex + 1;
            }
        }
        return 1;   // Top
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
