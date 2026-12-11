package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.SetBinding;
import com.offsec.nethunter.databinding.SetMainBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;
import com.offsec.nethunter.utils.WatchUi;

import java.io.File;
import java.lang.reflect.Method;
import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.List;

public class SETFragment extends Fragment {
    protected SharedPreferences sharedpreferences;
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String PREF_SETUP_DONE = "set_setup_done";
    private static final String SET_DIR = "/root/setoolkit";
    private MenuProvider menuProvider;
    private SetBinding binding;


    public static SETFragment newInstance(int sectionNumber) {
        SETFragment fragment = new SETFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sharedpreferences = requireContext().getSharedPreferences("com.offsec.nethunter", Context.MODE_PRIVATE);
        // idempotent; the shared runner backs the template commands below
        RootCommand.init(requireContext());
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = SetBinding.inflate(inflater, container, false);
        TabsPagerAdapter tabsPagerAdapter = new TabsPagerAdapter(this);
        binding.pagerSet.setAdapter(tabsPagerAdapter);
        binding.pagerSet.setOffscreenPageLimit(3);
        binding.pagerSet.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                if (isAdded()) {
                    requireActivity().invalidateOptionsMenu();
                }
            }
        });
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        if (!(this instanceof MainFragment)) {
            MenuHost menuHost = requireActivity();
            menuProvider = new MenuProvider() {
                @Override
                public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
                    menuInflater.inflate(R.menu.set, menu);
                }
                @Override
                public boolean onMenuItemSelected(@NonNull MenuItem item) {
                    int id = item.getItemId();
                    if (id == R.id.setup) { RunSetup(); return true; }
                    if (id == R.id.update) { RunUpdate(); return true; }
                    return false;
                }
            };
            menuHost.addMenuProvider(menuProvider, getViewLifecycleOwner(), Lifecycle.State.RESUMED);
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
        // addMenuProvider with the view lifecycle owner already removes it; this
        // belt guards hosts that missed it without crashing on a detached host
        if (menuProvider != null) {
            Activity host = getActivity();
            if (host instanceof MenuHost) ((MenuHost) host).removeMenuProvider(menuProvider);
            menuProvider = null;
        }
    }

    public void SetupDialog() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat);
        builder.setTitle(R.string.nh_set_dialog_title);
        builder.setMessage(R.string.nh_set_dialog_message);
        builder.setPositiveButton(R.string.nh_set_dialog_install, (dialog, which) -> {
            RunSetup();
            sharedpreferences.edit().putBoolean(PREF_SETUP_DONE, true).apply();
        });
        builder.show();
    }

    public void RunSetup() {
        String cmd = "if [ -d " + SET_DIR + " ]; then echo '" + getString(R.string.nh_set_cmd_installed)
                + "'; else git clone https://github.com/yesimxev/social-engineer-toolkit " + SET_DIR
                + " && echo '" + getString(R.string.nh_set_cmd_install_done) + "'; fi";
        run_cmd_inapp(cmd);
        sharedpreferences.edit().putBoolean(PREF_SETUP_DONE, true).apply();
    }

    public void RunUpdate() {
        String cmd = "if [ -d " + SET_DIR + " ]; then cd " + SET_DIR + " && git pull; fi";
        run_cmd_inapp(cmd);
        sharedpreferences.edit().putBoolean(PREF_SETUP_DONE, true).apply();
    }

    public static class TabsPagerAdapter extends FragmentStateAdapter {
        TabsPagerAdapter(@NonNull Fragment fragment) { super(fragment); }
        @NonNull @Override public Fragment createFragment(int position) { return new MainFragment(); }
        @Override public int getItemCount() { return 1; }
    }

    public static class MainFragment extends SETFragment {
        private SetMainBinding binding;
        private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();

        private String selected_template;   // null until a template chip is picked (empty state)
        private String template_src;
        private String template_tempfile;
        private int subject_pattern_res;
        private boolean commandInFlight;

        @Override
        public View onCreateView(LayoutInflater inflater, ViewGroup container,
                                 Bundle savedInstanceState) {
            binding = SetMainBinding.inflate(inflater, container, false);
            return binding.getRoot();
        }

        @SuppressLint("SetJavaScriptEnabled")
        @Override
        public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);

            // First run: offer the one-time setup (clones SET into the chroot)
            if (!sharedpreferences.getBoolean(PREF_SETUP_DONE, false))
                SetupDialog();

            configurePreview(binding.mybrowser);
            binding.setEmpty.setDetail(getString(R.string.nh_set_empty_detail));
            binding.setConsole.attachTo(consoleBuffer);

            // setoolkit is interactive: Launch routes to the in-app terminal
            binding.setRunbar.setOnRunListener(() -> run_cmd_inapp(
                    "echo -ne \"\\033]0;SET\\007\" && clear;cd " + SET_DIR + " && ./setoolkit"));

            // Template picker: single-select chips; unchecking returns to the empty state
            binding.setTemplateChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
                if (checkedIds.isEmpty()) {
                    clearTemplateSelection();
                } else if (checkedIds.get(0) == R.id.set_chip_messenger) {
                    selectTemplate(getString(R.string.nh_set_template_messenger),
                            "set-messenger.html", R.string.nh_set_subject_messenger);
                } else if (checkedIds.get(0) == R.id.set_chip_facebook) {
                    selectTemplate(getString(R.string.nh_set_template_facebook),
                            "set-facebook.html", R.string.nh_set_subject_facebook);
                } else if (checkedIds.get(0) == R.id.set_chip_twitter) {
                    selectTemplate(getString(R.string.nh_set_template_twitter),
                            "set-twitter.html", R.string.nh_set_subject_twitter);
                }
            });

            binding.setApply.setOnClickListener(v -> applyTemplateChanges(false));
            binding.setReset.setOnClickListener(v -> loadTemplateSource());
            binding.setSave.setOnClickListener(v -> applyTemplateChanges(true));

            if (WatchUi.isWatch(requireContext())) stackActionsForWatch();

            updateTemplateActions();
        }

        @Override
        public void onResume() {
            super.onResume();
            // returning from the terminal after setup: re-read the real state
            if (binding != null) probeInstallState();
        }

        @Override
        public void onDestroyView() {
            binding = null;
            super.onDestroyView();
        }

        private void configurePreview(WebView myBrowser) {
            WebSettings ws = myBrowser.getSettings();
            ws.setAllowFileAccess(true);
            ws.setAllowContentAccess(true);
            ws.setDomStorageEnabled(true);
            ws.setLoadsImagesAutomatically(true);
            ws.setJavaScriptEnabled(true);
            // Avoid direct calls to deprecated APIs; invoke via reflection if available
            enableFileUrlAccess(ws);
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
            myBrowser.setWebViewClient(new WebViewClient());
        }

        private void enableFileUrlAccess(WebSettings settings) {
            try {
                Method m1 = WebSettings.class.getMethod("setAllowFileAccessFromFileURLs", boolean.class);
                m1.setAccessible(true);
                m1.invoke(settings, true);
            } catch (Throwable ignored) { }
            try {
                Method m2 = WebSettings.class.getMethod("setAllowUniversalAccessFromFileURLs", boolean.class);
                m2.setAccessible(true);
                m2.invoke(settings, true);
            } catch (Throwable ignored) { }
        }

        private void selectTemplate(String name, String tempfile, int subjectRes) {
            selected_template = name;
            template_tempfile = tempfile;
            template_src = NhPaths.APP_SD_FILES_PATH + "/configs/" + tempfile;
            subject_pattern_res = subjectRes;
            syncSubjectFromName();
            binding.setEmpty.setVisibility(View.GONE);
            binding.mybrowser.setVisibility(View.VISIBLE);
            loadTemplateSource();
            updateTemplateActions();
        }

        private void clearTemplateSelection() {
            selected_template = null;
            template_src = null;
            template_tempfile = null;
            binding.setEmpty.setVisibility(View.VISIBLE);
            binding.mybrowser.setVisibility(View.INVISIBLE);
            updateTemplateActions();
        }

        private void syncSubjectFromName() {
            CharSequence name = binding.setName.getText();
            binding.setSubject.setText(MessageFormat.format(getString(subject_pattern_res), name));
        }

        private void updateTemplateActions() {
            boolean ready = selected_template != null && !commandInFlight;
            binding.setApply.setEnabled(ready);
            binding.setReset.setEnabled(ready);
            binding.setSave.setEnabled(ready);
        }

        // Prefer external storage file; if not readable (scoped storage), fall back to bundled asset
        private void loadTemplateSource() {
            if (selected_template == null || binding == null) return;
            binding.mybrowser.clearCache(true);
            File f = new File(template_src);
            if (f.canRead()) {
                binding.mybrowser.loadUrl("file://" + template_src);
            } else {
                binding.mybrowser.loadUrl("file:///android_asset/nh_files/configs/" + template_tempfile);
                NhPaths.showMessage(requireContext(), getString(R.string.nh_set_preview_bundled));
            }
        }

        /**
         * Copies the template to storage and applies the link/name/picture
         * substitutions through the shared root runner, never on the UI thread.
         * thenSave chains the chroot-side write into the SET templates folder
         * after the substitutions finished, so the file is never read half-written.
         */
        private void applyTemplateChanges(boolean thenSave) {
            if (selected_template == null || binding == null || commandInFlight) return;
            final String template_path = NhPaths.SD_PATH + "/" + template_tempfile;

            syncSubjectFromName();
            String phish_link = binding.setLink.getText().toString();
            String phish_name = binding.setName.getText().toString();
            String phish_pic = binding.setPic.getText().toString();

            List<String> cmds = new ArrayList<>();
            cmds.add("cp " + ShellExecuter.shellEscape(template_src) + " " + ShellExecuter.shellEscape(NhPaths.SD_PATH));
            if (!phish_link.isEmpty()) {
                // Escape the link for use as a sed replacement string (no shell injection).
                // In sed 's/pattern/replacement/g' the replacement needs & / and \ escaped.
                String escapedLink = phish_link
                        .replace("\\", "\\\\")
                        .replace("&", "\\&")
                        .replace("/", "\\/");
                cmds.add("sed -i 's/https\\:\\/\\/www.google.com/" + escapedLink + "/g' " + ShellExecuter.shellEscape(template_path));
            }
            if (!phish_name.isEmpty()) {
                String escapedName = phish_name
                        .replace("\\", "\\\\")
                        .replace("&", "\\&");
                cmds.add("sed -i 's/E Corp/" + escapedName + "/g' " + ShellExecuter.shellEscape(template_path));
            }
            if (!phish_pic.isEmpty()) {
                // Escape the pic URL for use inside a double-quoted sed replacement
                String escapedPic = phish_pic
                        .replace("\\", "\\\\")
                        .replace("\"", "\\\"")
                        .replace("&", "\\&")
                        .replace("|", "\\|");
                cmds.add("sed -i \"s|id=\\\"set\\\".*|id=\\\"set\\\" src=\\\"" + escapedPic + "\\\" width=\\\"72\\\">|\" " + ShellExecuter.shellEscape(template_path));
            }

            commandInFlight = true;
            updateTemplateActions();
            consoleBuffer.clear();
            binding.setConsole.setVisibility(View.VISIBLE);
            binding.setRunbar.setBusy(true);
            binding.setRunbar.setStatusText(getString(thenSave
                    ? R.string.nh_set_status_saving : R.string.nh_set_status_applying));

            RootCommand.run(consoleBuffer, cmds.toArray(new String[0]))
                    .observe(getViewLifecycleOwner(), state ->
                            onPipelineState(state, thenSave, template_path));
        }

        private void onPipelineState(CommandState state, boolean thenSave, String template_path) {
            if (binding == null || state.isRunning()) return;
            commandInFlight = false;
            updateTemplateActions();
            binding.setRunbar.setBusy(false);

            if (state instanceof CommandState.Succeeded) {
                if (thenSave) {
                    saveToToolkit(template_path);
                } else {
                    binding.setRunbar.setStatus(TechStatus.ON, getString(R.string.nh_set_status_applied));
                    binding.mybrowser.clearCache(true);
                    binding.mybrowser.loadUrl("file://" + template_path);
                }
            } else {
                reportFailure(state.result());
            }
        }

        /**
         * Writes the finished page as /root/setoolkit/src/templates/&lt;Template&gt;.template
         * inside the chroot; success and failure come from the runner, not a toast.
         */
        private void saveToToolkit(String template_path) {
            String template_final = SET_DIR + "/src/templates/" + selected_template + ".template";
            // single quotes are the only character that can escape the echo wrapper
            String escaped_subject = binding.setSubject.getText().toString().replace("'", "'\\''");
            String cmd = "echo 'SUBJECT=\"" + escaped_subject + "\"' > " + template_final +
                    " && echo 'HTML=\"' >> " + template_final +
                    " && cat " + template_path + " >> " + template_final +
                    " && echo '\\nEND\"' >> " + template_final;

            commandInFlight = true;
            updateTemplateActions();
            binding.setRunbar.setBusy(true);
            binding.setRunbar.setStatusText(getString(R.string.nh_set_status_saving));

            RootCommand.runChroot(consoleBuffer, cmd).observe(getViewLifecycleOwner(), state -> {
                if (binding == null || state.isRunning()) return;
                commandInFlight = false;
                updateTemplateActions();
                binding.setRunbar.setBusy(false);
                if (state instanceof CommandState.Succeeded) {
                    binding.setRunbar.setStatus(TechStatus.ON, getString(R.string.nh_set_status_saved));
                } else {
                    reportFailure(state.result());
                }
            });
        }

        private void reportFailure(@Nullable CommandResult result) {
            // no false success: stderr tail lands in the console, status goes red
            String failure = result != null ? result.describeFailure()
                    : getString(R.string.nh_ui_error_title);
            consoleBuffer.append(failure);
            binding.setConsole.setVisibility(View.VISIBLE);
            binding.setRunbar.setStatus(TechStatus.ERROR, failure);
        }

        /** Reads whether SET is actually installed in the chroot; refreshes on resume. */
        private void probeInstallState() {
            if (binding == null) return;
            binding.setInstallStatus.setStatus(TechStatus.UNKNOWN);
            RootCommand.runChroot("if [ -d " + SET_DIR + " ]; then echo 1; else echo 0; fi")
                    .observe(getViewLifecycleOwner(), state -> {
                        if (binding == null) return;
                        if (state instanceof CommandState.Succeeded
                                && state.result() != null && state.result().stdout.trim().equals("1")) {
                            binding.setInstallStatus.setStatus(TechStatus.ON,
                                    getString(R.string.nh_set_install_present));
                        } else if (state instanceof CommandState.Succeeded) {
                            binding.setInstallStatus.setStatus(TechStatus.OFF,
                                    getString(R.string.nh_set_install_missing));
                        } else if (!(state instanceof CommandState.Running)) {
                            // chroot unreachable: report unknown rather than lying
                            binding.setInstallStatus.setStatus(TechStatus.UNKNOWN);
                        }
                    });
        }

        private void stackActionsForWatch() {
            // round screen: stacked centered buttons, not a squeezed row (WATCH.md)
            binding.setActions.setOrientation(LinearLayout.VERTICAL);
            int gap = requireContext().getResources().getDimensionPixelSize(R.dimen.system_space_sm);
            for (int i = 0; i < binding.setActions.getChildCount(); i++) {
                View child = binding.setActions.getChildAt(i);
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                lp.weight = 0;
                lp.topMargin = i == 0 ? 0 : gap;
                child.setLayoutParams(lp);
            }
        }
    }

    ////
    // Bridge side functions
    ////

    public void run_cmd_inapp(String cmd) {
        // Prefer in-app TerminalFragment to save memory
        if (getActivity() instanceof AppCompatActivity) {
            AppCompatActivity app = (AppCompatActivity) getActivity();
            TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
            app.getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.container, tf)
                    .addToBackStack(null)
                    .commitAllowingStateLoss();
        } else {
            // Fallback to legacy bridge if fragment manager is unavailable
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
            if (isAdded()) {
                requireActivity().startActivity(intent);
            }
        }
    }
}
