package com.offsec.nethunter;

import android.annotation.SuppressLint;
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
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.offsec.nethunter.bridge.Bridge;

import org.json.JSONObject;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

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

    private NfcAdapter adapter;
    private TextView output;
    private EditText writeInput;
    private TextView externalReaderStatus;
    private NfcOperation currentOp = NfcOperation.IDLE;
    private Handler handler;
    private Runnable timeoutRunnable;
    private Runnable countdownRunnable;
    private long remainingTime;
    private TextView countdown;

    @Override
    public View onCreateView(LayoutInflater i, ViewGroup c, Bundle b) {
        View v = i.inflate(R.layout.nfc_readwrite, c, false);

        output = v.findViewById(R.id.nfcOutput);
        countdown = v.findViewById(R.id.nfcCountdown);
        writeInput = v.findViewById(R.id.writeData);
        externalReaderStatus = v.findViewById(R.id.externalReaderStatus);
        Button read = v.findViewById(R.id.readTag);
        Button write = v.findViewById(R.id.writeTag);
        Button externalScan = v.findViewById(R.id.externalScan);
        Button externalDump = v.findViewById(R.id.externalDump);

        adapter = NfcAdapter.getDefaultAdapter(requireContext());
        handler = new Handler(Looper.getMainLooper());

        /* ================= SMART CAPABILITY HINT ================= */

        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext());

        if (cap.internalAvailable) {
            writeInput.setHint("Onboard NFC -> NDEF text only");
        } else {
            read.setEnabled(false);
            write.setEnabled(false);
            writeInput.setHint("No onboard NFC adapter detected");
        }

        configureExternalControls(cap, externalScan, externalDump);

        read.setOnClickListener(x -> armRead());
        write.setOnClickListener(x -> armWrite());
        externalScan.setOnClickListener(x -> runExternalScan());
        externalDump.setOnClickListener(x -> runExternalDump());

        return v;
    }

    @Override
    public void onDestroyView() {
        clearState();
        super.onDestroyView();
    }

    private void configureExternalControls(
            NfcCapabilityEngine.Capability cap,
            Button externalScan,
            Button externalDump
    ) {
        if (!cap.externalAvailable) {
            externalReaderStatus.setText("No external NFC adapter detected.");
            externalScan.setEnabled(false);
            externalDump.setEnabled(false);
            return;
        }

        externalReaderStatus.setText(cap.describeExternal());

        boolean canScan = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                ? cap.proxmarkInstalled
                : cap.libnfcInstalled;
        boolean canDump = cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3
                ? cap.proxmarkInstalled
                : cap.mfocInstalled;

        externalScan.setEnabled(canScan);
        externalDump.setEnabled(canDump);

        if (!canScan || !canDump) {
            output.setText("External adapter detected. Install NFC tools from the menu if scan/dump buttons are disabled.");
        }
    }

    private void runExternalScan() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);

        if (!cap.externalAvailable) {
            output.setText("No external NFC adapter detected.");
            return;
        }

        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3) {
            if (!cap.proxmarkInstalled) {
                output.setText("proxmark3 is not installed in the Kali chroot.");
                return;
            }
            runKali("proxmark3" + cap.proxmarkDeviceArg() + " -c 'hw status; hf search'");
            return;
        }

        if (!cap.libnfcInstalled) {
            output.setText("nfc-list is not installed in the Kali chroot.");
            return;
        }
        runKali("nfc-list");
    }

    private void runExternalDump() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);

        if (!cap.externalAvailable) {
            output.setText("No external NFC adapter detected.");
            return;
        }

        if (cap.adapter == NfcCapabilityEngine.ExternalAdapter.PROXMARK3) {
            if (!cap.proxmarkInstalled) {
                output.setText("proxmark3 is not installed in the Kali chroot.");
                return;
            }
            runKali("mkdir -p /sdcard/nh_files/NFC; proxmark3" +
                    cap.proxmarkDeviceArg() +
                    " -c 'hf mf autopwn; hf mf dump'");
            return;
        }

        if (!cap.mfocInstalled) {
            output.setText("mfoc is not installed in the Kali chroot.");
            return;
        }
        runKali("mkdir -p /sdcard/nh_files/NFC; mfoc -O /sdcard/nh_files/NFC/mfoc_$(date +%Y%m%d_%H%M%S).mfd");
    }

    private boolean ensureInternalAdapter() {
        if (adapter == null) {
            output.setText("No onboard NFC adapter detected. Use an external adapter workflow instead.");
            return false;
        }
        if (!adapter.isEnabled()) {
            output.setText("Onboard NFC is disabled in Android settings.");
            return false;
        }
        return true;
    }

    private void runKali(String cmd) {
        startActivity(Bridge.createExecuteIntent(
                "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                cmd
        ));
    }

    /* ================= Entry Points ================= */

    public void handleTag(Intent intent) {
        if (currentOp == NfcOperation.IDLE) return;

        if (timeoutRunnable != null) handler.removeCallbacks(timeoutRunnable);
        if (countdownRunnable != null) handler.removeCallbacks(countdownRunnable);
        if (countdown != null) countdown.setText("");

        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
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
        output.setText("📡 Waiting for NFC tag...");
        toast("Tap NFC tag to READ");
        startTimeout();
    }

    private void armWrite() {
        if (!ensureInternalAdapter()) return;
        clearState();
        currentOp = NfcOperation.WRITE_ARMED;
        output.setText("✍ Waiting for NFC tag...");
        toast("Tap NFC tag to WRITE");
        startTimeout();
    }

    /* ================= Timeout ================= */

    private void startTimeout() {
        remainingTime = NFC_TIMEOUT_MS;

        countdownRunnable = new Runnable() {
            @Override
            public void run() {
                if (currentOp == NfcOperation.IDLE) return;

                countdown.setText("⏳ Time left: " + (remainingTime / 1000) + "s");

                remainingTime -= COUNTDOWN_INTERVAL;

                if (remainingTime > 0) {
                    handler.postDelayed(this, COUNTDOWN_INTERVAL);
                }
            }
        };

        timeoutRunnable = () -> {
            countdown.setText("");
            output.setText("⏱ NFC operation timed out");
            toast("NFC operation timed out");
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

        if (countdown != null) countdown.setText("");
        currentOp = NfcOperation.IDLE;
    }

    /* ================= Read ================= */

    @SuppressLint("SetTextI18n")
    private void readTag(Tag tag) {
        handler.post(() -> {
            try {
                StringBuilder info = new StringBuilder();

                /* ================= UID ================= */
                byte[] uidBytes = tag.getId();
                String uid = TagDump.bytes(uidBytes);
                info.append("UID / Serial : ").append(uid).append("\n\n");

                /* ================= TECH LIST ================= */
                info.append("Technologies:\n");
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

                    info.append("ATQA : ")
                            .append(String.format("%02X %02X", atqa[1], atqa[0]))
                            .append("\n");

                    info.append("SAK  : ")
                            .append(String.format("0x%02X", sak))
                            .append("\n\n");

                    nfcA.close();
                }

                /* ================= TAG TYPE ================= */
                if (atqa != null) {
                    info.append("Tag Type : ")
                            .append(inferType2Tag(atqa, sak))
                            .append("\n");
                }

                /* ================= MEMORY INFO ================= */

                boolean memoryShown = false;

                // ---- MIFARE Classic (authoritative) ----
                MifareClassic mfc = MifareClassic.get(tag);
                if (mfc != null) {
                    mfc.connect();

                    info.append("Memory   : ")
                            .append(mfc.getSize())
                            .append(" bytes\n");

                    info.append("Layout   : ")
                            .append(mfc.getSectorCount())
                            .append(" sectors × ")
                            .append(mfc.getBlockCount() / mfc.getSectorCount())
                            .append(" blocks\n");

                    mfc.close();
                    memoryShown = true;
                }

                // ---- Type 2 / heuristic fallback ----
                if (!memoryShown && atqa != null) {
                    info.append("Memory   : ")
                            .append(inferMemory(atqa, sak))
                            .append("\n");
                }

                // ---- NDEF info (what NFC Tools shows) ----
                Ndef ndef = Ndef.get(tag);
                if (ndef != null) {
                    ndef.connect();

                    info.append("\nNDEF Info:\n");
                    info.append("• Writable : ")
                            .append(ndef.isWritable() ? "Yes" : "No")
                            .append("\n");

                    info.append("• Max Size : ")
                            .append(ndef.getMaxSize())
                            .append(" bytes\n");

                    ndef.close();
                }

                /* ================= SAVE DUMP ================= */
                TagDump dump = TagDump.fromTag(tag);
                NfcDumpWriter.save(dump);

                output.setText(
                        "✅ Tag Read Successful\n" +
                                "────────────────────\n\n" +
                                info.toString()
                );

            } catch (Exception e) {
                output.setText("❌ Read failed\n" + e.getMessage());
            }
        });
    }

    /* ================= Write ================= */

    @SuppressLint("SetTextI18n")
    private void writeTag(Tag tag) {
        handler.post(() -> {
            try {
                Ndef ndef = Ndef.get(tag);
                if (ndef == null) {
                    output.setText("❌ Tag not NDEF compatible");
                    return;
                }

                ndef.connect();

                if (!ndef.isWritable()) {
                    output.setText("❌ Tag is read-only");
                    return;
                }

                String text = writeInput.getText().toString().trim();
                if (text.isEmpty()) {
                    output.setText("❌ No data to write");
                    return;
                }

                NdefMessage msg = new NdefMessage(
                        NdefRecord.createTextRecord("en", text)
                );

                if (msg.toByteArray().length > ndef.getMaxSize()) {
                    output.setText("❌ Data exceeds tag capacity");
                    return;
                }
                ndef.writeNdefMessage(msg);
                ndef.close();
                output.setText("✅ Write successful");
            } catch (Exception e) {
                output.setText("❌ Write failed\n" + e.getMessage());
            }
        });
    }

    /* ================= Utils ================= */

    private void toast(String s) {
        Toast.makeText(getContext(), s, Toast.LENGTH_SHORT).show();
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
