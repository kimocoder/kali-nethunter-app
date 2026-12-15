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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.IntentCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NfcBlockEditorBinding;

import java.util.Arrays;
import java.util.Locale;

/* ========================================================= */
/* Block Editor Fragment                                     */
/* ========================================================= */
public class NFCBlockEditorFragment extends Fragment {

    private static final int DEFAULT_SECTOR_COUNT = 16;

    @Nullable
    private NfcBlockEditorBinding binding;

    private MifareClassic mfc;
    private int authenticatedSector = -1;
    private String authenticatedKeyType = "";
    /* the last tag we saw was not MIFARE Classic; drives the status row */
    private boolean sawNonClassicTag;
    /* last status line, kept so a rotation does not wipe it */
    @Nullable
    private String statusLine;

    private String keyAuto;
    private String keyA;
    private String keyB;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = NfcBlockEditorBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        keyAuto = getString(R.string.nh_nfcb_key_auto);
        keyA = getString(R.string.nh_nfcb_key_a);
        keyB = getString(R.string.nh_nfcb_key_b);

        binding.authBtn.setOnClickListener(x -> authenticate());
        binding.readBtn.setOnClickListener(x -> readBlock());
        binding.writeBtn.setOnClickListener(x -> writeBlock());
        binding.tagEmpty.setIcon(R.drawable.ic_action_nfc);
        binding.tagEmpty.setTitle(getString(R.string.nh_nfcb_empty_no_tag_title));

        initSpinners();
        if (binding.keyInput.getText().length() == 0) {
            binding.keyInput.setText(bytesToHex(MifareClassic.KEY_DEFAULT));
        }

