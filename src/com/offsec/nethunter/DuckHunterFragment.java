package com.offsec.nethunter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.SharedPreferences.Editor;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.DuckHunterBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.SharePrefTag;

import java.io.File;
import java.util.HashMap;
import java.util.Objects;

public class DuckHunterFragment extends Fragment {
    private static final String HID_GADGET = "/dev/hidg0";
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final int POSITION_PREVIEW = 1;

    @Nullable
    private DuckHunterBinding binding;

    /** Console memory shared by the conversion (preview tab) and the attack runs. */
    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private static SharedPreferences sharedpreferences;
    private boolean showConvert = false;
    private static final HashMap<String, String> map = new HashMap<>();
    public static String lang = "us";
    private static String[] keyboardLayoutString;
    private String duckyInputFile;
    private String duckyOutputFile;
    private boolean isReceiverRegistered;
    private boolean shouldconvert = true;

    /** Real state of whatever command is in flight; null when idle. */
    @Nullable
    private CommandState.Running activeRun;

    // The in-flight attack step outlives the view (replace()+addToBackStack keeps
    // this instance), so it is held here and re-observed in onCreateView;
    // otherwise activeRun never clears and the run bar stays dead.
    @Nullable
    private LiveData<CommandState> pipelineRun;
    @Nullable
    private Observer<CommandState> pipelineStep;

    private final DuckHuntBroadcastReceiver duckHuntBroadcastReceiver = new DuckHuntBroadcastReceiver();

    public static DuckHunterFragment newInstance(int sectionNumber) {
        DuckHunterFragment fragment = new DuckHunterFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        duckyInputFile = NhPaths.APP_SD_FILES_PATH + "/modules/ducky_in.txt";
        duckyOutputFile = NhPaths.APP_SD_FILES_PATH + "/modules/ducky_out.sh";
        map.put("American English", "us");
        map.put("Turkish", "tr");
        map.put("Swedish", "sv");
        map.put("Slovenian", "si");
        map.put("Russian", "ru");
        map.put("Portuguese", "pt");
        map.put("Norwegian", "no");
        map.put("Croatian", "hr");
        map.put("United Kingdom", "gb");
        map.put("French", "fr");
        map.put("Finland", "fi");
        map.put("Spain", "es");
        map.put("Danish", "dk");
        map.put("German", "de");
        map.put("Candian", "ca");
        map.put("Canadian Multilingual Standard", "cm");
        map.put("Brazil", "br");
        map.put("Belgian", "be");
        map.put("Hungarian", "hu");
        map.put("Swiss German", "ch-de");
        map.put("Italian", "it");
        keyboardLayoutString = map.keySet().toArray(new String[0]);
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = DuckHunterBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext());

