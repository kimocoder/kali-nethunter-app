package com.offsec.nethunter;

import android.content.Intent;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.nfc.tech.MifareClassic;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

/* ========================================================= */
/* Block Editor Fragment                                     */
/* ========================================================= */
public class NFCBlockEditorFragment extends Fragment {

    Spinner keyTypeSpin, sectorSpin, blockSpin;
    EditText keyInput, blockData;
    TextView blockMeta, result;
    CheckBox allowTrailerWrite;
    Button authBtn, readBtn, writeBtn;

    MifareClassic mfc;
    int authenticatedSector = -1;
    String authenticatedKeyType = "";

    private static final String KEY_AUTO = "Auto key A/B";
    private static final String KEY_A = "Key A";
    private static final String KEY_B = "Key B";

    @Override
    public View onCreateView(LayoutInflater i, ViewGroup c, Bundle b) {
        View v = i.inflate(R.layout.nfc_block_editor, c, false);

        keyTypeSpin = v.findViewById(R.id.keyTypeSpin);
        sectorSpin = v.findViewById(R.id.sectorSpin);
        blockSpin = v.findViewById(R.id.blockSpin);
        keyInput = v.findViewById(R.id.keyInput);
        blockData = v.findViewById(R.id.blockData);
        blockMeta = v.findViewById(R.id.blockMeta);
        result = v.findViewById(R.id.blockResult);
        allowTrailerWrite = v.findViewById(R.id.allowTrailerWrite);

        authBtn = v.findViewById(R.id.authBtn);
        readBtn = v.findViewById(R.id.readBtn);
        writeBtn = v.findViewById(R.id.writeBtn);

        authBtn.setOnClickListener(x -> authenticate());
        readBtn.setOnClickListener(x -> readBlock());
        writeBtn.setOnClickListener(x -> writeBlock());

        initSpinners();
        keyInput.setText(bytesToHex(MifareClassic.KEY_DEFAULT));
        setOperationButtonsEnabled(false);

        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext());

        if (!cap.internalAvailable) {
            result.setText("No onboard NFC adapter detected. Use external scan/dump actions from the Read / Write tab.");
        } else if (!cap.internalEnabled) {
            result.setText("Onboard NFC is disabled. Enable NFC, then tap a MIFARE Classic tag.");
        } else {
            result.setText("Tap a MIFARE Classic tag to enable sector operations.");
        }

