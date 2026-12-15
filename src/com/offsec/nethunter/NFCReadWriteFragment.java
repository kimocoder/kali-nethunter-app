package com.offsec.nethunter;

import android.content.Context;
import android.content.Intent;
import android.nfc.NdefMessage;
import android.nfc.NdefRecord;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareClassic;
import android.nfc.tech.Ndef;
import android.nfc.tech.NfcA;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.IntentCompat;
import androidx.fragment.app.Fragment;

import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NfcReadwriteBinding;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/* ========================================================= */
/* Read / Write Fragment                                     */
/* ========================================================= */
public class NFCReadWriteFragment extends Fragment {

    private static final long NFC_TIMEOUT_MS = 15_000;
    private static final int COUNTDOWN_INTERVAL = 1000;

    private enum NfcOperation {
        IDLE,
        READ_ARMED,
        WRITE_ARMED
    }

    /** Capability probes run here (NfcCapabilityEngine reads root off-main). */
    private static final ExecutorService PROBE = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "nfc-rw-probe");
        thread.setDaemon(true);
        return thread;
    });

    private NfcReadwriteBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private NfcAdapter adapter;
    private NfcOperation currentOp = NfcOperation.IDLE;
    private Runnable timeoutRunnable;
    private Runnable countdownRunnable;
    private long remainingTime;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = NfcReadwriteBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        adapter = NfcAdapter.getDefaultAdapter(requireContext());

        binding.nfcRunBar.setOnRunListener(this::armRead);
        binding.nfcRunBar.setSecondaryListener(this::armWrite);
        binding.nfcRunBar.setRunEnabled(false);
        binding.nfcRunBar.getSecondaryButton().setEnabled(false);
        binding.nfcRunBar.setBusy(true);
        binding.nfcRunBar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_nfc_checking));

        binding.nfcEmpty.setDetail(getString(R.string.nh_nfc_rw_empty_detail));
        binding.externalScan.setEnabled(false);
        binding.externalDump.setEnabled(false);
        binding.externalScan.setOnClickListener(x -> runExternalScan());
        binding.externalDump.setOnClickListener(x -> runExternalDump());

        // Follow every fresh probe (Main forces one per view, so a newly plugged
        // reader shows up here too); the sticky value covers the cached case.
        NfcCapabilityEngine.updates().observe(getViewLifecycleOwner(), this::applyCapability);
        if (!NfcCapabilityEngine.hasCached()) refreshCapabilities(false);
    }

    @Override
    public void onDestroyView() {
        clearState();
        binding = null;
        super.onDestroyView();
    }

    /* ================= Capability (off the main thread) ================= */

    private void refreshCapabilities(boolean force) {
        if (binding == null) return;
        Context appContext = requireContext().getApplicationContext();

        PROBE.execute(() -> {
            try {
                NfcCapabilityEngine.Capability cap =
                        NfcCapabilityEngine.get(appContext, force);
                mainThreadPost(() -> applyCapability(cap));
            } catch (Exception ignored) {
                // Fragment went away mid-probe; nothing left to configure.
            }
        });
    }

    /** Posts onto the main handler, dropping the action once the view is gone. */
    private void mainThreadPost(Runnable action) {
        handler.post(() -> {
            if (binding != null) action.run();
        });
    }

    private void applyCapability(NfcCapabilityEngine.Capability cap) {
        // Status rows read real state, never button text.
        if (cap.internalAvailable && cap.internalEnabled) {
            binding.rwRowOnboard.setStatus(TechStatus.ON);
        } else if (cap.internalAvailable) {
            binding.rwRowOnboard.setStatus(TechStatus.OFF);
        } else {
            binding.rwRowOnboard.setStatus(TechStatus.OFF, getString(R.string.nh_nfc_word_absent));
        }
        if (cap.externalAvailable) {
            binding.rwRowExternal.setStatus(TechStatus.ON, cap.adapterLabel(requireContext()));
        } else {
            binding.rwRowExternal.setStatus(TechStatus.OFF);
        }

        // Onboard read/write controls. Capability goes in the layout's helper line:
        // a hint on the inner edit text draws on top of the layout's floating label.
        if (cap.internalAvailable) {
            binding.writeDataLayout.setHelperText(getString(R.string.nh_nfc_rw_hint_internal));
            binding.nfcRunBar.setRunEnabled(true);
            binding.nfcRunBar.getSecondaryButton().setEnabled(true);
        } else {
            binding.writeDataLayout.setHelperText(getString(R.string.nh_nfc_rw_hint_none));
        }

        // External adapter actions
        if (!cap.externalAvailable) {
            binding.externalReaderStatus.setText(R.string.nh_nfc_rw_no_external);
        } else {
            binding.externalReaderStatus.setText(cap.describeExternal(requireContext()));

            boolean canScan = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                    ? cap.proxmarkInstalled
                    : cap.libnfcInstalled;
            boolean canDump = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                    ? cap.proxmarkInstalled
                    : cap.mfocInstalled;

            binding.externalScan.setEnabled(canScan);
            binding.externalDump.setEnabled(canDump);

            if ((!canScan || !canDump) && currentOp == NfcOperation.IDLE) {
                showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_install_hint));
                return;
            }
        }

        if (currentOp == NfcOperation.IDLE) {
            binding.nfcRunBar.setBusy(false);
            binding.nfcRunBar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        }
    }

    /* ================= External adapter actions ================= */

    private void runExternalScan() {
        runWithFreshCapability(cap -> {
            applyCapability(cap);

            if (!cap.externalAvailable) {
                showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_no_external));
                return;
            }

            if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3) {
                if (!cap.proxmarkInstalled) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_pm3_missing));
                    return;
                }
                runKali("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hw status; hf search'");
                return;
            }

            if (!cap.libnfcInstalled) {
                showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_libnfc_missing));
                return;
            }
            runKali("nfc-list");
        });
    }

    private void runExternalDump() {
        runWithFreshCapability(cap -> {
            applyCapability(cap);

            if (!cap.externalAvailable) {
                showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_no_external));
                return;
            }

            if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3) {
                if (!cap.proxmarkInstalled) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_pm3_missing));
                    return;
                }
                runKali("mkdir -p /sdcard/nh_files/NFC; proxmark3" +
                        cap.proxmarkDeviceArg() +
                        " -c 'hf mf autopwn; hf mf dump'");
                return;
            }

            if (!cap.mfocInstalled) {
                showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_mfoc_missing));
                return;
            }
            runKali("mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_$(date +%Y%m%d_%H%M%S).mfd");
        });
    }

    /** Re-probes on the worker thread, then acts on the main thread. */
    private void runWithFreshCapability(CapabilityAction action) {
        if (binding == null) return;
        Context appContext = requireContext().getApplicationContext();

        binding.externalScan.setEnabled(false);
        binding.externalDump.setEnabled(false);
        binding.nfcRunBar.setBusy(true);
        binding.nfcRunBar.setStatusText(R.string.nh_nfc_checking);

        PROBE.execute(() -> {
            try {
                NfcCapabilityEngine.Capability cap =
                        NfcCapabilityEngine.get(appContext, true);
                mainThreadPost(() -> action.run(cap));
            } catch (Exception ignored) {
                // Fragment went away mid-probe.
            }
        });
    }

    private interface CapabilityAction {
        void run(NfcCapabilityEngine.Capability cap);
    }

    private void runKali(String cmd) {
        // The tool keeps its terminal routing (Bridge → kali session); the run
        // bar reflects that it really launched instead of pretending success.
        appendOutput(getString(R.string.nh_nfc_rw_launched));
        binding.nfcRunBar.setBusy(false);
        binding.nfcRunBar.setStatus(TechStatus.RUNNING, getString(R.string.nh_nfc_rw_launched));
        startActivity(Bridge.createExecuteIntent(
                "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                cmd
        ));
    }

    private boolean ensureInternalAdapter() {
        if (adapter == null) {
            showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_no_adapter));
            return false;
        }
        if (!adapter.isEnabled()) {
            showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_adapter_off));
            return false;
        }
        return true;
    }

    /* ================= Entry point from tag dispatch ================= */

    /** True while Read or Write waits for a tag; NFCFragment routes tags by it. */
    public boolean isArmed() {
        return currentOp != NfcOperation.IDLE;
    }

    public void handleTag(Intent intent) {
        if (currentOp == NfcOperation.IDLE) return;

        if (timeoutRunnable != null) handler.removeCallbacks(timeoutRunnable);
        if (countdownRunnable != null) handler.removeCallbacks(countdownRunnable);

        Tag tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag.class);
        if (tag == null) {
            currentOp = NfcOperation.IDLE;
            return;
        }

        if (currentOp == NfcOperation.READ_ARMED)
            readTag(tag);
        else if (currentOp == NfcOperation.WRITE_ARMED)
            writeTag(tag);

        currentOp = NfcOperation.IDLE;
    }

    /* ================= Arm Operations ================= */

    private void armRead() {
        if (!ensureInternalAdapter()) return;
        clearState();
        currentOp = NfcOperation.READ_ARMED;
        appendOutput(getString(R.string.nh_nfc_rw_waiting));
        binding.nfcRunBar.setStatus(TechStatus.RUNNING, getString(R.string.nh_nfc_rw_waiting));
        startTimeout();
    }

    private void armWrite() {
        if (!ensureInternalAdapter()) return;

        String text = binding.writeData.getText().toString().trim();
        if (text.isEmpty()) {
            showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_no_data));
            binding.writeData.requestFocus();
            return;
        }

        clearState();
        currentOp = NfcOperation.WRITE_ARMED;
        appendOutput(getString(R.string.nh_nfc_rw_waiting));
        binding.nfcRunBar.setStatus(TechStatus.RUNNING, getString(R.string.nh_nfc_rw_waiting));
        startTimeout();
    }

    /* ================= Timeout ================= */

    private void startTimeout() {
        remainingTime = NFC_TIMEOUT_MS;

        countdownRunnable = new Runnable() {
            @Override
            public void run() {
                if (binding == null || currentOp == NfcOperation.IDLE) return;

                binding.nfcRunBar.setStatus(TechStatus.RUNNING,
                        getString(R.string.nh_nfc_rw_time_left, remainingTime / 1000));

                remainingTime -= COUNTDOWN_INTERVAL;

                if (remainingTime > 0) {
                    handler.postDelayed(this, COUNTDOWN_INTERVAL);
                }
            }
        };

        timeoutRunnable = () -> {
            if (binding == null) return;
            showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_timeout));
            currentOp = NfcOperation.IDLE;
        };

        handler.post(countdownRunnable);
        handler.postDelayed(timeoutRunnable, NFC_TIMEOUT_MS);
    }

    private void clearState() {
        if (timeoutRunnable != null)
            handler.removeCallbacks(timeoutRunnable);
        if (countdownRunnable != null)
            handler.removeCallbacks(countdownRunnable);

        currentOp = NfcOperation.IDLE;
    }

    /* ================= Console output ================= */

    /** Machine text into the mono console; hides the empty state once fed. */
    private void appendOutput(String text) {
        if (binding == null) return;
        for (String line : text.split("\n")) {
            binding.nfcOutput.appendLine(line);
        }
        binding.nfcEmpty.setVisibility(
                binding.nfcOutput.getLines().isEmpty() ? View.VISIBLE : View.GONE);
    }

    /** Console line plus the run bar's status dot and word. */
    private void showStatus(TechStatus status, String message) {
        if (binding == null) return;
        appendOutput(message);
        binding.nfcRunBar.setBusy(false);
        binding.nfcRunBar.setStatus(status, message);
    }

    /* ================= Read ================= */

    private void readTag(Tag tag) {
        handler.post(() -> {
            if (binding == null) return;
            try {
                StringBuilder info = new StringBuilder();

                /* ================= UID ================= */
                byte[] uidBytes = tag.getId();
                String uid = TagDump.bytes(uidBytes);
                info.append(getString(R.string.nh_nfc_dump_uid)).append(" : ")
                        .append(uid).append("\n\n");

                /* ================= TECH LIST ================= */
                info.append(getString(R.string.nh_nfc_dump_tech)).append(":\n");
                for (String tech : tag.getTechList()) {
                    info.append("• ")
                            .append(tech.replace("android.nfc.tech.", ""))
                            .append("\n");
                }
                info.append("\n");

                /* ================= NFC-A (RF LAYER) ================= */
                byte[] atqa = null;
                short sak = 0;

                NfcA nfcA = NfcA.get(tag);
                if (nfcA != null) {
                    nfcA.connect();
                    atqa = nfcA.getAtqa();
                    sak = nfcA.getSak();

                    info.append(getString(R.string.nh_nfc_dump_atqa)).append(" : ")
                            .append(String.format("%02X %02X", atqa[1], atqa[0]))
                            .append("\n");

                    info.append(getString(R.string.nh_nfc_dump_sak)).append("  : ")
                            .append(String.format("0x%02X", sak))
                            .append("\n\n");

                    nfcA.close();
                }

                /* ================= TAG TYPE ================= */
                if (atqa != null) {
                    info.append(getString(R.string.nh_nfc_dump_type)).append(" : ")
                            .append(inferType2Tag(atqa, sak))
                            .append("\n");
                }

                /* ================= MEMORY INFO ================= */

                boolean memoryShown = false;

                // ---- MIFARE Classic (authoritative) ----
                MifareClassic mfc = MifareClassic.get(tag);
                if (mfc != null) {
                    mfc.connect();

                    info.append(getString(R.string.nh_nfc_dump_memory)).append("  : ")
                            .append(getString(R.string.nh_nfc_dump_bytes_fmt, mfc.getSize()))
                            .append("\n");

                    info.append(getString(R.string.nh_nfc_dump_layout_fmt,
                            mfc.getSectorCount(),
                            mfc.getBlockCount() / mfc.getSectorCount()))
                            .append("\n");

                    mfc.close();
                    memoryShown = true;
                }

                // ---- Type 2 / heuristic fallback ----
                if (!memoryShown && atqa != null) {
                    info.append(getString(R.string.nh_nfc_dump_memory)).append("  : ")
                            .append(inferMemory(atqa, sak))
                            .append("\n");
                }

                // ---- NDEF info (what NFC Tools shows) ----
                Ndef ndef = Ndef.get(tag);
                if (ndef != null) {
                    ndef.connect();

                    info.append("\n").append(getString(R.string.nh_nfc_dump_ndef)).append(":\n");
                    info.append("• ").append(getString(R.string.nh_nfc_dump_writable)).append(" : ")
                            .append(getString(ndef.isWritable() ? R.string.nh_nfc_yes : R.string.nh_nfc_no))
                            .append("\n");

                    info.append("• ").append(getString(R.string.nh_nfc_dump_max_size)).append(" : ")
                            .append(getString(R.string.nh_nfc_dump_bytes_fmt, ndef.getMaxSize()))
                            .append("\n");

                    ndef.close();
                }

                /* ================= SAVE DUMP ================= */
                TagDump dump = TagDump.fromTag(tag);
                NfcDumpWriter.save(dump);

                appendOutput(getString(R.string.nh_nfc_rw_read_ok));
                appendOutput(getString(R.string.nh_nfc_rw_divider));
                appendOutput(info.toString());
                binding.nfcRunBar.setBusy(false);
                binding.nfcRunBar.setStatus(TechStatus.ON, getString(R.string.nh_nfc_rw_read_ok));

            } catch (Exception e) {
                showStatus(TechStatus.ERROR,
                        getString(R.string.nh_nfc_rw_read_failed, String.valueOf(e.getMessage())));
            }
        });
    }

    /* ================= Write ================= */

    private void writeTag(Tag tag) {
        handler.post(() -> {
            if (binding == null) return;
            try {
                Ndef ndef = Ndef.get(tag);
                if (ndef == null) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_not_ndef));
                    return;
                }

                ndef.connect();

                if (!ndef.isWritable()) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_read_only));
                    return;
                }

                String text = binding.writeData.getText().toString().trim();
                if (text.isEmpty()) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_no_data));
                    return;
                }

                NdefMessage msg = new NdefMessage(
                        NdefRecord.createTextRecord("en", text)
                );

                if (msg.toByteArray().length > ndef.getMaxSize()) {
                    showStatus(TechStatus.ERROR, getString(R.string.nh_nfc_rw_too_big));
                    return;
                }
                ndef.writeNdefMessage(msg);
                ndef.close();
                showStatus(TechStatus.ON, getString(R.string.nh_nfc_rw_write_ok));
            } catch (Exception e) {
                showStatus(TechStatus.ERROR,
                        getString(R.string.nh_nfc_rw_write_failed, String.valueOf(e.getMessage())));
            }
        });
    }

    /* ================= Tag Heuristics ================= */

    static String inferType2Tag(byte[] atqa, short sak) {
        int atqaVal = ((atqa[1] & 0xFF) << 8) | (atqa[0] & 0xFF);

        if (sak == 0x00) {
            if (atqaVal == 0x0044) return "MIFARE Ultralight / NTAG21x";
            if (atqaVal == 0x0004) return "MIFARE Ultralight";
        }

        if ((sak & 0x08) != 0) return "MIFARE Classic (Crypto1)";
        if ((sak & 0x20) != 0) return "ISO-DEP (Type 4)";

        return "Unknown ISO14443-A Tag";
    }

    static String inferMemory(byte[] atqa, short sak) {
        int atqaVal = ((atqa[1] & 0xFF) << 8) | (atqa[0] & 0xFF);

        /* ================= TYPE 2 TAGS ================= */
        if (sak == 0x00) {
            switch (atqaVal) {
                case 0x0044:
                    return "NTAG21x family (144–888 bytes)";
                case 0x0004:
                    return "MIFARE Ultralight (64 bytes)";
                default:
                    return "Type 2 (Unknown size)";
            }
        }

        /* ================= MIFARE CLASSIC ================= */
        if ((sak & 0x08) != 0) {
            // MIFARE Classic family
            if ((sak & 0x10) != 0) {
                return "MIFARE Classic 4K (40 sectors)";
            }
            return "MIFARE Classic 1K (16 sectors)";
        }

        /* ================= ISO-DEP ================= */
        if ((sak & 0x20) != 0) {
            return "ISO-DEP (APDU-based, variable size)";
        }

        return "Unknown";
    }

    /* ========================================================= */
    /* Tag Dump Helpers                                          */
    /* ========================================================= */
    static class TagDump {
        String uid;
        String[] techs;
        String source;
        String createdAt;

        static TagDump fromTag(Tag tag) {
            TagDump d = new TagDump();
            d.uid = bytes(tag.getId());
            d.techs = tag.getTechList();
            d.source = "internal";
            d.createdAt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            return d;
        }

        String pretty() {
            return "UID: " + uid + "\n\nTechs:\n" + String.join("\n", techs);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("uid", uid);
                o.put("techs", Arrays.toString(techs));
                o.put("source", source);
                o.put("createdAt", createdAt);
            } catch (Exception ignored) {}
            return o;
        }

        static String bytes(byte[] b) {
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02X", x));
            return sb.toString();
        }
    }

    static class NfcDumpWriter {
        static void save(TagDump d) {
            try {
                File dir = new File(
                        Environment.getExternalStorageDirectory(),
                        "nh_files/NFC");
                dir.mkdirs();
                File f = new File(dir,
                        "tag_" + new SimpleDateFormat("yyyyMMdd_HHmmss")
                                .format(new Date()) + ".json");
                FileWriter w = new FileWriter(f);
                w.write(d.toJson().toString(2));
                w.close();
            } catch (Exception ignored) {}
        }
    }
}
