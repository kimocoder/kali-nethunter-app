package com.offsec.nethunter;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import com.offsec.nethunter.bridge.Bridge;

/**
 * NFC Arsenal
 */
public class NFCFragment extends Fragment {

    private static final String ARG_SECTION_NUMBER = "section_number";

    public static NFCFragment newInstance(int sectionNumber) {
        NFCFragment f = new NFCFragment();
        Bundle b = new Bundle();
        b.putInt(ARG_SECTION_NUMBER, sectionNumber);
        f.setArguments(b);
        return f;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
    }

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        inflater.inflate(R.menu.nfc, menu);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle b) {
        View root = inflater.inflate(R.layout.nfc, container, false);

        ViewPager2 pager = root.findViewById(R.id.nfcPager);
        pager.setAdapter(new NFCPagerAdapter(this));

        TabLayout tabs = root.findViewById(R.id.nfcTabs);
        new TabLayoutMediator(tabs, pager, (tab, pos) -> {
            switch (pos) {
                case 0: tab.setText("Main"); break;
                case 1: tab.setText("Read / Write"); break;
                case 2: tab.setText("Block Editor"); break;
                case 3: tab.setText("Dump Viewer"); break;
                case 4: tab.setText("Advanced"); break;
            }
        }).attach();

        return root;
    }

    /* ========================================================= */
    /* Pager Adapter                                             */
    /* ========================================================= */
    static class NFCPagerAdapter extends FragmentStateAdapter {
        NFCPagerAdapter(@NonNull Fragment f) { super(f); }
        @Override public int getItemCount() { return 5; }

        @NonNull
        @Override
        public Fragment createFragment(int pos) {
            switch (pos) {
                case 0: return new NFCMainFragment();
                case 1:
                    return new NFCReadWriteFragment();
                case 2: return new NFCBlockEditorFragment();
                case 3: return new NFCDumpViewerFragment();
                default: return new NFCAdvancedFragment();
            }
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_install_nfc_tools) {
            showInstallToolsDialog();
            return true;
        }

        if (id == R.id.action_nfc_info) {
            showNfcInfoDialog();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    /* ===================== */
    /* Tools Fragment        */
    /* ===================== */
    private void showInstallToolsDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Install NFC Tools")
                .setMessage(
                        "This will install the following tools inside Kali NetHunter:\n\n" +
                                "• libnfc-bin\n" +
                                "• mfoc\n" +
                                "• mfcuk\n" +
                                "• libfreefare\n" +
                                "• pcscd / pcsc-tools\n" +
                                "• proxmark3\n\n" +
                                "Proceed?"
                )
                .setPositiveButton("Install", (d, w) ->
                        startActivity(
                                Bridge.createExecuteIntent(
                                        "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                                        "apt update && apt install libnfc-bin mfoc mfcuk libfreefare-bin pcscd pcsc-tools proxmark3 -y"
                                )
                        )
                )
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showNfcInfoDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("NFC Arsenal Info")
                .setMessage(
                        "NFC Arsenal — NetHunter\n\n" +
                                "Onboard NFC:\n" +
                                "• Android tag discovery\n" +
                                "• NDEF read/write\n" +
                                "• MIFARE Classic access when supported by the device\n\n" +
                                "External NFC:\n" +
                                "• libnfc scan/dump workflows\n" +
                                "• Proxmark3 UID spoofing and RF replay\n" +
                                "• Relay workflows with multiple readers\n\n" +
                                "Supported adapters:\n" +
                                "• Proxmark3\n" +
                                "• PN532 / PN53x\n" +
                                "• ACR122U / ACS CCID\n" +
                                "• libnfc-compatible USB readers"
                )
                .setPositiveButton("OK", null)
                .show();
    }

    /* ========================================================= */
    /* Activity Bridge                                           */
    /* ========================================================= */
    public static void dispatchIntent(FragmentActivity activity, Intent intent) {

        if (activity == null || intent == null) return;

        Fragment f = activity
                .getSupportFragmentManager()
                .findFragmentById(R.id.container);

        if (!(f instanceof NFCFragment)) return;

        NFCFragment nfc = (NFCFragment) f;

        /* ================= READ/WRITE FRAGMENT ================= */

        Fragment rw =
                nfc.getChildFragmentManager()
                        .findFragmentByTag("f1");

        if (rw instanceof NFCReadWriteFragment) {
            ((NFCReadWriteFragment) rw).handleTag(intent);
        }

        /* ================= BLOCK EDITOR FRAGMENT ================= */

        Fragment block =
                nfc.getChildFragmentManager()
                        .findFragmentByTag("f2");

        if (block instanceof NFCBlockEditorFragment) {
            ((NFCBlockEditorFragment) block).handleTag(intent);
        }
    }

    static String decodeAccessBits(byte[] trailer) {
        int c1 = (trailer[7] >> 4) & 0xF;
        int c2 = trailer[8] & 0xF;
        int c3 = (trailer[8] >> 4) & 0xF;
        return "Access Bits:\nC1=" + c1 + " C2=" + c2 + " C3=" + c3;
    }
}
