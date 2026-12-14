package com.offsec.nethunter;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.utils.ShellExecuter;
import com.offsec.nethunter.utils.TechToast;

import java.util.ArrayList;

public class BTFragment extends BTShared {
    private SharedPreferences sharedpreferences;
    private final ShellExecuter exe = new ShellExecuter();
    private static final String ARG_SECTION_NUMBER = "section_number";

    private final ActivityResultLauncher<String> btConnectPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) {
                    TechToast.show(requireActivity(), getString(R.string.nh_host_bt_perm_connect_granted));
                } else {
                    TechToast.show(requireActivity(), getString(R.string.nh_host_bt_perm_connect_denied));
                }
            });

    // Request multiple permissions in one go when needed (Android 12+ BT + storage/media read)
    private final ActivityResultLauncher<String[]> permissionsLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                boolean btDenied = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Boolean conn = result.get(Manifest.permission.BLUETOOTH_CONNECT);
                    Boolean scan = result.get(Manifest.permission.BLUETOOTH_SCAN);
                    btDenied = (conn != null && !conn) || (scan != null && !scan);
                }
                boolean mediaDenied = false;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Boolean audio = result.get(Manifest.permission.READ_MEDIA_AUDIO);
                    mediaDenied = (audio != null && !audio);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    Boolean read = result.get(Manifest.permission.READ_EXTERNAL_STORAGE);
                    mediaDenied = (read != null && !read);
                }
                if (btDenied) {
                    TechToast.show(requireContext(), getString(R.string.nh_host_bt_perm_bt_denied));
                }
                if (mediaDenied) {
                    TechToast.show(requireContext(), getString(R.string.nh_host_bt_perm_media_denied));
                }
            });

    private void ensureRuntimePermissions() {
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_SCAN);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_MEDIA_AUDIO);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
        }
        if (!missing.isEmpty()) {
            permissionsLauncher.launch(missing.toArray(new String[0]));
        }
    }

    private void ensureAllFilesAccessIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                if (!Environment.isExternalStorageManager()) {
                    TechToast.show(requireContext(), getString(R.string.nh_host_bt_perm_all_files), true);
                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
                    startActivity(intent);
                }
            } catch (Throwable ignored) { }
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (this.getClass() == BTFragment.class) {
            ensureRuntimePermissions();
            ensureAllFilesAccessIfNeeded();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.BLUETOOTH_CONNECT)
                            != PackageManager.PERMISSION_GRANTED) {
                btConnectPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
    }

    public static BTFragment newInstance(int sectionNumber) {
        BTFragment fragment = new BTFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.bt, container, false);
        TabsPagerAdapter tabsPagerAdapter = new TabsPagerAdapter(this);

        ViewPager2 mViewPager = rootView.findViewById(R.id.pagerBt);
        mViewPager.setAdapter(tabsPagerAdapter);
        mViewPager.setOffscreenPageLimit(4);
        mViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                activity.invalidateOptionsMenu();
            }
        });
        TabLayout tabLayout = rootView.findViewById(R.id.tabLayoutBt);
        new TabLayoutMediator(tabLayout, mViewPager, (tab, position) ->
                tab.setText(tabTitle(position))).attach();
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        return rootView;
    }

    private static int tabTitle(int position) {
        switch (position) {
            case 0: return R.string.nh_host_bt_tab_main;
            case 1: return R.string.nh_host_bt_tab_tools;
            case 2: return R.string.nh_host_bt_tab_spoof;
            case 3: return R.string.nh_host_bt_tab_carwhisperer;
            default: return R.string.nh_host_bt_tab_badbt;
        }
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        if (this.getClass() == BTFragment.class) {
            MenuHost menuHost = requireActivity();
            menuHost.addMenuProvider(new MenuProvider() {
                @Override
                public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                    menuInflater.inflate(R.menu.bt, menu);
                }

                @Override
                public boolean onMenuItemSelected(@NonNull MenuItem item) {
                    boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
                    int id = item.getItemId();
                    if (id == R.id.setup) {
                        if (iswatch) RunSetupWatch();
                        else RunSetup();
                        return true;
                    } else if (id == R.id.update) {
                        if (iswatch) {
                            TechToast.show(requireActivity(), "Updates have to be done manually through adb shell. If anything gone wrong at first run, please run Setup again.", true);
                        } else {
                            RunUpdate();
                        }
                        return true;
                    }
                    return false;
                }
            }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        }
    }

    public void SetupDialog() {
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        Boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle("Welcome to Bluetooth Arsenal!");
        builder.setMessage("This seems to be the first run. Install the Bluetooth tools?");
        builder.setPositiveButton("Install", (dialog, which) -> {
            if (iswatch) RunSetupWatch();
            else RunSetup();
            sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
        });
        builder.setNegativeButton("Disable message", (dialog, which) -> {
            dialog.dismiss();
            sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
        });
        builder.show();
    }

    public void SetupDialogWatch() {
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setMessage("This seems to be the first run. Install the Bluetooth tools?");
        builder.setPositiveButton("Yes", (dialog, which) -> {
                RunSetupWatch();
                sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
        });
        builder.setNegativeButton("No", (dialog, which) -> {
                dialog.dismiss();
                sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
        });
        builder.show();
    }

    public void RunSetupWatch() {
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        run_cmd("echo -ne \"\\033]0;BT Arsenal Setup\\007\" && clear;" +
                "apt update && apt install flex bc bison pkg-config screen bluetooth bluez bluez-tools bluez-obexd libbluetooth3 sox spooftooph libglib2.0*-dev " +
                "libsystemd-dev python3-dbus python3-bluez python3-pyudev python3-evdev libbluetooth-dev redfang bluelog blueranger espeak -y;" +
                "if [ -f /usr/sbin/bluebinder ]; then echo 'Bluebinder is installed!'; else wget https://raw.githubusercontent.com/yesimxev/bluebinder/master/prebuilt/armhf/bluebinder -P /usr/sbin/ && chmod +x /usr/sbin/bluebinder; fi;" +
                "if [ -f /usr/lib/libgbinder.so.1.1.25 ]; then echo 'libgbinder.so.1.1.25 is installed!'; else wget https://raw.githubusercontent.com/yesimxev/libgbinder/master/prebuilt/armhf/libgbinder.so.1.1.25 -P /usr/lib/ && " +
                " ln -s libgbinder.so.1.1.25 /usr/lib/libgbinder.so.1.1 && ln -s /usr/lib/libgbinder.so.1.1 /usr/lib/libgbinder.so.1 && ln -s /usr/lib/libgbinder.so.1 /usr/lib/libgbinder.so; fi;" +
                "if [ -f /usr/lib/libglibutil.so.1.0.67 ]; then echo 'libglibutil.so.1.0.67 is installed!'; else wget https://raw.githubusercontent.com/yesimxev/libglibutil/master/prebuilt/armhf/libglibutil.so.1.0.67 -P /usr/lib/ && " +
                " ln -s libglibutil.so.1.0.67 /usr/lib/libglibutil.so.1.0 && ln -s /usr/lib/libglibutil.so.1.0 /usr/lib/libglibutil.so.1 && ln -s /usr/lib/libglibutil.so.1 /usr/lib/libglibutil.so; fi;" +
                "if [ -f /usr/bin/carwhisperer ]; then echo 'carwhisperer is installed!'; else wget https://raw.githubusercontent.com/yesimxev/carwhisperer-0.2/master/prebuilt/armhf/carwhisperer -P /usr/bin/ && chmod +x /usr/bin/carwhisperer; fi;" +
                "if [ -f /usr/bin/rfcomm_scan ]; then echo 'rfcomm_scan is installed!'; else wget https://raw.githubusercontent.com/yesimxev/bt_audit/master/prebuilt/armhf/rfcomm_scan -P /usr/bin/ && chmod +x /usr/bin/rfcomm_scan; fi;" +
                "if [ -d /root/carwhisperer ]; then echo '/root/carwhisperer is installed!'; else git clone https://github.com/yesimxev/carwhisperer-0.2 /root/carwhisperer; fi;" +
                "if [ -f /root/badbt/btk_server.py ]; then echo 'BadBT is installed!'; else git clone https://github.com/yesimxev/badbt /root/badbt && cp /root/badbt/org.thanhle.btkbservice.conf /etc/dbus-1/system.d/; fi;" +
                "if [ -f /etc/init.d/bluetooth ] && grep -q 'noplugin=input' /etc/init.d/bluetooth 2>/dev/null; then echo 'Bluetooth service is patched!'; else echo 'Patching Bluetooth service..' && " +
                "sed -i -e 's/# \\?NOPLUGIN_OPTION=.*/NOPLUGIN_OPTION=\"--noplugin=input\"/g' /etc/init.d/bluetooth; fi;" +
                "echo 'Everything is installed!';");
        sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
    }

    public void RunSetup() {
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        String cmd = "echo -ne \"\\033]0;BT Arsenal Setup\\007\" && clear;" +
                "apt update && apt install flex bc bison pkg-config screen bluetooth bluez bluez-tools bluez-obexd libbluetooth3 sox spooftooph libglib2.0*-dev " +
                "libsystemd-dev python3-dbus python3-bluez python3-pyudev python3-evdev libbluetooth-dev redfang bluelog blueranger espeak -y;" +
                "if [ -f /usr/bin/carwhisperer ] && [ -f /usr/bin/rfcomm_scan ]; then echo 'All scripts are installed!'; else " +
                "git clone https://github.com/yesimxev/carwhisperer-0.2 /root/carwhisperer;" +
                " cd /root/carwhisperer; make && make install; git clone https://github.com/yesimxev/bt_audit /root/bt_audit; cd /root/bt_audit/src; make;" +
                " cp rfcomm_scan /usr/bin/; fi;" +
                "if [ -f /usr/lib/libglibutil.so ]; then echo 'Libglibutil is installed!'; else git clone https://github.com/yesimxev/libglibutil /root/libglibutil;" +
                " cd /root/libglibutil; make && make install-dev; fi;" +
                "if [ -f /usr/lib/libgbinder.so ]; then echo 'Libgbinder is installed!'; else git clone https://github.com/yesimxev/libgbinder /root/libgbinder;" +
                " cd /root/libgbinder; make && make install-dev; fi;" +
                "if [ -f /usr/sbin/bluebinder ]; then echo 'Bluebinder is installed!'; else git clone https://github.com/yesimxev/bluebinder /root/bluebinder;" +
                " cd /root/bluebinder; make && make install; fi;" +
                "if [ -f /root/badbt/btk_server.py ]; then echo 'BadBT is installed!'; else git clone https://github.com/yesimxev/badbt /root/badbt && cp /root/badbt/org.thanhle.btkbservice.conf /etc/dbus-1/system.d/; fi;" +
                "if [ -f /etc/init.d/bluetooth ] && grep -q 'noplugin=input' /etc/init.d/bluetooth 2>/dev/null; then echo 'Bluetooth service is patched!'; else echo 'Patching Bluetooth service..' && " +
                "sed -i -e 's/.*NOPLUGIN_OPTION=\"\"/NOPLUGIN_OPTION=\"--noplugin=input\"/g' /etc/init.d/bluetooth; fi;" +
                "echo 'Everything is installed!'";
        run_cmd(cmd);
        sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
    }

    public void RunUpdate() {
        if (activity != null) {
            sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        }
        String cmd = "echo -ne \"\\033]0;BT Arsenal Update\\007\" && clear;" +
                "apt update && apt install screen bluetooth bluez bluez-tools bluez-obexd libbluetooth3 sox spooftooph " +
                "libbluetooth-dev redfang bluelog blueranger libglib2.0*-dev libsystemd-dev python3-dbus python3-bluez python3-pyudev python3-evdev -y;" +
                "if [ -f /usr/bin/carwhisperer ] && [ -f /usr/bin/rfcomm_scan ] && [ -d /root/bluebinder ] && [ -d /root/libgbinder ] && [ -d /root/libglibutil ]; then " +
                " cd /root/carwhisperer/; git pull && make && make install; cd /root/bluebinder/; git pull && make && make install; cd /root/libgbinder/; git pull && make && " +
                " make install-dev; cd /root/libglibutil/; git pull && make && make install-dev; cd /root/bt_audit; git pull; cd src && make; " +
                " cp rfcomm_scan /usr/bin/; cd /root/badbt/; git pull; fi;" +
                "echo 'Done!';";
        run_cmd(cmd);
        sharedpreferences.edit().putBoolean("bt_setup_done", true).apply();
    }

    public static class TabsPagerAdapter extends FragmentStateAdapter {
        TabsPagerAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case 0:
                    return new BTMainFragment();
                case 1:
                    return new BTToolsFragment();
                case 2:
                    return new BTSpoofFragment();
                case 3:
                    return new BTCarwhispererFragment();
                default:
                    return new BTBadBtFragment();
            }
        }

        @Override
        public int getItemCount() {
            return 5;
        }
    }
}
