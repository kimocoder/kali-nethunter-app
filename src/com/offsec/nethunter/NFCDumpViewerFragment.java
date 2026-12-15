package com.offsec.nethunter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.MutableLiveData;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.databinding.NfcDumpViewerBinding;
import com.offsec.nethunter.databinding.NhNfcbDumpDetailBinding;
import com.offsec.nethunter.databinding.NhNfcbDumpItemBinding;
import com.offsec.nethunter.utils.NhPaths;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/* ========================================================= */
/* Dump Viewer Fragment                                 */
/* ========================================================= */
public class NFCDumpViewerFragment extends Fragment {

    private static final int MAX_DUMP_CARDS = 25;

    /** One dump as loaded off the main thread: file + pre-parsed card strings. */
    private static class DumpRow {
        final File file;
        final String title;
        final String meta;
        final String preview;

        DumpRow(File file, String title, String meta, String preview) {
            this.file = file;
            this.title = title;
            this.meta = meta;
            this.preview = preview;
        }
    }

    /** What the list is showing: rows, or an empty/error state with detail. */
    private static class DumpState {
        final List<DumpRow> rows;
        final String summary;
        final boolean error;
        final String errorDetail;

        static DumpState of(List<DumpRow> rows, String summary) {
            return new DumpState(rows, summary, false, null);
        }

        static DumpState failed(String detail) {
            return new DumpState(new ArrayList<>(), "", true, detail);
        }

        private DumpState(List<DumpRow> rows, String summary, boolean error, String errorDetail) {
            this.rows = rows;
            this.summary = summary;
            this.error = error;
            this.errorDetail = errorDetail;
        }
    }

    @Nullable
    private NfcDumpViewerBinding binding;

    private final MutableLiveData<DumpState> dumpsLive = new MutableLiveData<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ExecutorService loader;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loader = Executors.newSingleThreadExecutor();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = NfcDumpViewerBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.dumpEmpty.setIcon(R.drawable.ic_action_nfc);
        binding.dumpEmpty.setRetryListener(this::refresh);
        binding.dumpRefresh.setOnClickListener(x -> refresh());

