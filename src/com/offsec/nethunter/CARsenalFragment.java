package com.offsec.nethunter;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.text.method.LinkMovementMethod;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.text.HtmlCompat;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.databinding.CarsenalAboutDialogBinding;
import com.offsec.nethunter.databinding.CarsenalBinding;

public class CARsenalFragment extends CarsenalShared {
    private static final String ARG_SECTION_NUMBER = "section_number";

    private CarsenalBinding binding;

    public static CARsenalFragment newInstance(int sectionNumber) {
        CARsenalFragment fragment = new CARsenalFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = CarsenalBinding.inflate(inflater, container, false);
        View rootView = binding.getRoot();
        sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        TabsPagerAdapter tabsPagerAdapter = new TabsPagerAdapter(this);

        binding.pagerCAN.setAdapter(tabsPagerAdapter);
        binding.pagerCAN.setOffscreenPageLimit(7);

        new TabLayoutMediator(binding.tabLayoutCAN, binding.pagerCAN,
                (tab, position) -> {
                    switch (position) {
                        case 0: tab.setText("Main"); break;
                        case 1: tab.setText("Tools"); break;
                        case 2: tab.setText("CAN-USB"); break;
                        case 3: tab.setText("Caribou"); break;
                        case 4: tab.setText("Simulator"); break;
                        case 5: tab.setText("MSF"); break;
                        default: tab.setText("Tab " + (position + 1));
                    }
                }
        ).attach();

        binding.pagerCAN.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                activity.invalidateOptionsMenu();
            }
        });

        // Add MenuProvider for menu handling
        requireActivity().addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                menuInflater.inflate(R.menu.carsenal, menu);

                // Settings button dynamically for Main tab
                MenuItem settingsItem = menu.findItem(R.id.action_settings);
                if (settingsItem == null) {
                    settingsItem = menu.add(Menu.NONE, R.id.action_settings, Menu.NONE, R.string.nh_clean_menu_settings);
                    settingsItem.setIcon(R.drawable.ic_settings);
                    settingsItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                }

                // ICSIM buttons dynamically for ICSIM tab
                MenuItem controllerItem = menu.findItem(R.id.action_controller);
                if (controllerItem == null) {
                    controllerItem = menu.add(Menu.NONE, R.id.action_controller, Menu.NONE, R.string.nh_clean_menu_controller);
                    controllerItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                }
                MenuItem playItem = menu.findItem(R.id.action_play);
                if (playItem == null) {
                    playItem = menu.add(Menu.NONE, R.id.action_play, Menu.NONE, R.string.btn_play);
                    playItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                }

                MenuItem stopItem = menu.findItem(R.id.action_stop);
                if (stopItem == null) {
                    stopItem = menu.add(Menu.NONE, R.id.action_stop, Menu.NONE, R.string.btn_stop);
                    stopItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                }

                MenuItem floatingItem = menu.findItem(R.id.action_floating);
                if (floatingItem == null) {
                    floatingItem = menu.add(Menu.NONE, R.id.action_floating, Menu.NONE, R.string.nh_clean_menu_floating);
                    floatingItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
                }
            }

            @Override
            public void onPrepareMenu(@NonNull Menu menu) {
                CarsenalBinding b = binding;
                if (b == null) return;
                int currentTab = b.pagerCAN.getCurrentItem();

                // Settings visible only on Main tab
                MenuItem settingsItem = menu.findItem(R.id.action_settings);
                if (settingsItem != null) settingsItem.setVisible(currentTab == 0);

                // Settings visible only on Main tab
                MenuItem toolsSettingsItem = menu.findItem(R.id.action_tools_settings);
                if (toolsSettingsItem != null) toolsSettingsItem.setVisible(currentTab == 1);

                // CAN-USB Settings visible only on CAN-USB tab (tab index 2)
                MenuItem canusbSettingsItem = menu.findItem(R.id.action_canusb_settings);
                if (canusbSettingsItem != null) canusbSettingsItem.setVisible(currentTab == 2);

                // Play/Stop/Floating visible only on Simulator tab (tab index 4)
                MenuItem playItem = menu.findItem(R.id.action_play);
                MenuItem stopItem = menu.findItem(R.id.action_stop);
                MenuItem floatingItem = menu.findItem(R.id.action_floating);
                MenuItem controllerItem = menu.findItem(R.id.action_controller);
                if (playItem != null) playItem.setVisible(currentTab == 4);
                if (stopItem != null) stopItem.setVisible(currentTab == 4);
                if (floatingItem != null) floatingItem.setVisible(currentTab == 4);
                if (controllerItem != null) controllerItem.setVisible(currentTab == 4);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                View rootView = requireView();

                if (id == R.id.documentation) {
                    RunDocumentation();
                    return true;
                } else if (id == R.id.setup) {
                    RunSetup();
                    return true;
                } else if (id == R.id.update) {
                    RunUpdate();
                    return true;
                } else if (id == R.id.action_canusb_settings) {
                        CarsenalBinding b = binding;
                        if (b != null && b.pagerCAN.getCurrentItem() == 2) { // CAN-USB tab
                            CarsenalCanusbFragment current = findTabFragment(2, CarsenalCanusbFragment.class);
                            if (current != null) current.showCanUsbConfig();
                        }
                        return true;
                } else if (id == R.id.about) {
                    RunAbout();
                    return true;
                } else if (id == R.id.action_settings) {
                    CarsenalBinding b = binding;
                    if (b != null && b.pagerCAN.getCurrentItem() == 0) {
                        CarsenalMainFragment current = findTabFragment(0, CarsenalMainFragment.class);
                        if (current != null) current.showMainConfig();
                    }
                    return true;
                } else if (id == R.id.action_tools_settings) {
                    CarsenalBinding b = binding;
                    if (b != null && b.pagerCAN.getCurrentItem() == 1) {
                        CarsenalToolsFragment current = findTabFragment(1, CarsenalToolsFragment.class);
                        if (current != null) current.showToolsConfig();
                    }
                    return true;
                } else if (id == R.id.action_play) {
                    // Pass-through lookups into the Simulator tab's inflated page: the
                    // views live in carsenal_sim.xml (held by CarsenalSimFragment's own
                    // binding), so the host reaches them through the pager's children and
                    // null-guards them while the page has no view yet.
                    Button runICSIM = rootView.findViewById(R.id.run_icsim);
                    if (runICSIM != null) runICSIM.performClick(); // reuse existing listener
                    return true;
                } else if (id == R.id.action_stop) {
                    Button stopICSIM = rootView.findViewById(R.id.stop_icsim);
                    if (stopICSIM != null) stopICSIM.performClick(); // reuse existing listener
                    return true;
                } else if (id == R.id.action_floating) {
                    Button floatICSIM = rootView.findViewById(R.id.floating_icsim);
                    if (floatICSIM != null) floatICSIM.performClick(); // reuse existing listener
                    return true;
                } else if (id == R.id.action_controller) {
                        FrameLayout controlsContainer = rootView.findViewById(R.id.controls_container);
                        if (controlsContainer != null) {
                            if (controlsContainer.getVisibility() == View.VISIBLE) {
                                controlsContainer.setVisibility(View.GONE);
                            } else {
                                controlsContainer.setVisibility(View.VISIBLE);
                            }
                        }
                        return true;
                } else {
                    return false;
                }
            }

        }, getViewLifecycleOwner());

        return rootView;
    }

    // First Setup
    public void SetupDialog() {
        sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle("Welcome to CARsenal!");
        builder.setMessage("This seems to be the first run. Install the CAN tools?");
        builder.setPositiveButton("Install", (dialog, which) -> {
            RunSetup();
            sharedpreferences.edit().putBoolean("carsenal_setup_done", true).apply();
        });
        builder.setNegativeButton("Disable message", (dialog, which) -> {
            dialog.dismiss();
            sharedpreferences.edit().putBoolean("carsenal_setup_done", true).apply();
        });
        builder.show();
    }

    // Documentation item
    public void RunDocumentation() {
        String url = "https://www.kali.org/docs/nethunter/nethunter-carsenal/";
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        activity.startActivity(intent);
    }

    // Setup item
    public void RunSetup() {
        Log.d(TAG, "RunSetup called");
        sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        Log.i(TAG, "Running setup commands");
        String setupCommand = "which wget > /dev/null 2>&1 && wget -qO - https://raw.githubusercontent.com/V0lk3n/NetHunter-CARsenal/refs/heads/main/carsenal_setup.sh | bash -s setup || curl -s https://raw.githubusercontent.com/V0lk3n/NetHunter-CARsenal/refs/heads/main/carsenal_setup.sh | bash -s setup";
        // Prefer in-app TerminalFragment to save memory; fallback to legacy bridge
        run_cmd_inapp(setupCommand);
        sharedpreferences.edit().putBoolean("carsenal_setup_done", true).apply();
        Log.i(TAG, "Setup initiated");
    }

    // Update item
    public void RunUpdate() {
        Log.d(TAG, "RunUpdate called");
        sharedpreferences = activity.getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);

        Log.i(TAG, "Running update commands");
        String updateCommand = "which wget > /dev/null 2>&1 && wget -qO - https://raw.githubusercontent.com/V0lk3n/NetHunter-CARsenal/refs/heads/main/carsenal_setup.sh | bash -s update || curl -s https://raw.githubusercontent.com/V0lk3n/NetHunter-CARsenal/refs/heads/main/carsenal_setup.sh | bash -s update";
        // Prefer in-app TerminalFragment to save memory; fallback to legacy bridge
        run_cmd_inapp(updateCommand);
        sharedpreferences.edit().putBoolean("carsenal_setup_done", true).apply();
        Log.i(TAG, "Update initiated");
    }

    public void RunAbout() {
        LayoutInflater inflater = LayoutInflater.from(activity);
        CarsenalAboutDialogBinding dialogBinding = CarsenalAboutDialogBinding.inflate(inflater);
        View dialogView = dialogBinding.getRoot();

        dialogBinding.aboutText.setText(HtmlCompat.fromHtml(
                getString(R.string.about_text), HtmlCompat.FROM_HTML_MODE_LEGACY));
        dialogBinding.aboutText.setMovementMethod(LinkMovementMethod.getInstance());

        dialogBinding.creditsText.setText(HtmlCompat.fromHtml(
                getString(R.string.credits_text), HtmlCompat.FROM_HTML_MODE_LEGACY));
        dialogBinding.creditsText.setMovementMethod(LinkMovementMethod.getInstance());

        // Easter egg button setup
        MediaPlayer mediaPlayer = MediaPlayer.create(activity, R.raw.secret_vroom);
        final int[] clickCount = {0};

        dialogBinding.easterEggButton.setOnClickListener(v -> {
            clickCount[0]++;
            if (clickCount[0] == 3) {
                showToast("Hum??? What's up?");
            }
            if (clickCount[0] == 7) {
                mediaPlayer.start();
                clickCount[0] = 0; // reset after playing sound
            }
        });

        // Create a centered title TextView
        TextView titleView = new TextView(activity);
        titleView.setText(R.string.about_carsenal);
        titleView.setGravity(Gravity.CENTER);
        titleView.setTextSize(20);
        titleView.setTypeface(null, Typeface.BOLD);
        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        titleView.setPadding(0, padding, 0, padding);

        new MaterialAlertDialogBuilder(activity, R.style.DialogStyleCompat)
                .setCustomTitle(titleView)
                .setView(dialogView)
                .setNegativeButton("Close", (dialog, id) -> {
                    if (mediaPlayer.isPlaying()) mediaPlayer.stop();
                    mediaPlayer.release();
                    dialog.dismiss();
                })
                .show();
    }

    public static class TabsPagerAdapter extends FragmentStateAdapter {
        public TabsPagerAdapter(@NonNull Fragment fragment) {
            super(fragment);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case 0:
                    return new CarsenalMainFragment();
                case 1:
                    return new CarsenalToolsFragment();
                case 2:
                    return new CarsenalCanusbFragment();
                case 3:
                    return new CarsenalCaribouFragment();
                case 4:
                    return new CarsenalSimFragment();
                default :
                    return new CarsenalMsfFragment();
            }
        }

        @Override
        public int getItemCount() {
            return 6;
        }
    }

    @Nullable
    private <T extends Fragment> T findTabFragment(int position, Class<T> type) {
        Fragment byTag = getChildFragmentManager().findFragmentByTag("f" + position);
        if (type.isInstance(byTag)) return type.cast(byTag);
        for (Fragment child : getChildFragmentManager().getFragments()) {
            if (type.isInstance(child)) return type.cast(child);
        }
        return null;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }
}
