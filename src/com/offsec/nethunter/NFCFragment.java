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
import androidx.annotation.Nullable;
import androidx.core.view.MenuProvider;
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
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle b) {
        View root = inflater.inflate(R.layout.nfc, container, false);

        ViewPager2 pager = root.findViewById(R.id.nfcPager);
        pager.setAdapter(new NFCPagerAdapter(this));

        TabLayout tabs = root.findViewById(R.id.nfcTabs);
        new TabLayoutMediator(tabs, pager, (tab, pos) ->
                tab.setText(tabTitle(pos))).attach();

        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.nfc, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();

                if (id == R.id.action_install_nfc_tools) {
                    showInstallToolsDialog();
                    return true;
                }

                if (id == R.id.action_nfc_info) {
                    showNfcInfoDialog();
                    return true;
                }

                return false;
            }
        }, getViewLifecycleOwner());
    }

    private static int tabTitle(int pos) {
        switch (pos) {
            case 0: return R.string.nh_host_nfc_tab_main;
            case 1: return R.string.nh_host_nfc_tab_read_write;
            case 2: return R.string.nh_host_nfc_tab_block_editor;
            case 3: return R.string.nh_host_nfc_tab_dump_viewer;
            default: return R.string.nh_host_nfc_tab_advanced;
        }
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

    /* ===================== */
    /* Tools Fragment        */
    /* ===================== */
    private void showInstallToolsDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfc_install_title)
                .setMessage(R.string.nh_host_nfc_install_confirm)
                .setPositiveButton(R.string.nh_nfc_install_action, (d, w) ->
                        startActivity(
                                Bridge.createExecuteIntent(
                                        "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                                        "apt update && apt install libnfc-bin mfoc mfcuk libfreefare-bin pcscd pcsc-tools proxmark3 -y"
                                )
                        )
                )
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showNfcInfoDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfc_info_title)
                .setMessage(R.string.nh_nfc_info_message)
                .setPositiveButton(R.string.nh_nfc_ok, null)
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

        /* One tag, one owner: both tabs connecting the same tag collide
           ("Close other technology first"). An armed Read/Write asked for the
           next tag, so it wins; otherwise the Block Editor takes it. */
        Fragment rw = nfc.getChildFragmentManager().findFragmentByTag("f1");
        if (rw instanceof NFCReadWriteFragment && ((NFCReadWriteFragment) rw).isArmed()) {
            ((NFCReadWriteFragment) rw).handleTag(intent);
            return;
        }

        Fragment block = nfc.getChildFragmentManager().findFragmentByTag("f2");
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
