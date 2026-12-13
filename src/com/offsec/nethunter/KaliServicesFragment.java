package com.offsec.nethunter;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SearchView;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.RecyclerViewAdapter.KaliServicesRecyclerViewAdapter;
import com.offsec.nethunter.RecyclerViewData.KaliServicesData;
import com.offsec.nethunter.SQL.KaliServicesSQL;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechListDialogs;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.components.TechStatusRow;
import com.offsec.nethunter.databinding.KaliservicesBinding;
import com.offsec.nethunter.models.KaliServicesModel;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.WatchUi;
import com.offsec.nethunter.viewmodels.KaliServicesViewModel;

import java.util.ArrayList;
import java.util.List;

/**
 * Kali Services screen. Every switch position and status word is set from a
 * ServiceProbe re-check of the service's own check command — never from the
 * start/stop exit code or the switch position (issue #372). CRUD dialogs come
 * from TechListDialogs; the run bar's Recheck action re-probes the whole list.
 */
public class KaliServicesFragment extends Fragment {
    public static final String TAG = "KaliServicesFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String DEFAULT_BACKUP_PATH = "%s/FragmentKaliServices";

    private KaliservicesBinding binding;
    private KaliServicesRecyclerViewAdapter kaliServicesRecyclerViewAdapter;
    private KaliServicesViewModel kaliServicesViewModel;

