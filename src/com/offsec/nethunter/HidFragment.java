package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.SharedPreferences.Editor;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.util.Objects;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

public class HidFragment extends Fragment {
    private ViewPager2 mViewPager;
    private SharedPreferences sharedpreferences;
    private final CharSequence[] platforms = {"No UAC Bypass", "Windows 7", "Windows 8", "Windows 10"};
    private final CharSequence[] languages = {"American English", "Belgian", "British English", "Danish", "French", "German", "Italian", "Norwegian", "Portuguese", "Russian", "Spanish", "Swedish", "Canadian Multilingual", "Canadian", "Hungarian"};
    private String configFilePath;
    private Context context;
    private Activity activity;
    private static final String ARG_SECTION_NUMBER = "section_number";
    private final ShellExecuter exe = new ShellExecuter();

    public static HidFragment newInstance(int sectionNumber) {
        HidFragment fragment = new HidFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }
    private boolean isHIDenable = false;
    protected final ActivityResultLauncher<Intent> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && getView() != null) {
                    String filePath = Objects.requireNonNull(result.getData().getData()).getPath();
                    EditText source = getView().findViewById(R.id.windowsCmdSource);
                    exe.ReadFile_ASYNC(filePath, source);
                    NhPaths.showMessage(context, "Script loaded");
                }
            });

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
        activity = getActivity();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.hid, container, false);
        TabsAdapter tabsPagerAdapter = new TabsAdapter(this);
        mViewPager = rootView.findViewById(R.id.pagerHid);
        mViewPager.setAdapter(tabsPagerAdapter);
        configFilePath = NhPaths.CHROOT_PATH() + "/var/www/html/powersploit-payload";

        // Hook menu invalidation to page changes
        mViewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                requireActivity().invalidateOptionsMenu();
            }
        });

        // Setup TabLayout + titles
        TabLayout tabLayout = rootView.findViewById(R.id.tabLayoutHid);
        new TabLayoutMediator(tabLayout, mViewPager, (tab, position) -> {
            switch (position) {
                case 0:
                    tab.setText("PowerSploit");
                    break;
                case 1:
                    tab.setText("Windows CMD");
                    break;
                default:
                    tab.setText("Powershell HTTP Payload");
            }
        }).attach();

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.hid, menu);
            }
            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                if (mViewPager == null) return;
                int pageNum = mViewPager.getCurrentItem();
                MenuItem sourceButton = menu.findItem(R.id.source_button);
                boolean iswatch = sharedpreferences.getBoolean("running_on_wearos", false);
                if (sourceButton != null) {
                    sourceButton.setVisible(pageNum == 0 && !iswatch);
                }
            }
            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.start_service) {
                    if (isHIDenable) start(); else {
                        if (new File("/config/usb_gadget/g1").exists())
                            NhPaths.showMessage_long(context,"HID interfaces are not enabled! Please enable in USB Arsenal.");
                        else if (new File("/dev/hidg0").exists()) {
                            NhPaths.showMessage_long(context, "Fixing HID interface permissions..");
                            exe.RunAsRoot(new String[]{"chmod 666 /dev/hidg*"});
                        } else {
                            NhPaths.showMessage_long(context,"HID interfaces are not patched or enabled, please check your kernel configuration.");
                        }
                    }
                    return true;
                } else if (id == R.id.stop_service) {
                    reset();
                    return true;
                } else if (id == R.id.admin) {
                    openDialog();
                    return true;
                } else if (id == R.id.chooseLanguage) {
                    openLanguageDialog();
                    return true;
                } else if (id == R.id.source_button) {
                    Intent i = new Intent(activity, EditSourceActivity.class);
                    i.putExtra("path", configFilePath);
                    startActivity(i);
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        sharedpreferences = activity.getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        check_HID_enable();
        return rootView;
    }

    private void start() {
        int keyboardLayoutIndex = sharedpreferences.getInt("HIDKeyboardLayoutIndex", 0);
        String lang;
        switch (keyboardLayoutIndex) {
            case 1:
                lang = "be";
                break;
            case 2:
                lang = "uk";
                break;
            case 3:
                lang = "dk";
                break;
            case 4:
                lang = "fr";
                break;
            case 5:
                lang = "de";
                break;
            case 6:
                lang = "it";
                break;
            case 7:
                lang = "no";
                break;
            case 8:
                lang = "pt";
                break;
            case 9:
                lang = "ru";
                break;
            case 10:
                lang = "es";
                break;
            case 11:
                lang = "sv";
                break;
            case 12:
                lang = "cm";
                break;
            case 13:
                lang = "ca";
                break;
            case 14:
                lang = "hu";
                break;
            default:
                lang = "us";
                break;
        }

        int UACBypassIndex = sharedpreferences.getInt("UACBypassIndex", 0);
        final String[] command = new String[1];
        int pageNum = mViewPager.getCurrentItem();
        if (pageNum == 0) {
            switch (UACBypassIndex) {
                case 0:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali start-rev-met --" + lang + "'";
                    break;
                case 1:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali start-rev-met-elevated-win7 --" + lang + "'";
                    break;
                case 2:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali start-rev-met-elevated-win8 --" + lang + "'";
                    break;
                case 3:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali start-rev-met-elevated-win10 --" + lang + "'";
                    break;
                default:
                    NhPaths.showMessage(context,"No option selected 1");
                    break;
            }
        } else if (pageNum == 1) {
            switch (UACBypassIndex) {
                case 0:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali hid-cmd --" + lang + "'";
                    break;
                case 1:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali hid-cmd-elevated-win7 --" + lang + "'";
                    break;
                case 2:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali hid-cmd-elevated-win8 --" + lang + "'";
                    break;
                case 3:
                    command[0] = "su -c '" + NhPaths.APP_SCRIPTS_PATH + "/bootkali hid-cmd-elevated-win10 --" + lang + "'";
                    break;
                default:
                    NhPaths.showMessage(context,"No option selected 2");
                    break;
            }
        }
        NhPaths.showMessage(context, getString(R.string.attack_launched));
        new Thread(() -> {
            ShellExecuter exe = new ShellExecuter();
            exe.RunAsRoot(command);
            //Logger.appendLog(outp1);
            mViewPager.post(() -> NhPaths.showMessage(context,"Attack execution ended."));
        }).start();
    }

    private void reset() {
        ShellExecuter exe = new ShellExecuter();
        String[] command = {"stop-badusb"};
        exe.RunAsRoot(command);
        NhPaths.showMessage(context,"Reseting USB");
    }

    private void openDialog() {
        int UACBypassIndex = sharedpreferences.getInt("UACBypassIndex", 0);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat);
        builder.setTitle("UAC Bypass:");
        builder.setPositiveButton("OK", (dialog, which) -> {
        });

        builder.setSingleChoiceItems(platforms, UACBypassIndex, (dialog, which) -> {
            Editor editor = sharedpreferences.edit();
            editor.putInt("UACBypassIndex", which);
            editor.apply();
        });
        builder.show();
    }

    private void openLanguageDialog() {
        int keyboardLayoutIndex = sharedpreferences.getInt("HIDKeyboardLayoutIndex", 0);

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat);
        builder.setTitle("Keyboard Layout:");
        builder.setPositiveButton("OK", (dialog, which) -> {

        });

        builder.setSingleChoiceItems(languages, keyboardLayoutIndex, (dialog, which) -> {
            Editor editor = sharedpreferences.edit();
            editor.putInt("HIDKeyboardLayoutIndex", which);
            editor.apply();
        });
        builder.show();
    }

    public static class TabsAdapter extends FragmentStateAdapter {
        public TabsAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case 0:
                    return new HidPowerSploitFragment();
                case 1:
                    return new HidWindowsCmdFragment();
                default:
                    return new HidPowershellHttpFragment();
            }
        }

        @Override
        public int getItemCount() {
            return 3;
        }
    }

    private void check_HID_enable() {
        new Thread(() -> {
            ShellExecuter exe_check = new ShellExecuter();
            String[] hidgs = {"/dev/hidg0", "/dev/hidg1"};
            for (String hidg : hidgs) {
                if (!exe_check.RunAsRootOutput("su -c \"stat -c '%a' " + hidg + "\"").equals("666")) {
                    isHIDenable = false;
                    break;
                }
                isHIDenable = true;
            }
        }).start();
    }
}
