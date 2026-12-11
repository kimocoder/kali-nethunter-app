package com.offsec.nethunter.components;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.R;
import com.offsec.nethunter.databinding.ComponentGalleryBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.util.Arrays;
import java.util.List;

/**
 * Reference screen for the shared Tech components (issue #415): every
 * component with its variants, wired to real state changes so screens can be
 * checked against it. Reached from the drawer's "Component gallery" item.
 */
public class ComponentGalleryFragment extends Fragment {

    private static final String ARG_SECTION_NUMBER = "section_number";
    public static final String TAG = "ComponentGalleryFragment";

    private ComponentGalleryBinding binding;
    @Nullable
    private Handler demoHandler;
    private int consoleLine = 0;
    private boolean demoRunning = false;

    public ComponentGalleryFragment() {
    }

    public static ComponentGalleryFragment newInstance(int sectionNumber) {
        ComponentGalleryFragment fragment = new ComponentGalleryFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = ComponentGalleryBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        demoHandler = new Handler(Looper.getMainLooper());

        // toggles: a user tap drives the quiet row's silent probe sync
        binding.galleryToggleSsh.setOnCheckedChangeListener((row, checked) ->
                binding.galleryToggleQuiet.setCheckedQuietly(checked));

        // status rows read "real" state via setStatus
        binding.galleryStatusOn.setStatus(TechStatus.ON);
        binding.galleryStatusOff.setStatus(TechStatus.OFF);
        binding.galleryStatusRunning.setStatus(TechStatus.RUNNING);
        binding.galleryStatusError.setStatus(TechStatus.ERROR);
        binding.galleryStatusUnknown.setStatus(TechStatus.UNKNOWN);
        binding.galleryStatusCustom.setStatus(TechStatus.RUNNING,
                getString(R.string.nh_ui_gallery_status_custom));

        // console: sample log lines on a timer
        binding.galleryConsole.setLines(seedLines());
        demoHandler.postDelayed(consoleTicker, 1200L);
        binding.galleryConsoleCopy.setOnClickListener(v ->
                binding.galleryConsole.copyToClipboard(requireContext()));

        // run bar: label follows the demo's real state, never the button text
        binding.galleryRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        binding.galleryRunbar.setOnRunListener(this::onRunTapped);
        binding.galleryRunbar.setSecondaryListener(() -> {
            binding.galleryConsole.clear();
            consoleLine = 0;
            NhPaths.showMessage(requireContext(), getString(R.string.nh_ui_console_cleared));
        });

        // empty + error states
        binding.galleryEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.galleryEmpty.setDetail(getString(R.string.nh_ui_gallery_empty_detail));
        binding.galleryError.setIcon(R.drawable.ic_x);
        binding.galleryError.setRetryListener(() ->
                NhPaths.showMessage(requireContext(), getString(R.string.nh_ui_gallery_retry_tapped)));

        wireDialogs();
    }

    private void onRunTapped() {
        if (binding == null || demoHandler == null) return;
        if (!demoRunning) {
            demoRunning = true;
            binding.galleryRunbar.setRunEnabled(false);
            binding.galleryRunbar.setBusy(true);
            binding.galleryRunbar.setStatusText(R.string.nh_ui_gallery_runbar_busy);
            demoHandler.postDelayed(() -> {
                if (binding == null) return;
                binding.galleryRunbar.setBusy(false);
                binding.galleryRunbar.setStatus(TechStatus.RUNNING,
                        getString(R.string.nh_ui_gallery_runbar_running));
                binding.galleryRunbar.setRunLabel(R.string.nh_ui_gallery_run_stop);
                binding.galleryRunbar.setRunEnabled(true);
            }, 2000L);
        } else {
            demoRunning = false;
            binding.galleryRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
            binding.galleryRunbar.setRunLabel(R.string.nh_ui_gallery_run_start);
        }
    }

    private final Runnable consoleTicker = new Runnable() {
        @Override
        public void run() {
            if (binding == null) return;
            String[] lines = getResources().getStringArray(R.array.nh_ui_gallery_console_lines);
            binding.galleryConsole.appendLine(lines[consoleLine % lines.length]);
            consoleLine++;
            demoHandler.postDelayed(this, 1200L);
        }
    };

    private List<String> seedLines() {
        String[] all = getResources().getStringArray(R.array.nh_ui_gallery_console_lines);
        return Arrays.asList(all).subList(0, 3);
    }

    private void wireDialogs() {
        Context context = requireContext();
        String[] targets = getResources().getStringArray(R.array.nh_ui_gallery_dialog_targets);
        TechListDialogs.DialogField[] fields = new TechListDialogs.DialogField[] {
                TechListDialogs.DialogField.text(
                        getString(R.string.nh_ui_gallery_dialog_field_name),
                        getString(R.string.nh_ui_gallery_dialog_field_name_hint)),
                TechListDialogs.DialogField.spinner(
                        getString(R.string.nh_ui_gallery_dialog_field_target), targets),
                TechListDialogs.DialogField.checkbox(
                        getString(R.string.nh_ui_gallery_dialog_field_background), false) };

        binding.galleryDialogAdd.setOnClickListener(v ->
                TechListDialogs.add(context, fields,
                        values -> binding.galleryConsole.appendLine(
                                getString(R.string.nh_ui_gallery_dialog_added))));

        String[] current = { getString(R.string.nh_ui_gallery_dialog_field_name_hint), targets[1], "false" };
        binding.galleryDialogEdit.setOnClickListener(v ->
                TechListDialogs.edit(context, fields, current,
                        values -> binding.galleryConsole.appendLine(
                                getString(R.string.nh_ui_gallery_dialog_edited))));

        CharSequence[] items = { targets[0], targets[1], targets[2] };
        binding.galleryDialogDelete.setOnClickListener(v ->
                TechListDialogs.delete(context, items,
                        selected -> binding.galleryConsole.appendLine(
                                getString(R.string.nh_ui_gallery_dialog_deleted))));

        binding.galleryDialogMove.setOnClickListener(v ->
                TechListDialogs.move(context, items,
                        (from, to) -> binding.galleryConsole.appendLine(
                                getString(R.string.nh_ui_gallery_dialog_moved))));

        String path = NhPaths.APP_NHFILES_BACKUP_PATH;
        binding.galleryDialogBackup.setOnClickListener(v ->
                TechListDialogs.backupRestore(context, path,
                        () -> binding.galleryConsole.appendLine(getString(R.string.nh_ui_gallery_dialog_backed_up)),
                        () -> binding.galleryConsole.appendLine(getString(R.string.nh_ui_gallery_dialog_restored))));
    }

    @Override
    public void onDestroyView() {
        if (demoHandler != null) {
            demoHandler.removeCallbacksAndMessages(null);
            demoHandler = null;
        }
        binding = null;
        super.onDestroyView();
    }
}