        dumpsLive.observe(getViewLifecycleOwner(), this::render);
        // Reload on every view: dumps may have been written while we were away.
        refresh();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        if (loader != null) loader.shutdownNow();
        loader = null;
        super.onDestroy();
    }

    /* File reads and JSON parsing happen off the main thread; the LiveData
       carries the rendered state back and survives rotation. */
    private void refresh() {
        final ExecutorService executor = loader;
        if (executor == null) return;
        final Context appContext = requireContext().getApplicationContext();
        executor.execute(() -> dumpsLive.postValue(loadDumpHistory(appContext)));
    }

    private DumpState loadDumpHistory(Context appContext) {
        try {
            File dir = new File(
                    Environment.getExternalStorageDirectory(),
                    "nh_files/NFC"
            );

            if (!dir.exists()) {
                return DumpState.of(new ArrayList<>(),
                        appContext.getString(R.string.nh_nfcb_dv_folder, dir.getAbsolutePath()));
            }

            File[] dumps = dir.listFiles((d, name) -> isDumpFile(name));
            if (dumps == null || dumps.length == 0) {
                return DumpState.of(new ArrayList<>(),
                        appContext.getString(R.string.nh_nfcb_dv_folder, dir.getAbsolutePath()));
            }

            Arrays.sort(dumps, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

            int shown = Math.min(dumps.length, MAX_DUMP_CARDS);
            StringBuilder summary = new StringBuilder(appContext.getResources().getQuantityString(
                    R.plurals.nh_nfcb_dv_count, dumps.length, dumps.length));
            if (shown < dumps.length) {
                summary.append('\n')
                        .append(appContext.getString(R.string.nh_nfcb_dv_showing, shown));
            }
            summary.append("\n\n")
                    .append(appContext.getString(R.string.nh_nfcb_dv_folder, dir.getAbsolutePath()));

            List<DumpRow> rows = new ArrayList<>(shown);
            for (int i = 0; i < shown; i++) {
                rows.add(buildRow(appContext, dumps[i]));
            }
            return DumpState.of(rows, summary.toString());
        } catch (Exception e) {
            return DumpState.failed(safeMessage(e));
        }
    }

    private boolean isDumpFile(String name) {
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".json")
                || lower.endsWith(".mfd")
                || lower.endsWith(".dump")
                || lower.endsWith(".bin")
                || lower.endsWith(".eml")
                || lower.endsWith(".nfc");
    }

    private DumpRow buildRow(Context appContext, File file) {
        String title = buildDumpTitle(appContext, file);
        String meta = formatDumpMeta(file);
        String preview;
        if (file.getName().toLowerCase(Locale.US).endsWith(".json")) {
            try {
                JSONObject json = new JSONObject(readTextPreview(appContext, file, 8192));
                String source = json.optString("source", "internal");
                String techs = json.optString("techs", "");
                preview = appContext.getString(R.string.nh_nfcb_dv_source, source)
                        + "\n" + appContext.getString(R.string.nh_nfcb_dv_techs, trimForCard(appContext, techs));
            } catch (Exception e) {
                preview = trimForCard(appContext, readTextPreview(appContext, file, 512));
            }
        } else {
            preview = appContext.getString(R.string.nh_nfcb_dv_external_preview);
        }
        return new DumpRow(file, title, meta, preview);
    }

    private void render(DumpState state) {
        if (binding == null) return;

        binding.dumpList.removeAllViews();
        binding.dumpSummary.setText(state.summary);

        TechEmptyView empty = binding.dumpEmpty;
        if (state.error) {
            empty.setTone(TechEmptyView.TONE_ERROR);
            empty.setTitle(getString(R.string.nh_nfcb_dv_error_title));
            empty.setDetail(state.errorDetail);
            empty.showRetry(true);
            empty.setVisibility(View.VISIBLE);
            return;
        }
        if (state.rows.isEmpty()) {
            empty.setTone(TechEmptyView.TONE_EMPTY);
            empty.setTitle(getString(R.string.nh_nfcb_dv_empty_title));
            empty.setDetail(getString(R.string.nh_nfcb_dv_empty_detail));
            empty.showRetry(true);
            empty.setVisibility(View.VISIBLE);
            return;
        }
        empty.setVisibility(View.GONE);

        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (DumpRow row : state.rows) {
            /* parent + attachToRoot=false keeps the row's XML margins */
            NhNfcbDumpItemBinding item =
                    NhNfcbDumpItemBinding.inflate(inflater, binding.dumpList, false);
            item.nhNfcbDumpTitle.setText(row.title);
            item.nhNfcbDumpMeta.setText(row.meta);
            item.nhNfcbDumpPreview.setText(row.preview);
            item.nhNfcbDumpCard.setOnClickListener(v -> showDumpDetails(row));
            binding.dumpList.addView(item.getRoot());
        }
    }

    private String buildDumpTitle(Context appContext, File file) {
        String uid = extractUid(appContext, file);
        if (!uid.isEmpty()) {
            return appContext.getString(R.string.nh_nfcb_dv_uid_title, uid);
        }
        return file.getName();
    }

    private String formatDumpMeta(File file) {
        return file.getName()
                + "\n" + formatFileSize(file.length())
                + " • " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date(file.lastModified()));
    }

    private String extractUid(Context appContext, File file) {
        if (!file.getName().toLowerCase(Locale.US).endsWith(".json")) return "";
        try {
            JSONObject json = new JSONObject(readTextPreview(appContext, file, 8192));
            return json.optString("uid", "");
        } catch (Exception ignored) {
            return "";
        }
    }

    /* Content is read off the main thread, then the dialog shows the
       monospace viewer with copy/share actions. */
    private void showDumpDetails(DumpRow row) {
        final ExecutorService executor = loader;
        if (executor == null) return;
        final File file = row.file;
        final String title = row.title;
        final String meta = row.meta;
        final Context appContext = requireContext().getApplicationContext();
        executor.execute(() -> {
            final String content = file.getName().toLowerCase(Locale.US).endsWith(".json")
                    ? readTextPreview(appContext, file, 6000)
                    : appContext.getString(R.string.nh_nfcb_dv_binary_preview);
            main.post(() -> {
                if (binding == null) return;
                NhNfcbDumpDetailBinding detail = NhNfcbDumpDetailBinding.inflate(
                        LayoutInflater.from(requireContext()));
                detail.nhNfcbDumpDetailMeta.setText(meta);
                detail.nhNfcbDumpDetailPath.setText(
                        getString(R.string.nh_nfcb_dv_path, file.getAbsolutePath()));
                detail.nhNfcbDumpDetailContent.setText(content);

                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(title)
                        .setView(detail.getRoot())
                        .setPositiveButton(R.string.nh_nfcb_dv_close, null)
                        .setNeutralButton(R.string.nh_nfcb_dv_copy_path, (d, w) -> copyPath(file))
                        .setNegativeButton(R.string.nh_nfcb_dv_share, (d, w) -> shareDump(file, content))
                        .show();
            });
        });
    }

    private void copyPath(File file) {
        ClipboardManager clipboard =
                (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    getString(R.string.nh_nfcb_dv_clip_label), file.getAbsolutePath()));
            NhPaths.showMessage(requireContext(), getString(R.string.nh_nfcb_dv_path_copied));
        }
    }

    /* Text share: the dump folder sits outside every FileProvider path, so the
       chooser gets name + path + the readable content. */
    private void shareDump(File file, String content) {
        Intent share = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT,
                        getString(R.string.nh_nfcb_dv_share_subject, file.getName()))
                .putExtra(Intent.EXTRA_TEXT, file.getAbsolutePath() + "\n\n" + content);
        startActivity(Intent.createChooser(share, getString(R.string.nh_nfcb_dv_share_chooser)));
    }

    private String readTextPreview(Context appContext, File file, int maxChars) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null && sb.length() < maxChars) {
                sb.append(line).append("\n");
            }
        } catch (Exception e) {
            return appContext.getString(R.string.nh_nfcb_dv_preview_failed, safeMessage(e));
        }

        if (sb.length() > maxChars) {
            return sb.substring(0, maxChars) + "\n...";
        }
        return sb.toString().trim();
    }

    private String trimForCard(Context appContext, String value) {
        if (value == null || value.trim().isEmpty()) {
            return appContext.getString(R.string.nh_nfcb_dv_unknown);
        }
        String normalized = value.replace("\n", " ").trim();
        return normalized.length() > 160 ? normalized.substring(0, 160) + "..." : normalized;
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