        renderOnboardStatus();
        renderTagState();
        if (statusLine != null) binding.blockResult.setText(statusLine);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        closeTag();
        super.onDestroyView();
    }

    /* ================= SPINNERS ================= */

    private void initSpinners() {
        binding.keyTypeSpin.setAdapter(stringAdapter(
                getResources().getStringArray(R.array.nh_nfcb_key_types)));
        binding.keyTypeSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                clearAuthentication();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        binding.sectorSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                clearAuthentication();
                populateBlocksForSelectedSector();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        binding.blockSpin.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateBlockMeta();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    /* Closed view and dropdown rows share the token-styled spinner item. */
    private <T> ArrayAdapter<T> spinnerAdapter(T[] items) {
        ArrayAdapter<T> adapter = new ArrayAdapter<>(requireContext(),
                R.layout.nh_nfcb_spinner_item, items);
        adapter.setDropDownViewResource(R.layout.nh_nfcb_spinner_item);
        return adapter;
    }

    private ArrayAdapter<String> stringAdapter(String[] items) {
        return spinnerAdapter(items);
    }

    private void populateSectors(int count) {
        Integer[] sectors = new Integer[count];
        for (int i = 0; i < count; i++) sectors[i] = i;
        binding.sectorSpin.setAdapter(spinnerAdapter(sectors));
    }

    private void populateBlocksForSelectedSector() {
        int sector = getSelectedSector();
        int blockCount = mfc != null ? mfc.getBlockCountInSector(sector) : (sector >= 32 ? 16 : 4);
        Integer[] blocks = new Integer[blockCount];
        for (int i = 0; i < blockCount; i++) blocks[i] = i;
        binding.blockSpin.setAdapter(spinnerAdapter(blocks));
        updateBlockMeta();
    }

    private int getSelectedSector() {
        Object selected = binding.sectorSpin.getSelectedItem();
        return selected instanceof Integer ? (Integer) selected : 0;
    }

    private int getSelectedBlockOffset() {
        Object selected = binding.blockSpin.getSelectedItem();
        return selected instanceof Integer ? (Integer) selected : 0;
    }

    private String getSelectedKeyType() {
        Object selected = binding.keyTypeSpin.getSelectedItem();
        return selected == null ? keyAuto : selected.toString();
    }

    /* ================= STATE RENDERING ================= */

    /* Onboard adapter state is real NfcAdapter state; no root probe needed. */
    private void renderOnboardStatus() {
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(requireContext());
        if (adapter == null) {
            binding.onboardStatus.setStatus(TechStatus.OFF, getString(R.string.nh_nfcb_word_absent));
            binding.tagEmpty.setDetail(getString(R.string.nh_nfcb_cap_no_adapter));
        } else if (adapter.isEnabled()) {
            binding.onboardStatus.setStatus(TechStatus.ON);
            binding.tagEmpty.setDetail(getString(R.string.nh_nfcb_cap_ready));
        } else {
            binding.onboardStatus.setStatus(TechStatus.OFF);
            binding.tagEmpty.setDetail(getString(R.string.nh_nfcb_cap_disabled));
        }
    }

    /* Everything below the status rows follows the tag's real connection state. */
    private void renderTagState() {
        if (binding == null) return;

        boolean connected = mfc != null && mfc.isConnected();
        if (connected) {
            binding.tagStatus.setStatus(TechStatus.ON);
        } else if (sawNonClassicTag) {
            binding.tagStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_nfcb_word_not_classic));
        } else {
            binding.tagStatus.setStatus(TechStatus.OFF);
        }
        binding.tagEmpty.setVisibility(connected ? View.GONE : View.VISIBLE);
        setOperationButtonsEnabled(connected);

        populateSectors(mfc != null ? mfc.getSectorCount() : DEFAULT_SECTOR_COUNT);
        populateBlocksForSelectedSector();
    }

    private void setOperationButtonsEnabled(boolean enabled) {
        binding.authBtn.setEnabled(enabled);
        binding.readBtn.setEnabled(enabled);
        binding.writeBtn.setEnabled(enabled);
    }

    private void clearAuthentication() {
        authenticatedSector = -1;
        authenticatedKeyType = "";
        updateBlockMeta();
    }

    private void updateBlockMeta() {
        if (binding == null) return;
        if (mfc == null) {
            binding.blockMeta.setText(R.string.nh_nfcb_meta_no_tag);
            return;
        }

        int sector = getSelectedSector();
        int offset = getSelectedBlockOffset();
        int absolute = mfc.sectorToBlock(sector) + offset;

        StringBuilder sb = new StringBuilder(getString(
                R.string.nh_nfcb_meta_line, sector, offset, absolute));
        if (isSelectedTrailerBlock()) {
            sb.append('\n').append(getString(R.string.nh_nfcb_meta_trailer));
        }
        binding.blockMeta.setText(sb);
    }

    private void setStatus(String text) {
        statusLine = text;
        if (binding != null) binding.blockResult.setText(text);
    }

    private void clearInlineErrors() {
        binding.keyLayout.setError(null);
        binding.blockDataLayout.setError(null);
    }

    /* ================= TAG OPERATIONS ================= */

    private boolean ensureTagConnected() {
        if (mfc == null || !mfc.isConnected()) {
            setStatus(getString(R.string.nh_nfcb_need_tag));
            if (binding != null) {
                /* the tag went away under us: rows follow the real state */
                binding.tagStatus.setStatus(TechStatus.OFF);
                binding.tagEmpty.setVisibility(View.VISIBLE);
                setOperationButtonsEnabled(false);
            }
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

    private boolean authenticateSelectedSector() {
        if (!ensureTagConnected()) return false;

        byte[] key;
        try {
            key = hexToBytes(binding.keyInput.getText().toString());
        } catch (IllegalArgumentException e) {
            binding.keyLayout.setError(getString(R.string.nh_nfcb_invalid_key, e.getMessage()));
            return false;
        }

        if (key.length != MifareClassic.KEY_DEFAULT.length) {
            binding.keyLayout.setError(getString(R.string.nh_nfcb_key_length));
            return false;
        }

        int sector = getSelectedSector();
        String keyType = getSelectedKeyType();

        try {
            if ((keyA.equals(keyType) || keyAuto.equals(keyType))
                    && mfc.authenticateSectorWithKeyA(sector, key)) {
                authenticatedSector = sector;
                authenticatedKeyType = keyA;
                setStatus(getString(R.string.nh_nfcb_auth_ok_a, sector));
                return true;
            }

            if ((keyB.equals(keyType) || keyAuto.equals(keyType))
                    && mfc.authenticateSectorWithKeyB(sector, key)) {
                authenticatedSector = sector;
                authenticatedKeyType = keyB;
                setStatus(getString(R.string.nh_nfcb_auth_ok_b, sector));
                return true;
            }
        } catch (Exception e) {
            setStatus(getString(R.string.nh_nfcb_auth_failed, safeMessage(e)));
            return false;
        }

        authenticatedSector = -1;
        authenticatedKeyType = "";
        setStatus(getString(R.string.nh_nfcb_auth_failed_sector, sector));
        return false;
    }

    private boolean ensureAuthenticatedForSelectedSector() {
        if (authenticatedSector == getSelectedSector() && !authenticatedKeyType.isEmpty()) {
            return true;
        }
        return authenticateSelectedSector();
    }

    private void authenticate() {
        clearInlineErrors();
        authenticateSelectedSector();
    }

    private void readBlock() {
        clearInlineErrors();
        try {
            if (!ensureAuthenticatedForSelectedSector()) return;
            int block = getAbsoluteBlock();
            byte[] data = mfc.readBlock(block);
            binding.blockData.setText(bytesToHex(data));
            setStatus(getString(R.string.nh_nfcb_read_ok, block, authenticatedKeyType));
        } catch (Exception e) {
            setStatus(safeMessage(e));
        }
    }

    /* A write is never single-tap: inline validation, then a confirm dialog
       (with the trailer warning), then write + read-back verify. */
    private void writeBlock() {
        clearInlineErrors();
        if (!ensureTagConnected()) return;

        if (isSelectedTrailerBlock() && !binding.allowTrailerWrite.isChecked()) {
            setStatus(getString(R.string.nh_nfcb_trailer_blocked));
            return;
        }

        byte[] data;
        try {
            data = hexToBytes(binding.blockData.getText().toString());
        } catch (IllegalArgumentException e) {
            binding.blockDataLayout.setError(getString(R.string.nh_nfcb_invalid_data, e.getMessage()));
            return;
        }
        if (data.length != MifareClassic.BLOCK_SIZE) {
            binding.blockDataLayout.setError(getString(R.string.nh_nfcb_data_length));
            return;
        }

        int block = getAbsoluteBlock();
        String message = getString(R.string.nh_nfcb_write_confirm, block, bytesToHex(data));
        if (isSelectedTrailerBlock()) {
            message += "\n\n" + getString(R.string.nh_nfcb_write_confirm_trailer);
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfcb_write_confirm_title)
                .setMessage(message)
                .setPositiveButton(R.string.nh_nfcb_btn_write, (d, w) -> writeAndVerify(block, data))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void writeAndVerify(int block, byte[] data) {
        try {
            if (!ensureAuthenticatedForSelectedSector()) return;
            mfc.writeBlock(block, data);
            int sector = mfc.blockToSector(block);
            boolean trailer = block == mfc.sectorToBlock(sector) + mfc.getBlockCountInSector(sector) - 1;
            if (trailer) {
                // A trailer never reads back as written (Key A reads as zeros, Key B may
                // be masked, new access bits can forbid the read), so a compare would
                // always "fail" — and re-writing with keys just changed is dangerous.
                setStatus(getString(R.string.nh_nfcb_write_ok, block, authenticatedKeyType));
                return;
            }
            byte[] readBack = mfc.readBlock(block);
            if (Arrays.equals(data, readBack)) {
                setStatus(getString(R.string.nh_nfcb_write_ok, block, authenticatedKeyType));
            } else {
                setStatus(getString(R.string.nh_nfcb_write_verify_failed, block));
            }
        } catch (Exception e) {
            setStatus(safeMessage(e));
        }
    }

    private static String safeMessage(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    /* ================= TAG BIND ================= */

    /* Public contract: NFCFragment.dispatchIntent routes discovered tags here. */
    public void handleTag(Intent intent) {

        Tag tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag.class);
        if (tag == null) return;

        MifareClassic newMfc = MifareClassic.get(tag);

        if (newMfc == null) {
            closeTag();
            sawNonClassicTag = true;
            setStatus(getString(R.string.nh_nfcb_not_classic));
            renderTagState();
            return;
        }

        try {
            closeTag();
            newMfc.connect();
            this.mfc = newMfc;
            sawNonClassicTag = false;
            clearAuthentication();
            setStatus(getString(R.string.nh_nfcb_tag_connected,
                    newMfc.getSize(), newMfc.getSectorCount(), newMfc.getBlockCount()));
        } catch (Exception e) {
            closeTag();
            sawNonClassicTag = false;
            setStatus(getString(R.string.nh_nfcb_connect_failed, safeMessage(e)));
        }
        renderTagState();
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

    /* ================= Hex utils (shared with the NFC tabs) ================= */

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
            sb.append(String.format(Locale.US, "%02X", b));
        return sb.toString();
    }
}