    public static KaliServicesFragment newInstance(int sectionNumber) {
        KaliServicesFragment fragment = new KaliServicesFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater, final ViewGroup parent, Bundle savedInstanceState) {
        binding = KaliservicesBinding.inflate(inflater, parent, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());

        kaliServicesViewModel = new ViewModelProvider(this).get(KaliServicesViewModel.class);
        kaliServicesViewModel.init(requireContext());
        kaliServicesRecyclerViewAdapter = new KaliServicesRecyclerViewAdapter(requireContext(),
                kaliServicesViewModel.getLiveDataKaliServicesModelList().getValue());
        kaliServicesRecyclerViewAdapter.setListener(new KaliServicesRecyclerViewAdapter.Listener() {
            @Override
            public void onServiceToggle(KaliServicesModel service, boolean start) {
                // KaliServicesData runs the command, then re-probes: the row and
                // the switch follow whatever the system reports.
                KaliServicesData.getInstance().toggleService(service, start);
            }

            @Override
            public void onServiceEdit(KaliServicesModel service) {
                showEditDialog(service);
            }

            @Override
            public void onRunOnChrootStartChanged(KaliServicesModel service, boolean checked) {
                KaliServicesData.getInstance().updateRunOnChrootStart(service, checked,
                        KaliServicesSQL.getInstance(requireContext()));
            }
        });

        RecyclerView recyclerViewServiceTitle = binding.fKaliservicesRecyclerviewServiceTitle;
        recyclerViewServiceTitle.setLayoutManager(new LinearLayoutManager(requireContext(), LinearLayoutManager.VERTICAL, false));
        recyclerViewServiceTitle.setAdapter(kaliServicesRecyclerViewAdapter);
        kaliServicesRecyclerViewAdapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override
            public void onChanged() {
                updateDerivedState();
            }
        });

        kaliServicesViewModel.getLiveDataKaliServicesModelList().observe(getViewLifecycleOwner(),
                kaliServicesModelList -> {
                    if (kaliServicesRecyclerViewAdapter != null) {
                        kaliServicesRecyclerViewAdapter.notifyDataSetChanged();
                    }
                });

        KaliServicesData.getInstance().isProbing().observe(getViewLifecycleOwner(), busy -> {
            if (binding == null || busy == null) return;
            binding.fKaliservicesRunbar.setBusy(busy);
            binding.fKaliservicesRunbar.setRunEnabled(!busy);
        });

        KaliServicesData.getInstance().getLastToggle().observe(getViewLifecycleOwner(), state -> {
            if (binding == null || state == null) return;
            if (state.isRunning()) {
                binding.fKaliservicesStatusAction.setStatus(TechStatus.RUNNING);
            } else if (state instanceof CommandState.Succeeded) {
                binding.fKaliservicesStatusAction.setStatus(TechStatus.ON, getString(R.string.nh_ksvc_action_done));
            } else if (state instanceof CommandState.Failed) {
                CommandResult result = state.result();
                binding.fKaliservicesStatusAction.setStatus(TechStatus.ERROR, getString(R.string.nh_ksvc_action_failed,
                        result == null ? -1 : result.exitCode));
            } else {
                binding.fKaliservicesStatusAction.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ksvc_action_none));
            }
        });

        // The status rows pad themselves 12dp in (TechStatusRow's own
        // contract) on top of the card's 12dp content inset, so the labels
        // and chips sat deeper than the banner prose below them. Zero the
        // rows' own padding so every line in the header card shares one
        // inset; each row's 48dp minimum height keeps the line rhythm.
        flattenStatusRow(binding.fKaliservicesStatusServices);
        flattenStatusRow(binding.fKaliservicesStatusAction);

        binding.fKaliservicesStatusAction.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ksvc_action_none));
        binding.fKaliservicesRunbar.setOnRunListener(() -> KaliServicesData.getInstance().refreshData());
        binding.fKaliservicesRunbar.setSecondaryListener(this::showAddDialog);

        // WearOS optimisation: the description does not fit the round screen
        if (WatchUi.isWatch(requireContext())) {
            binding.fKaliservicesBanner.setVisibility(View.GONE);
        }

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.kaliservices, menu);
                MenuItem searchItem = menu.findItem(R.id.f_kaliservices_action_search);
                SearchView searchView = (SearchView) searchItem.getActionView();
                if (WatchUi.isWatch(requireActivity())) searchItem.setVisible(false);
                if (searchView != null) {
                    searchView.setQueryHint(getString(R.string.nh_ksvc_search_hint));
                    searchView.setOnSearchClickListener(v -> menu.setGroupVisible(R.id.f_kaliservices_menu_group1, false));
                    searchView.setOnCloseListener(() -> {
                        menu.setGroupVisible(R.id.f_kaliservices_menu_group1, true);
                        return false;
                    });
                    searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                        @Override public boolean onQueryTextSubmit(String query) { return false; }
                        @Override public boolean onQueryTextChange(String newText) {
                            if (kaliServicesRecyclerViewAdapter != null) {
                                kaliServicesRecyclerViewAdapter.getFilter().filter(newText);
                            }
                            return false;
                        }
                    });
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.f_kaliservices_menu_deleteItems) {
                    showDeleteDialog();
                    return true;
                } else if (id == R.id.f_kaliservices_menu_moveItem) {
                    showMoveDialog();
                    return true;
                } else if (id == R.id.f_kaliservices_menu_backupRestore) {
                    showBackupRestoreDialog();
                    return true;
                } else if (id == R.id.f_kaliservices_menu_ResetToDefault) {
                    confirmReset();
                    return true;
                } else if (id == R.id.f_kaliservices_menu_help) {
                    showHelpDialog();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        updateDerivedState();
    }

    @Override
    public void onStart() {
        super.onStart();
        KaliServicesData.getInstance().refreshData();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
        kaliServicesRecyclerViewAdapter = null;
    }

    /** Aggregate status row + empty state, both derived from probed row state. */
    private void updateDerivedState() {
        if (binding == null || kaliServicesRecyclerViewAdapter == null) return;

        List<KaliServicesModel> full = KaliServicesData.getInstance().kaliServicesModelListFull;
        if (full == null || full.isEmpty()) {
            binding.fKaliservicesStatusServices.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_ksvc_action_none));
        } else {
            int running = 0;
            int unknown = 0;
            for (KaliServicesModel model : full) {
                TechStatus status = KaliServicesRecyclerViewAdapter.techStatusOf(model);
                if (status == TechStatus.ON) running++;
                else if (status == TechStatus.UNKNOWN) unknown++;
            }
            TechStatus aggregate = running > 0 ? TechStatus.ON
                    : (unknown == full.size() ? TechStatus.UNKNOWN : TechStatus.OFF);
            binding.fKaliservicesStatusServices.setStatus(aggregate,
                    getString(R.string.nh_ksvc_running_count, running, full.size()));
        }

        boolean empty = kaliServicesRecyclerViewAdapter.getItemCount() == 0;
        binding.fKaliservicesEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.fKaliservicesRecyclerviewServiceTitle.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (empty && kaliServicesRecyclerViewAdapter.isFilterActive()) {
            binding.fKaliservicesEmpty.setTitle(getString(R.string.nh_ksvc_empty_search_title));
            binding.fKaliservicesEmpty.setDetail(getString(R.string.nh_ksvc_empty_search_detail));
        } else {
            binding.fKaliservicesEmpty.setTitle(getString(R.string.nh_ksvc_empty_title));
            binding.fKaliservicesEmpty.setDetail(getString(R.string.nh_ksvc_empty_detail));
        }
    }

    // ---- CRUD dialogs (TechListDialogs shells) ------------------------------

    private void showAddDialog() {
        final Context context = getContext();
        if (context == null || binding == null) return;
        List<KaliServicesModel> full = KaliServicesData.getInstance().kaliServicesModelListFull;
        if (full == null) return;
        final String[] serviceNames = serviceNames(full);

        List<TechListDialogs.DialogField> fields = new ArrayList<>();
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_name), getString(R.string.nh_ksvc_field_name_hint)));
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_start), getString(R.string.nh_ksvc_field_start_hint)));
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_stop), getString(R.string.nh_ksvc_field_stop_hint)));
        fields.add(TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_check), getString(R.string.nh_ksvc_field_check_hint)));
        fields.add(TechListDialogs.DialogField.checkbox(getString(R.string.nh_ksvc_field_run_on_chroot_start), false));
        fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ksvc_field_insert_at), insertOptions(serviceNames.length > 0)));
        if (serviceNames.length > 0) {
            fields.add(TechListDialogs.DialogField.spinner(getString(R.string.nh_ksvc_field_relative_to), serviceNames));
        }
        final boolean hasRelativeField = serviceNames.length > 0;

        TechListDialogs.add(context, fields.toArray(new TechListDialogs.DialogField[0]), values -> {
            // name, start, stop, check, runOnChrootStart, insertAt, [relativeTo]
            if (isBlank(values.get(0)) || isBlank(values.get(1)) || isBlank(values.get(2)) || isBlank(values.get(3))) {
                NhPaths.showMessage(context, getString(R.string.nh_ksvc_error_required));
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
            KaliServicesData.getInstance().addData(targetPositionId, dataArrayList, KaliServicesSQL.getInstance(context));
        });
    }

    private void showEditDialog(final KaliServicesModel service) {
        final Context context = getContext();
        if (context == null) return;
        TechListDialogs.DialogField[] fields = {
                TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_name), getString(R.string.nh_ksvc_field_name_hint)),
                TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_start), getString(R.string.nh_ksvc_field_start_hint)),
                TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_stop), getString(R.string.nh_ksvc_field_stop_hint)),
                TechListDialogs.DialogField.text(getString(R.string.nh_ksvc_field_check), getString(R.string.nh_ksvc_field_check_hint)),
                TechListDialogs.DialogField.checkbox(getString(R.string.nh_ksvc_field_run_on_chroot_start), false)
        };
        String[] currentValues = {
                service.getServiceName() == null ? "" : service.getServiceName(),
                service.getCommandforStartService() == null ? "" : service.getCommandforStartService(),
                service.getCommandforStopService() == null ? "" : service.getCommandforStopService(),
                service.getCommandforCheckServiceStatus() == null ? "" : service.getCommandforCheckServiceStatus(),
                "1".equals(service.getRunOnChrootStart()) ? "true" : "false"
        };
        TechListDialogs.edit(context, fields, currentValues, values -> {
            if (isBlank(values.get(0)) || isBlank(values.get(1)) || isBlank(values.get(2)) || isBlank(values.get(3))) {
                NhPaths.showMessage(context, getString(R.string.nh_ksvc_error_required));
                return;
            }
            ArrayList<String> dataArrayList = new ArrayList<>();
            dataArrayList.add(values.get(0));
            dataArrayList.add(values.get(1));
            dataArrayList.add(values.get(2));
            dataArrayList.add(values.get(3));
            dataArrayList.add("true".equals(values.get(4)) ? "1" : "0");
            KaliServicesData.getInstance().editData(service, dataArrayList, KaliServicesSQL.getInstance(context));
        });
    }

    private void showDeleteDialog() {
        final Context context = getContext();
        if (context == null) return;
        List<KaliServicesModel> full = KaliServicesData.getInstance().kaliServicesModelListFull;
        if (full == null || full.isEmpty()) return;
        TechListDialogs.delete(context, serviceNames(full), selectedIndexes -> {
            if (selectedIndexes.isEmpty()) return;
            KaliServicesData.getInstance().deleteData(selectedIndexes, KaliServicesSQL.getInstance(context));
            NhPaths.showMessage(context, getString(R.string.nh_ksvc_deleted, selectedIndexes.size()));
        });
    }

    private void showMoveDialog() {
        final Context context = getContext();
        if (context == null) return;
        List<KaliServicesModel> full = KaliServicesData.getInstance().kaliServicesModelListFull;
        if (full == null || full.size() < 2) return;
        TechListDialogs.move(context, serviceNames(full), (from, to) -> {
            // The dialog reports the item's final index (add(to, remove(from)));
            // the executor takes the legacy pre-removal before/after index.
            int target = from < to ? to + 1 : to;
            KaliServicesData.getInstance().moveData(from, target, KaliServicesSQL.getInstance(context));
        });
    }

    private void showBackupRestoreDialog() {
        final Context context = getContext();
        if (context == null) return;
        String backupPath = String.format(DEFAULT_BACKUP_PATH, NhPaths.APP_SD_SQLBACKUP_PATH);
        TechListDialogs.backupRestore(context, backupPath,
                () -> {
                    String res = KaliServicesData.getInstance().backupData(KaliServicesSQL.getInstance(context), backupPath);
                    if (res == null) {
                        NhPaths.showMessage(context, getString(R.string.nh_ksvc_backup_done, backupPath));
                    } else {
                        showFailureDialog(context, R.string.nh_ksvc_backup_failed_title, res);
                    }
                },
                () -> {
                    String res = KaliServicesData.getInstance().restoreData(KaliServicesSQL.getInstance(context), backupPath);
                    if (res == null) {
                        NhPaths.showMessage(context, getString(R.string.nh_ksvc_restore_done, backupPath));
                    } else {
                        showFailureDialog(context, R.string.nh_ksvc_restore_failed_title, res);
                    }
                });
    }

    private void confirmReset() {
        final Context context = getContext();
        if (context == null) return;
        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ksvc_reset_confirm_title)
                .setMessage(R.string.nh_ksvc_reset_confirm_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.nh_ksvc_reset, (dialog, which) ->
                        KaliServicesData.getInstance().resetData(KaliServicesSQL.getInstance(context)))
                .show();
    }

    private void showHelpDialog() {
        final Context context = getContext();
        if (context == null) return;
        String message = getString(R.string.kaliservices_howto_startservice) + "\n\n"
                + getString(R.string.kaliservices_howto_stopservice) + "\n\n"
                + getString(R.string.kaliservices_howto_checkservice) + "\n\n"
                + getString(R.string.kaliservices_howto_runServiceOnBoot);
        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ksvc_help_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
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

    /** Drops TechStatusRow's built-in inset inside a card, aligning the row
     *  label and chip with the card's other content (see onViewCreated). */
    private static void flattenStatusRow(TechStatusRow row) {
        row.setPadding(0, 0, 0, 0);
    }

    private static String[] serviceNames(List<KaliServicesModel> full) {
        String[] names = new String[full.size()];
        for (int i = 0; i < full.size(); i++) {
            names[i] = full.get(i).getServiceName() == null ? "" : full.get(i).getServiceName();
        }
        return names;
    }

    private String[] insertOptions(boolean hasServices) {
        return hasServices
                ? new String[] { getString(R.string.nh_ksvc_insert_top), getString(R.string.nh_ksvc_insert_bottom),
                        getString(R.string.nh_ksvc_insert_before), getString(R.string.nh_ksvc_insert_after) }
                : new String[] { getString(R.string.nh_ksvc_insert_top), getString(R.string.nh_ksvc_insert_bottom) };
    }

    /** 1-based target position for ADDDATA from the dialog's insert choices. */
    private int insertPositionId(List<String> values, boolean hasRelativeField, List<KaliServicesModel> full) {
        String insertAt = values.get(5);
        String relativeTo = hasRelativeField ? values.get(6) : null;
        if (getString(R.string.nh_ksvc_insert_bottom).equals(insertAt)) {
            return full.size() + 1;
        }
        if (relativeTo != null) {
            int relativeIndex = -1;
            for (int i = 0; i < full.size(); i++) {
                String name = full.get(i).getServiceName() == null ? "" : full.get(i).getServiceName();
                if (name.equals(relativeTo)) { relativeIndex = i; break; }
            }
            if (relativeIndex >= 0) {
                return getString(R.string.nh_ksvc_insert_after).equals(insertAt) ? relativeIndex + 2 : relativeIndex + 1;
            }
        }
        return 1;   // Top
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