        final MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.duck_hunter, menu);
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                if (item.getItemId() == R.id.chooseLanguage) {
                    openLanguageDialog();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        ViewPager2 pager = binding.pagerDuckHunter;
        pager.setAdapter(new TabsPagerAdapter(this));
        pager.setOffscreenPageLimit(1);
        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                showConvert = (position == POSITION_PREVIEW);
                updateRunBarVisibility();
                renderIdleState();
                if (position == POSITION_PREVIEW) {
                    setLang();
                    if (shouldconvert) sendWriteDucky();
                }
            }
        });

        TabLayout tabs = binding.tabsDuckHunter;
        new TabLayoutMediator(tabs, pager, (tab, position) -> {
            switch (position) {
                case POSITION_PREVIEW:
                    tab.setText(R.string.nh_duck_tab_preview);
                    break;
                case 2:
                    tab.setText(R.string.nh_duck_tab_bt);
                    break;
                default:
                    tab.setText(R.string.nh_duck_tab_convert);
                    break;
            }
        }).attach();

        binding.duckRunBar.setOnRunListener(this::onRunTapped);
        binding.duckRunBar.setSecondaryListener(consoleBuffer::clear);

        sharedpreferences = requireActivity().getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        if (!sharedpreferences.contains("DuckHunterLanguageIndex")) {
            for (int i = 0; i < keyboardLayoutString.length; i++) {
                if ("us".equals(map.get(keyboardLayoutString[i]))) {
                    sharedpreferences.edit().putInt("DuckHunterLanguageIndex", i).apply();
                    break;
                }
            }
        }

        // Came back mid-attack: pick the step back up (LiveData replays its
        // latest state, including a finish that happened while we were away).
        if (pipelineRun != null && pipelineStep != null) {
            observePipelineStep(pipelineRun, pipelineStep);
        }
        return binding.getRoot();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isReceiverRegistered) {
            ContextCompat.registerReceiver(requireActivity(), duckHuntBroadcastReceiver,
                    new IntentFilter(BuildConfig.APPLICATION_ID + ".SHOULDCONVERT"),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            isReceiverRegistered = true;
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (isReceiverRegistered) {
            requireActivity().unregisterReceiver(duckHuntBroadcastReceiver);
            isReceiverRegistered = false;
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @NonNull
    public CommandConsoleBuffer getConsoleBuffer() {
        return consoleBuffer;
    }

    /** Preview tab signals a conversion start so the run bar stops offering the attack. */
    public void onConversionStarted() {
        if (binding == null || activeRun != null) return;
        binding.duckRunBar.setRunLabel(R.string.duckConvertAttack);
        binding.duckRunBar.setBusy(true);
        binding.duckRunBar.setRunEnabled(false);
        binding.duckRunBar.setStatus(TechStatus.RUNNING, getString(R.string.nh_duck_converting));
    }

    /** Preview tab signals a conversion result; attack readiness is the output file's existence. */
    public void onConversionFinished() {
        renderIdleState();
    }

    // ---- attack pipeline (RootCommand, state-driven; console narrates each step) ----

    private void onRunTapped() {
        CommandState.Running running = activeRun;
        if (running != null) {
            running.cancel();
            return;
        }
        launchAttack();
    }

    private void launchAttack() {
        if (binding == null || activeRun != null) return;
        renderIdleState();
        if (new File(duckyOutputFile).exists()) {
            startAttack(true);
        }
    }

    /**
     * Runs the converted script as root. On failure with a present-but-locked
     * HID gadget, fixes /dev/hidg* permissions once and retries; every step is
     * narrated in the console and the run bar reflects the command state.
     */
    private void startAttack(boolean allowFixup) {
        consoleBuffer.append("$ sh " + duckyOutputFile);
        // No binding gate here: activeRun must track the command even when the
        // render calls (which guard binding themselves) have nothing to draw.
        observePipelineStep(RootCommand.run(consoleBuffer, "sh " + duckyOutputFile), state -> {
            if (state.isRunning()) {
                activeRun = (CommandState.Running) state;
                renderAttackRunning((CommandState.Running) state);
                return;
            }
            activeRun = null;
            if (state instanceof CommandState.Succeeded) {
                renderAttackFinished();
            } else if (allowFixup && new File(HID_GADGET).exists()) {
                fixHidPermissionsAndRetry();
            } else {
                renderAttackFailed(state.result());
            }
        });
    }

    /**
     * Observes one pipeline step and remembers it until it finishes, so a view
     * recreated mid-attack re-attaches instead of leaving activeRun stuck.
     */
    private void observePipelineStep(LiveData<CommandState> run, Observer<CommandState> step) {
        pipelineRun = run;
        pipelineStep = step;
        run.observe(getViewLifecycleOwner(), state -> {
            if (state == null || pipelineRun != run) return;
            if (!state.isRunning()) {
                pipelineRun = null;
                pipelineStep = null;
            }
            step.onChanged(state);
        });
    }

    private void fixHidPermissionsAndRetry() {
        if (binding == null) return;
        consoleBuffer.append(getString(R.string.nh_duck_attack_fix_perms));
        binding.duckRunBar.setBusy(true);
        binding.duckRunBar.setRunEnabled(false);
        binding.duckRunBar.setStatus(TechStatus.RUNNING, getString(R.string.nh_duck_attack_fix_perms));
        observePipelineStep(RootCommand.run(consoleBuffer, "chmod 666 /dev/hidg*"), state -> {
            if (state.isRunning()) return;
            if (state instanceof CommandState.Succeeded) {
                consoleBuffer.append(getString(R.string.nh_duck_attack_retry));
                startAttack(false);
            } else {
                renderAttackFailed(state.result());
            }
        });
    }

    private void renderAttackRunning(CommandState.Running running) {
        if (binding == null) return;
        binding.duckRunBar.setRunLabel(R.string.btn_stop);
        binding.duckRunBar.setBusy(false);
        binding.duckRunBar.setRunEnabled(true);
        binding.duckRunBar.setStatus(TechStatus.RUNNING, getString(running.cancelRequested()
                ? R.string.nh_duck_attack_stopping : R.string.nh_duck_attack_running));
    }

    private void renderAttackFinished() {
        if (binding == null) return;
        consoleBuffer.append(getString(R.string.nh_duck_attack_finished));
        binding.duckRunBar.setBusy(false);
        binding.duckRunBar.setStatus(TechStatus.ON, getString(R.string.nh_duck_attack_finished));
        binding.duckRunBar.setRunLabel(R.string.duckConvertAttack);
        binding.duckRunBar.setRunEnabled(true);
    }

    private void renderAttackFailed(@Nullable CommandResult result) {
        if (binding == null) return;
        String failure;
        if (!new File(HID_GADGET).exists()) {
            failure = getString(R.string.nh_duck_attack_no_hid);
        } else {
            failure = result != null ? result.describeFailure() : "";
        }
        consoleBuffer.append(failure);
        binding.duckRunBar.setBusy(false);
        binding.duckRunBar.setStatus(TechStatus.ERROR, failure);
        binding.duckRunBar.setRunLabel(R.string.duckConvertAttack);
        binding.duckRunBar.setRunEnabled(true);
    }

    /** Idle run bar state from real signals: no command in flight, script file present or not. */
    private void renderIdleState() {
        if (binding == null || activeRun != null) return;
        boolean ready = new File(duckyOutputFile).exists();
        binding.duckRunBar.setRunLabel(R.string.duckConvertAttack);
        binding.duckRunBar.setBusy(false);
        binding.duckRunBar.setRunEnabled(ready);
        if (ready) {
            binding.duckRunBar.setStatus(TechStatus.OFF, getString(R.string.nh_ui_runbar_idle));
        } else {
            binding.duckRunBar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_duck_attack_no_script));
        }
    }

    private void updateRunBarVisibility() {
        if (binding == null) return;
        binding.duckRunBar.setVisibility(showConvert ? View.VISIBLE : View.GONE);
    }

    // ---- language picker ----

    private static void setLang() {
        int keyboardLayoutIndex = sharedpreferences.getInt("DuckHunterLanguageIndex", 0);
        lang = map.get(keyboardLayoutString[keyboardLayoutIndex]);
    }

    private void openLanguageDialog() {
        int keyboardLayoutIndex = sharedpreferences.getInt("DuckHunterLanguageIndex", 0);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_duck_language_title);
        builder.setSingleChoiceItems(keyboardLayoutString, keyboardLayoutIndex, (dialog, which) -> {
            Editor editor = sharedpreferences.edit();
            editor.putInt("DuckHunterLanguageIndex", which);
            editor.putString(SharePrefTag.DUCKHUNTER_LANG_SHAREPREF_TAG, map.get(keyboardLayoutString[which]));
            editor.apply();
        });
        builder.setPositiveButton(android.R.string.ok, (dialog, which) -> {
            if (binding == null) return;
            if (binding.pagerDuckHunter.getCurrentItem() == POSITION_PREVIEW) {
                setLang();
                sendWriteDucky();
            }
        });
        builder.show();
    }

    private void sendWriteDucky() {
        Context activity = getActivity();
        if (activity == null) return;
        activity.sendBroadcast(new Intent()
                .putExtra("ACTION", "WRITEDUCKY")
                .setAction(BuildConfig.APPLICATION_ID + ".WRITEDUCKY")
                .setPackage(activity.getPackageName()));
    }

    public class TabsPagerAdapter extends FragmentStateAdapter {
        TabsPagerAdapter(@NonNull Fragment fragment) { super(fragment); }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            switch (position) {
                case POSITION_PREVIEW:
                    return DuckHunterPreviewFragment.newInstance(duckyInputFile, duckyOutputFile);
                case 2:
                    return new BtDuckyFragment();
                default:
                    return DuckHunterConvertFragment.newInstance(duckyInputFile);
            }
        }

        @Override
        public int getItemCount() { return 3; }
    }

    public class DuckHuntBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            String extra = intent != null ? intent.getStringExtra("ACTION") : null;
            if (Objects.equals(extra, "SHOULDCONVERT")) {
                shouldconvert = intent.getBooleanExtra("SHOULDCONVERT", true);
            }
        }
    }
}