        return v;
    }

    private void initSpinners() {
        String[] keyTypes = {KEY_AUTO, KEY_A, KEY_B};
        keyTypeSpin.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, keyTypes));

        populateSectors(16);
        sectorSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                clearAuthentication();
                populateBlocksForSelectedSector();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        blockSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateBlockMeta();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        keyTypeSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                clearAuthentication();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        populateBlocksForSelectedSector();
    }

    private void populateSectors(int count) {
        Integer[] sectors = new Integer[count];
        for (int i = 0; i < count; i++) sectors[i] = i;
        sectorSpin.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, sectors));
    }

    private void populateBlocksForSelectedSector() {
        int sector = getSelectedSector();
        int blockCount = mfc != null ? mfc.getBlockCountInSector(sector) : (sector >= 32 ? 16 : 4);
        Integer[] blocks = new Integer[blockCount];
        for (int i = 0; i < blockCount; i++) blocks[i] = i;
        blockSpin.setAdapter(new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_dropdown_item, blocks));
        updateBlockMeta();
    }

    private int getSelectedSector() {
        Object selected = sectorSpin.getSelectedItem();
        return selected instanceof Integer ? (Integer) selected : 0;
    }

    private int getSelectedBlockOffset() {
        Object selected = blockSpin.getSelectedItem();
        return selected instanceof Integer ? (Integer) selected : 0;
    }

    private boolean ensureTagConnected() {
        if (mfc == null || !mfc.isConnected()) {
            result.setText("Tap a MIFARE Classic tag first.");
            return false;
        }
        return true;
    }

    private int getAbsoluteBlock() {
        return mfc.sectorToBlock(getSelectedSector()) + getSelectedBlockOffset();
    }

    private boolean isSelectedTrailerBlock() {
        if (mfc == null) return getSelectedBlockOffset() == 3;
        return getSelectedBlockOffset() == mfc.getBlockCountInSector(getSelectedSector()) - 1;
    }

    private String getSelectedKeyType() {
        Object selected = keyTypeSpin.getSelectedItem();
        return selected == null ? KEY_AUTO : selected.toString();
    }

    private void clearAuthentication() {
        authenticatedSector = -1;
        authenticatedKeyType = "";
        updateBlockMeta();
    }

    private void updateBlockMeta() {
        if (blockMeta == null) return;
        if (mfc == null) {
            blockMeta.setText("No tag connected");
            return;
        }

        int sector = getSelectedSector();
        int offset = getSelectedBlockOffset();
        int absolute = mfc.sectorToBlock(sector) + offset;
        boolean trailer = isSelectedTrailerBlock();

        blockMeta.setText(
                "Sector " + sector +
                        ", block " + offset +
                        " (absolute block " + absolute + ")" +
                        (trailer ? "\nSector trailer: keys/access bits live here." : "")
        );
    }

    private boolean authenticateSelectedSector() {
        if (!ensureTagConnected()) return false;

        byte[] key;
        try {
            key = hexToBytes(keyInput.getText().toString());
        } catch (Exception e) {
            result.setText("Invalid key: " + e.getMessage());
            return false;
        }

        if (key.length != MifareClassic.KEY_DEFAULT.length) {
            result.setText("Key must be 6 bytes / 12 hex characters.");
            return false;
        }

        int sector = getSelectedSector();
        String keyType = getSelectedKeyType();

        try {
            if ((KEY_A.equals(keyType) || KEY_AUTO.equals(keyType))
                    && mfc.authenticateSectorWithKeyA(sector, key)) {
                authenticatedSector = sector;
                authenticatedKeyType = KEY_A;
                result.setText("Authenticated sector " + sector + " with Key A");
                return true;
            }

            if ((KEY_B.equals(keyType) || KEY_AUTO.equals(keyType))
                    && mfc.authenticateSectorWithKeyB(sector, key)) {
                authenticatedSector = sector;
                authenticatedKeyType = KEY_B;
                result.setText("Authenticated sector " + sector + " with Key B");
                return true;
            }
        } catch (Exception e) {
            result.setText("Authentication failed: " + e.getMessage());
            return false;
        }

        authenticatedSector = -1;
        authenticatedKeyType = "";
        result.setText("Authentication failed for sector " + sector);
        return false;
    }

    private boolean ensureAuthenticatedForSelectedSector() {
        if (authenticatedSector == getSelectedSector() && !authenticatedKeyType.isEmpty()) {
            return true;
        }
        return authenticateSelectedSector();
    }

    private void setOperationButtonsEnabled(boolean enabled) {
        if (authBtn != null) authBtn.setEnabled(enabled);
        if (readBtn != null) readBtn.setEnabled(enabled);
        if (writeBtn != null) writeBtn.setEnabled(enabled);
    }

    private void authenticate() {
        authenticateSelectedSector();
    }

    private void readBlock() {
        try {
            if (!ensureAuthenticatedForSelectedSector()) return;
            int block = getAbsoluteBlock();
            byte[] data = mfc.readBlock(block);
            blockData.setText(bytesToHex(data));
            result.setText("Read absolute block " + block + " using " + authenticatedKeyType);
        } catch (Exception e) {
            result.setText(e.getMessage());
        }
    }

    private void writeBlock() {
        try {
            if (!ensureAuthenticatedForSelectedSector()) return;
            if (isSelectedTrailerBlock() && !allowTrailerWrite.isChecked()) {
                result.setText("Sector trailer writes are blocked. Enable the trailer checkbox to continue.");
                return;
            }
            byte[] data = hexToBytes(blockData.getText().toString());
            if (data.length != MifareClassic.BLOCK_SIZE) {
                result.setText("Block data must be 16 bytes / 32 hex characters.");
                return;
            }
            int block = getAbsoluteBlock();
            mfc.writeBlock(block, data);
            result.setText("Block " + block + " written using " + authenticatedKeyType);
        } catch (Exception e) {
            result.setText(e.getMessage());
        }
    }

    /* ================= TAG BIND ================= */

    public void handleTag(Intent intent) {

        Tag tag = intent.getParcelableExtra(NfcAdapter.EXTRA_TAG);
        if (tag == null) return;

        MifareClassic newMfc = MifareClassic.get(tag);

        if (newMfc == null) {
            if (result != null) {
                result.setText("❌ Not a MIFARE Classic tag");
            }
            setOperationButtonsEnabled(false);
            closeTag();
            return;
        }

        try {
            closeTag();
            newMfc.connect();
            this.mfc = newMfc;
            populateSectors(newMfc.getSectorCount());
            populateBlocksForSelectedSector();
            clearAuthentication();
            setOperationButtonsEnabled(true);

            if (result != null) {
                result.setText("✅ Tag connected\n" +
                        newMfc.getSize() + " bytes, " +
                        newMfc.getSectorCount() + " sectors, " +
                        newMfc.getBlockCount() + " blocks");
            }

        } catch (Exception e) {
            setOperationButtonsEnabled(false);
            if (result != null) {
                result.setText("Connection failed: " + e.getMessage());
            }
        }
    }

    @Override
    public void onDestroyView() {
        closeTag();
        super.onDestroyView();
    }

    private void closeTag() {
        try {
            if (mfc != null) {
                mfc.close();
            }
        } catch (Exception ignored) {
        } finally {
            mfc = null;
        }
    }

    /* ================= Hex Utils ================= */

    static byte[] hexToBytes(String hex) {
        hex = hex.replaceAll("\\s+", "");
        if (hex.length() % 2 != 0)
            throw new IllegalArgumentException("Invalid HEX length");

        byte[] data = new byte[hex.length() / 2];
        for (int i = 0; i < hex.length(); i += 2) {
            int high = Character.digit(hex.charAt(i), 16);
            int low = Character.digit(hex.charAt(i + 1), 16);
            if (high < 0 || low < 0) {
                throw new IllegalArgumentException("Invalid HEX character");
            }
            data[i / 2] = (byte) ((high << 4) + low);
        }
        return data;
    }

    static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes)
            sb.append(String.format("%02X", b));
        return sb.toString();
    }
}
