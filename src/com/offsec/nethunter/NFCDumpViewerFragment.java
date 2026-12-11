package com.offsec.nethunter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Environment;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/* ========================================================= */
/* Dump Viewer Fragment                                 */
/* ========================================================= */
public class NFCDumpViewerFragment extends Fragment {

    private static final int MAX_DUMP_CARDS = 25;

    TextView summary;
    LinearLayout dumpList;

    @Override
    public View onCreateView(LayoutInflater i, ViewGroup c, Bundle b) {
        View v = i.inflate(R.layout.nfc_dump_viewer, c, false);
        summary = v.findViewById(R.id.dumpSummary);
        dumpList = v.findViewById(R.id.dumpList);
        Button refresh = v.findViewById(R.id.dumpRefresh);
        refresh.setOnClickListener(x -> loadDumpHistory());
        loadDumpHistory();
        return v;
    }

    private void loadDumpHistory() {
        try {
            File dir = new File(
                    Environment.getExternalStorageDirectory(),
                    "nh_files/NFC"
            );
            if (!dir.exists()) {
                summary.setText("No dumps found.\n\nFolder: " + dir.getAbsolutePath());
                dumpList.removeAllViews();
                return;
            }

            File[] dumps = dir.listFiles((d, name) -> isDumpFile(name));
            if (dumps == null || dumps.length == 0) {
                summary.setText("No dumps found.\n\nFolder: " + dir.getAbsolutePath());
                dumpList.removeAllViews();
                return;
            }

            Arrays.sort(dumps, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

            dumpList.removeAllViews();
            int shown = Math.min(dumps.length, MAX_DUMP_CARDS);
            summary.setText(
                    dumps.length + " dump file" + (dumps.length == 1 ? "" : "s") +
                            " found. Showing " + shown + " most recent.\n\n" +
                            "Folder: " + dir.getAbsolutePath()
            );

            for (int index = 0; index < shown; index++) {
                dumpList.addView(createDumpCard(dumps[index]));
            }
        } catch (Exception e) {
            summary.setText("Failed to load dump history: " + e.getMessage());
            if (dumpList != null) dumpList.removeAllViews();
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

    private View createDumpCard(File file) {
        MaterialCardView card = new MaterialCardView(requireContext());
        card.setRadius(dp(8));
        card.setStrokeWidth(1);
        card.setStrokeColor(Color.parseColor("#555555"));
        card.setUseCompatPadding(true);
        card.setContentPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout body = new LinearLayout(requireContext());
        body.setOrientation(LinearLayout.VERTICAL);

        TextView title = new TextView(requireContext());
        title.setText(buildDumpTitle(file));
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(15);
        body.addView(title);

        TextView meta = new TextView(requireContext());
        meta.setText(formatDumpMeta(file));
        meta.setTextSize(12);
        meta.setTextColor(Color.GRAY);
        body.addView(meta);

        TextView preview = new TextView(requireContext());
        preview.setText(buildDumpPreview(file));
        preview.setTextSize(12);
        preview.setPadding(0, dp(8), 0, 0);
        body.addView(preview);

        card.addView(body);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.setMargins(0, 0, 0, dp(10));
        card.setLayoutParams(lp);
        card.setOnClickListener(v -> showDumpDetails(file));
        return card;
    }

    private String buildDumpTitle(File file) {
        String uid = extractUid(file);
        if (!uid.isEmpty()) {
            return "UID " + uid;
        }
        return file.getName();
    }

    private String formatDumpMeta(File file) {
        return file.getName() +
                "\n" + formatFileSize(file.length()) +
                " • " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date(file.lastModified()));
    }

    private String buildDumpPreview(File file) {
        if (file.getName().toLowerCase(Locale.US).endsWith(".json")) {
            try {
                JSONObject json = new JSONObject(readTextPreview(file, 8192));
                String source = json.optString("source", "internal");
                String techs = json.optString("techs", "");
                return "Source: " + source + "\nTechs: " + trimForCard(techs);
            } catch (Exception ignored) {
                return trimForCard(readTextPreview(file, 512));
            }
        }

        return "External/tool dump\nTap to view path and metadata.";
    }

    private String extractUid(File file) {
        if (!file.getName().toLowerCase(Locale.US).endsWith(".json")) return "";
        try {
            JSONObject json = new JSONObject(readTextPreview(file, 8192));
            return json.optString("uid", "");
        } catch (Exception ignored) {
            return "";
        }
    }

    private void showDumpDetails(File file) {
        String details = formatDumpMeta(file) +
                "\n\nPath:\n" + file.getAbsolutePath() +
                "\n\nPreview:\n" + buildDialogPreview(file);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(buildDumpTitle(file))
                .setMessage(details)
                .setPositiveButton("OK", null)
                .setNeutralButton("Copy Path", (dialog, which) -> copyPath(file))
                .show();
    }

    private String buildDialogPreview(File file) {
        if (file.getName().toLowerCase(Locale.US).endsWith(".json")) {
            return readTextPreview(file, 6000);
        }
        return "Binary or tool-generated dump. Use the path above from Kali or Android storage.";
    }

    private void copyPath(File file) {
        ClipboardManager clipboard =
                (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("NFC dump path", file.getAbsolutePath()));
            Toast.makeText(requireContext(), "Path copied", Toast.LENGTH_SHORT).show();
        }
    }

    private String readTextPreview(File file, int maxChars) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = reader.readLine()) != null && sb.length() < maxChars) {
                sb.append(line).append("\n");
            }
        } catch (Exception e) {
            return "Preview unavailable: " + e.getMessage();
        }

        if (sb.length() > maxChars) {
            return sb.substring(0, maxChars) + "\n...";
        }
        return sb.toString().trim();
    }

    private String trimForCard(String value) {
        if (value == null || value.trim().isEmpty()) return "Unknown";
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

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }
}
