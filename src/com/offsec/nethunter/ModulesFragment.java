package com.offsec.nethunter;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.appcompat.widget.SearchView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.MenuProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.databinding.ModuleListItemBinding;
import com.offsec.nethunter.databinding.ModulesBinding;
import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import com.offsec.nethunter.utils.TechToast;

/**
 * Kernel module manager: scan a directory tree for .ko files, show real
 * lsmod state per row, tap a row to insmod/rmmod it (modprobe fallback),
 * long-press for modinfo. Boot auto-load switches write the prefs
 * BootReceiver reads. All root I/O goes through the shared RootCommand
 * runner; row state comes from re-probed lsmod output, never from UI text.
 */
public class ModulesFragment extends Fragment implements MenuProvider {
    public static final String TAG = "ModulesFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    private static final String PREFS = "com.offsec.nethunter";
    private static final String KEY_LAST_PATH = "last_modulespath";
    private static final String KEY_FAULTY_CHECK = "enable_faulty_check";
    private static final String KEY_AUTOLOAD_PREFIX = "autoload_";
    private static final String LSMOD_NAMES = "lsmod | cut -d' ' -f1";

    @Nullable
    private ModulesBinding binding;
    @Nullable
    private SearchView searchView;
    @Nullable
    private SharedPreferences prefs;
    @Nullable
    private ModuleListAdapter adapter;

    private final List<String> currentModules = new ArrayList<>();
    private final Map<String, Boolean> moduleStates = new HashMap<>();
    private final Set<String> failedModules = new HashSet<>();
    @Nullable
    private String busyModule;
    // 0: alphabetical, 1: reverse
    private int currentSortOrder = 0;
    @StringRes
    private int listLabelRes = R.string.modules_available_modules;

    // last copy the empty view showed, restored when a search query is cleared
    private String emptyTitle = "";
    @Nullable
    private String emptyDetail;
    private boolean emptyErrorTone;
    private boolean emptyRetry;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                for (Map.Entry<String, Boolean> entry : result.entrySet()) {
                    Log.d(TAG, "Permission " + entry.getKey() + ": " + (entry.getValue() ? "granted" : "denied"));
                }
            });

    public static ModulesFragment newInstance(int sectionNumber) {
        ModulesFragment fragment = new ModulesFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        logMissingPermissions();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = ModulesBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext());
        prefs = requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        // use the last scanned path, if there was one
        String lastPath = prefs.getString(KEY_LAST_PATH, "");
        if (!lastPath.isEmpty()) binding.modulesPath.setText(lastPath);

        binding.refresh.setOnClickListener(v -> scanModules());
        binding.lsmod.setOnClickListener(v -> listLoadedModules());
        binding.modulesPathLayout.setEndIconOnClickListener(v -> copyModulesPath());
        binding.modulesEmpty.setRetryListener(this::scanModules);
        binding.modulesList.setEmptyView(binding.modulesEmpty);
        // the empty state pins under the list header now (centered gravity is
        // gone in XML); drop its own top padding so it sits flush there
        binding.modulesEmpty.setPadding(binding.modulesEmpty.getPaddingLeft(), 0,
                binding.modulesEmpty.getPaddingRight(), binding.modulesEmpty.getPaddingBottom());

        binding.modulesList.setOnItemClickListener((parent, view, position, id) -> {
            Object item = parent.getItemAtPosition(position);
            if (item != null) beginToggle(item.toString());
        });
        binding.modulesList.setOnItemLongClickListener((parent, view, position, id) -> {
            Object item = parent.getItemAtPosition(position);
            if (item == null) return true;
            showModuleActions(item.toString());
            return true;
        });

        // edge-to-edge: keep the last rows above the gesture/nav area
        ViewCompat.setOnApplyWindowInsetsListener(binding.modulesList, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    getResources().getDimensionPixelSize(R.dimen.system_space_sm) + bars.bottom);
            return insets;
        });

        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        requireActivity().addMenuProvider(this, getViewLifecycleOwner());
        // setAccessibilityHeading is API 28, not 26 (TechCardView idiom)
        if (Build.VERSION.SDK_INT >= 28 && binding != null) {
            binding.modulesListLabel.setAccessibilityHeading(true);
        }
        applyEmptyCopy(getString(R.string.nh_mod_loading), null, false, false);
        // open with the real lsmod state; the path scan stays a manual action
        listLoadedModules();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        searchView = null;
        super.onDestroyView();
    }

    // ---------- Options menu ----------

    @Override
    public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater menuInflater) {
        menuInflater.inflate(R.menu.modules_menu, menu);
        MenuItem faultyItem = menu.findItem(R.id.action_enable_faulty_check);
        if (faultyItem != null) faultyItem.setChecked(faultyCheckEnabled());

        MenuItem searchItem = menu.findItem(R.id.action_search);
        SearchView search = searchItem != null ? (SearchView) searchItem.getActionView() : null;
        if (search != null) {
            searchView = search;
            search.setQueryHint(getString(R.string.nh_mod_search_hint));
            search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
                @Override
                public boolean onQueryTextSubmit(String query) {
                    return false;
                }

                @Override
                public boolean onQueryTextChange(String newText) {
                    if (binding == null) return true;
                    if (binding.modulesList.getAdapter() instanceof ArrayAdapter) {
                        ((ArrayAdapter<?>) binding.modulesList.getAdapter()).getFilter().filter(newText);
                    }
                    if (newText == null || newText.trim().isEmpty()) renderEmptyCopy();
                    else renderSearchEmptyCopy();
                    return true;
                }
            });
        }
    }

    @Override
    public boolean onMenuItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();

        if (id == R.id.action_sort) {
            showSortDialog();
            return true;
        } else if (id == R.id.action_enable_faulty_check) {
            if (prefs != null) {
                boolean checked = !item.isChecked();
                item.setChecked(checked);
                prefs.edit().putBoolean(KEY_FAULTY_CHECK, checked).apply();
            }
            return true;
        }
        return false;
    }

    private void showSortDialog() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_mod_sort_title)
                .setItems(R.array.sort_options, (dialog, which) -> {
                    currentSortOrder = which;
                    applySort();
                })
                .show();
    }

    /** Sorts the current list in place; a fresh adapter keeps search and sort from fighting. */
    private void applySort() {
        if (currentSortOrder == 1) {
            Collections.sort(currentModules, Collections.reverseOrder(String.CASE_INSENSITIVE_ORDER));
        } else {
            Collections.sort(currentModules, String.CASE_INSENSITIVE_ORDER);
        }
        if (binding == null) return;
        setListAdapter(listLabelRes);
    }

    // ---------- Listing flows (RootCommand, state from the terminal result) ----------

    /** Scans the configured path for .ko files and cross-checks each against lsmod. */
    private void scanModules() {
        if (binding == null) return;
        String rawPath = binding.modulesPath.getText().toString();
        String sanitized = sanitizePath(rawPath);
        if ("/proc".equals(sanitized) || "/".equals(sanitized)) {
            showErrorState(getString(R.string.nh_mod_err_not_allowed));
            return;
        }
        if (prefs != null) prefs.edit().putString(KEY_LAST_PATH, rawPath).apply();
        setScanning(true);

        onDone(RootCommand.run("test -d " + sanitized), result -> {
            if (result.isSuccess()) {
                findModulesIn(sanitized);
                return;
            }
            // exit 1 with no stderr is simply "not a directory"; anything else is a real failure
            if (result.stderr.trim().isEmpty()) {
                showErrorState(getString(R.string.nh_mod_err_not_exists, sanitized));
            } else {
                showErrorState(result.describeFailure());
            }
        });
    }

    private void findModulesIn(String sanitizedPath) {
        onDone(RootCommand.run("find " + sanitizedPath
                        + " -type f -name '*.ko' -printf '%f\\n' | sed 's/\\.ko$//1'"),
                result -> {
                    if (!result.isSuccess()) {
                        showErrorState(result.describeFailure());
                        return;
                    }
                    List<String> modules = new ArrayList<>();
                    for (String line : result.stdout.split("\n")) {
                        String name = line.trim();
                        if (!name.isEmpty()) modules.add(name);
                    }
                    if (modules.isEmpty()) {
                        setScanning(false);
                        currentModules.clear();
                        installAdapter();
                        applyEmptyCopy(getString(R.string.nh_mod_empty_no_modules),
                                getString(R.string.nh_mod_empty_no_modules_detail), false, true);
                        return;
                    }
                    probeStatesThenShow(modules, R.string.modules_available_modules);
                });
    }

    /** Lists only what the kernel reports as loaded right now. */
    private void listLoadedModules() {
        if (binding == null) return;
        setScanning(true);
        onDone(RootCommand.run(LSMOD_NAMES), result -> {
            if (!result.isSuccess()) {
                showErrorState(result.describeFailure());
                return;
            }
            Set<String> loaded = parseLoaded(result.stdout);
            if (loaded.isEmpty()) {
                setScanning(false);
                currentModules.clear();
                installAdapter();
                applyEmptyCopy(getString(R.string.nh_mod_empty_none_loaded),
                        getString(R.string.nh_mod_empty_none_loaded_detail), false, false);
                return;
            }
            probeStatesThenShow(new ArrayList<>(loaded), R.string.nh_mod_list_loaded);
        });
    }

    /** One more lsmod run, then the adapter: state is what the kernel says, not what we hoped. */
    private void probeStatesThenShow(List<String> modules, @StringRes int labelRes) {
        onDone(RootCommand.run(LSMOD_NAMES), result -> {
            if (!result.isSuccess()) {
                showErrorState(result.describeFailure());
                return;
            }
            Set<String> loaded = parseLoaded(result.stdout);
            moduleStates.clear();
            for (String module : modules) moduleStates.put(module, loaded.contains(module));
            failedModules.clear();
            busyModule = null;
            currentModules.clear();
            currentModules.addAll(modules);
            setScanning(false);
            setListAdapter(labelRes);
        });
    }

    // ---------- Toggle flow (row tap: insmod / rmmod with modprobe fallback) ----------

    private void beginToggle(String moduleName) {
        if (binding == null || busyModule != null) return;
        if (!ShellExecuter.isValidModuleName(moduleName)) {
            failedModules.add(moduleName);
            notifyRowsChanged();
            showMonoDialog(moduleName, getString(R.string.nh_mod_invalid_name, moduleName));
            return;
        }
        busyModule = moduleName;
        failedModules.remove(moduleName);
        notifyRowsChanged();
        Log.d(TAG, "Toggling module: " + moduleName);

        onDone(RootCommand.run(LSMOD_NAMES), result -> {
            if (!result.isSuccess()) {
                finishToggle(moduleName, result, false);
                return;
            }
            if (parseLoaded(result.stdout).contains(moduleName)) {
                onDone(RootCommand.run("rmmod " + moduleName),
                        unloadResult -> finishToggle(moduleName, unloadResult, false));
            } else {
                loadModule(moduleName);
            }
        });
    }

    private void loadModule(String moduleName) {
        onDone(RootCommand.run(moduleFindCommand(moduleName)), result -> {
            if (!result.isSuccess()) {
                finishToggle(moduleName, result, true);
                return;
            }
            String modulePath = result.stdout.trim();
            if (modulePath.isEmpty() || modulePath.contains("\n")) {
                busyModule = null;
                failedModules.add(moduleName);
                notifyRowsChanged();
                showMonoDialog(moduleName, getString(R.string.nh_mod_not_found_structure));
                return;
            }
            onDone(RootCommand.run("insmod " + ShellExecuter.shellEscape(modulePath)),
                    insmodResult -> {
                        if (insmodResult.isSuccess()) {
                            finishToggle(moduleName, insmodResult, true);
                            return;
                        }
                        Log.d(TAG, "insmod failed, falling back to modprobe: " + insmodResult.stderrTail());
                        onDone(RootCommand.run("modprobe -d "
                                        + ShellExecuter.shellEscape(sanitizedModulesPath()
                                        + "/" + System.getProperty("os.version")) + " " + moduleName),
                                modprobeResult -> finishToggle(moduleName, modprobeResult, true));
                    });
        });
    }

    /** The command ended: re-probe lsmod so the row chip reflects the kernel, not our intent. */
    private void finishToggle(String moduleName, CommandResult result, boolean loadAttempt) {
        if (result.isSuccess()) {
            Log.d(TAG, "Module toggle succeeded: " + moduleName);
        } else {
            busyModule = null;
            failedModules.add(moduleName);
            notifyRowsChanged();
            showToggleFailure(moduleName, result, loadAttempt);
        }
        reprobeStates(moduleName, result.isSuccess());
    }

    private void reprobeStates(String moduleName, boolean attemptSucceeded) {
        onDone(RootCommand.run(LSMOD_NAMES), result -> {
            busyModule = null;
            if (!result.isSuccess()) {
                failedModules.add(moduleName);
                notifyRowsChanged();
                return;
            }
            Set<String> loaded = parseLoaded(result.stdout);
            moduleStates.clear();
            for (String module : currentModules) moduleStates.put(module, loaded.contains(module));
            if (attemptSucceeded) failedModules.remove(moduleName);
            notifyRowsChanged();
        });
    }

    private void showToggleFailure(String moduleName, CommandResult result, boolean loadAttempt) {
        if (binding == null || !isAdded()) return;
        // the faulty-module pref keeps the dmesg check in-app instead of routing to a terminal
        if (loadAttempt && faultyCheckEnabled()) {
            checkFaultyModule(moduleName);
            return;
        }
        showMonoDialog(getString(R.string.nh_mod_failed_title, moduleName), result.describeFailure());
    }

    private void checkFaultyModule(String moduleName) {
        onDone(RootCommand.run("dmesg | tail -n 20"), result -> {
            if (binding == null || !isAdded()) return;
            String logs = result.isSuccess() ? result.stdout.trim() : "";
            String body = logs.isEmpty()
                    ? getString(R.string.nh_mod_no_logs)
                    : getString(R.string.nh_mod_faulty_logs) + "\n" + logs;
            showMonoDialog(getString(R.string.nh_mod_faulty_title, moduleName), body);
        });
    }

    // ---------- Long-press actions (modinfo / dependencies) ----------

    private void showModuleActions(String moduleName) {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext(), R.style.DialogStyleCompat)
                .setTitle(moduleName)
                .setItems(new CharSequence[] {
                                getString(R.string.nh_mod_longpress_info),
                                getString(R.string.nh_mod_longpress_deps) },
                        (dialog, which) -> {
                            if (which == 0) showModuleInfo(moduleName);
                            else if (which == 1) showModuleDependencies(moduleName);
                        })
                .show();
    }

    private void showModuleInfo(String moduleName) {
        findModulePath(moduleName, modulePath -> {
            if (binding == null || !isAdded()) return;
            if (modulePath.isEmpty()) {
                showMonoDialog(getString(R.string.nh_mod_info_title, moduleName),
                        getString(R.string.nh_mod_not_found, moduleName));
                return;
            }
            onDone(RootCommand.run("modinfo " + ShellExecuter.shellEscape(modulePath)), result -> {
                if (binding == null || !isAdded()) return;
                String body;
                if (result.isSuccess() && !result.stdout.trim().isEmpty()) {
                    body = result.stdout.trim();
                } else if (result.isSuccess()) {
                    body = getString(R.string.nh_mod_no_info, moduleName);
                } else {
                    body = getString(R.string.nh_mod_no_info, moduleName) + "\n" + result.describeFailure();
                }
                showMonoDialog(getString(R.string.nh_mod_info_title, moduleName), body);
            });
        });
    }

    private void showModuleDependencies(String moduleName) {
        findModulePath(moduleName, modulePath -> {
            if (binding == null || !isAdded()) return;
            if (modulePath.isEmpty()) {
                showMonoDialog(getString(R.string.nh_mod_deps_title, moduleName),
                        getString(R.string.nh_mod_not_found, moduleName));
                return;
            }
            onDone(RootCommand.run("modinfo " + ShellExecuter.shellEscape(modulePath) + " | grep depends"),
                    result -> {
                        if (binding == null || !isAdded()) return;
                        String dependencies = result.isSuccess() ? result.stdout.trim() : "";
                        String body = dependencies.isEmpty()
                                ? getString(R.string.nh_mod_no_deps, moduleName)
                                : dependencies;
                        showMonoDialog(getString(R.string.nh_mod_deps_title, moduleName), body);
                    });
        });
    }

    /** Runs the legacy find for a module's .ko file; the callback gets "" when it is nowhere. */
    private void findModulePath(String moduleName, Consumer<String> withPath) {
        onDone(RootCommand.run(moduleFindCommand(moduleName)), result -> {
            String path = result.isSuccess() ? result.stdout.trim() : "";
            if (path.contains("\n")) path = "";
            withPath.accept(path);
        });
    }

    // ---------- Shared plumbing ----------

    /** Observes one run; the consumer gets the terminal result exactly once. */
    private void onDone(@NonNull LiveData<CommandState> run, @NonNull Consumer<CommandResult> onTerminal) {
        run.observe(getViewLifecycleOwner(), state -> {
            if (state.isRunning() || binding == null) return;
            onTerminal.accept(state.result());
        });
    }

    /** Copies the configured scan path (the box's end-icon affordance). */
    private void copyModulesPath() {
        if (binding == null) return;
        String path = binding.modulesPath.getText().toString();
        ClipboardManager clipboard =
                (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.modules_path), path));
        }
        // pre-33 the system shows nothing, so say it ourselves (TechConsoleView law)
        if (Build.VERSION.SDK_INT < 33 && !path.isEmpty()) {
            TechToast.show(requireContext(),
                    getString(R.string.nh_home_copied_to_clipboard, path));
        }
    }

    private String moduleFindCommand(String moduleName) {
        String base = sanitizedModulesPath();
        return "find " + base + " " + base + "/" + System.getProperty("os.version")
                + " -name " + moduleName + ".ko -print -quit";
    }

    private String sanitizedModulesPath() {
        if (binding == null) return "";
        return sanitizePath(binding.modulesPath.getText().toString());
    }

    private static String sanitizePath(String rawPath) {
        return rawPath.replaceAll("[^a-zA-Z0-9/_\\-]", "");
    }

    private static Set<String> parseLoaded(String lsmodNames) {
        Set<String> loaded = new LinkedHashSet<>();
        if (lsmodNames == null) return loaded;
        for (String line : lsmodNames.split("\n")) {
            String name = line.trim();
            if (name.isEmpty() || "Module".equals(name)) continue;
            loaded.add(name);
        }
        return loaded;
    }

    private boolean faultyCheckEnabled() {
        return prefs != null && prefs.getBoolean(KEY_FAULTY_CHECK, true);
    }

    private void setScanning(boolean scanning) {
        if (binding == null) return;
        binding.scanProgress.setVisibility(scanning ? View.VISIBLE : View.GONE);
        binding.refresh.setEnabled(!scanning);
        binding.lsmod.setEnabled(!scanning);
        // loading > empty > content: the skeleton owns the list pane while a
        // root scan runs. Detaching the ListView's empty view must come FIRST:
        // AdapterView treats the list as the empty view's target, and passing
        // null re-shows the list from the stale adapter count, which would
        // otherwise overlay the skeleton with the previous results. Re-attaching
        // on completion re-syncs its visibility against the fresh adapter.
        if (scanning) {
            binding.modulesList.setEmptyView(null);
            binding.modulesEmpty.setVisibility(View.GONE);
            binding.modulesList.setVisibility(View.GONE);
            binding.modulesSkeleton.setVisibility(View.VISIBLE);
        } else {
            binding.modulesList.setVisibility(View.VISIBLE);
            binding.modulesSkeleton.setVisibility(View.GONE);
            binding.modulesList.setEmptyView(binding.modulesEmpty);
        }
    }

    private void setListAdapter(@StringRes int labelRes) {
        if (binding == null) return;
        listLabelRes = labelRes;
        binding.modulesListLabel.setText(labelRes);
        installAdapter();
        clearSearchQuery();
    }

    private void installAdapter() {
        if (binding == null || prefs == null) return;
        adapter = new ModuleListAdapter(new ArrayList<>(currentModules));
        binding.modulesList.setAdapter(adapter);
    }

    private void clearSearchQuery() {
        if (searchView != null && searchView.getQuery().length() > 0) searchView.setQuery("", false);
    }

    private void notifyRowsChanged() {
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    // ---------- Empty / error states ----------

    private void applyEmptyCopy(String title, @Nullable String detail, boolean errorTone, boolean retry) {
        emptyTitle = title;
        emptyDetail = detail;
        emptyErrorTone = errorTone;
        emptyRetry = retry;
        renderEmptyCopy();
    }

    private void renderEmptyCopy() {
        if (binding == null) return;
        binding.modulesEmpty.setTone(emptyErrorTone ? TechEmptyView.TONE_ERROR : TechEmptyView.TONE_EMPTY);
        binding.modulesEmpty.setTitle(emptyTitle);
        binding.modulesEmpty.setDetail(emptyDetail);
        binding.modulesEmpty.showRetry(emptyRetry);
    }

    /** Searching copy replaces the stored copy while a filter yields nothing. */
    private void renderSearchEmptyCopy() {
        if (binding == null) return;
        binding.modulesEmpty.setTone(TechEmptyView.TONE_EMPTY);
        binding.modulesEmpty.setTitle(getString(R.string.nh_mod_search_empty));
        binding.modulesEmpty.setDetail(null);
        binding.modulesEmpty.showRetry(false);
    }

    private void showErrorState(String detail) {
        setScanning(false);
        currentModules.clear();
        installAdapter();
        applyEmptyCopy(getString(R.string.nh_mod_err_path_title), detail, true, true);
    }

    // ---------- Tech dialog with monospace output ----------

    private void showMonoDialog(String title, String body) {
        if (binding == null || !isAdded()) return;
        Context context = requireContext();
        MaterialTextView text = new MaterialTextView(context);
        TextViewCompat.setTextAppearance(text, R.style.Tech_Text_Mono);
        text.setTextIsSelectable(true);
        int pad = getResources().getDimensionPixelSize(R.dimen.system_space_md);
        text.setPadding(pad, pad, pad, pad);

        // cap the dialog so 20 lines of dmesg do not run off the screen
        ScrollView scroller = new ScrollView(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                int max = getResources().getDimensionPixelSize(R.dimen.nh_mod_dialog_scroll_max);
                if (getMeasuredHeight() > max) setMeasuredDimension(getMeasuredWidth(), max);
            }
        };
        scroller.addView(text, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new MaterialAlertDialogBuilder(context, R.style.DialogStyleCompat)
                .setTitle(title)
                .setView(scroller)
                .setPositiveButton(R.string.nh_mod_dialog_close, null)
                .show();
    }

    // ---------- Rows ----------

    /**
     * Same ArrayAdapter data flow the screen always had (the SearchView filter
     * rides on it); rows restyled to the Tech vocabulary. Status chip priority:
     * busy, then failed attempt, then the real lsmod state.
     */
    private class ModuleListAdapter extends ArrayAdapter<String> {
        private final LayoutInflater inflater;

        ModuleListAdapter(List<String> modules) {
            super(requireContext(), R.layout.module_list_item, modules);
            inflater = LayoutInflater.from(requireContext());
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            return busyModule == null;
        }

        @NonNull
        @Override
        public View getView(int position, View convertView, @NonNull ViewGroup parent) {
            ViewHolder holder;
            if (convertView == null) {
                holder = new ViewHolder();
                holder.binding = ModuleListItemBinding.inflate(inflater, parent, false);
                convertView = holder.binding.getRoot();
                convertView.setTag(holder);
            } else {
                holder = (ViewHolder) convertView.getTag();
            }

            String moduleName = getItem(position);
            holder.binding.moduleName.setText(moduleName);

            int colorRes;
            String word;
            if (moduleName.equals(busyModule)) {
                colorRes = R.color.system_status_running;
                word = getString(R.string.nh_mod_status_busy);
            } else if (failedModules.contains(moduleName)) {
                colorRes = R.color.system_status_error;
                word = getString(R.string.nh_ui_status_error);
            } else if (Boolean.TRUE.equals(moduleStates.get(moduleName))) {
                colorRes = R.color.system_status_on;
                word = getString(R.string.nh_mod_status_loaded);
            } else {
                colorRes = R.color.system_status_off;
                word = getString(R.string.nh_mod_status_not_loaded);
            }
            int color = ContextCompat.getColor(requireContext(), colorRes);
            holder.binding.moduleStatusWord.setText(word);
            holder.binding.moduleStatusWord.setTextColor(color);
            ViewCompat.setBackgroundTintList(holder.binding.moduleStatusDot, ColorStateList.valueOf(color));

            // boot auto-load pref; quiet sync so rebinding rows cannot re-fire the write
            holder.binding.moduleAutoLoad.setOnCheckedChangeListener(null);
            holder.binding.moduleAutoLoad.setChecked(prefs != null
                    && prefs.getBoolean(KEY_AUTOLOAD_PREFIX + moduleName, false));
            holder.binding.moduleAutoLoad.setContentDescription(
                    getString(R.string.nh_mod_autoload_a11y, moduleName));
            holder.binding.moduleAutoLoad.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (prefs != null) prefs.edit().putBoolean(KEY_AUTOLOAD_PREFIX + moduleName, isChecked).apply();
            });

            return convertView;
        }
    }

    private static class ViewHolder {
        ModuleListItemBinding binding;
    }

    // ---------- Permissions bookkeeping (unchanged behavior) ----------

    private void logMissingPermissions() {
        List<String> requiredPermissions = new ArrayList<>();
        requiredPermissions.add(Manifest.permission.INTERNET);
        requiredPermissions.add(Manifest.permission.ACCESS_NETWORK_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            requiredPermissions.add(Manifest.permission.MANAGE_EXTERNAL_STORAGE);
        }
        requiredPermissions.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        requiredPermissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        List<String> missingPermissions = new ArrayList<>();
        for (String perm : requiredPermissions) {
            if (ContextCompat.checkSelfPermission(requireContext(), perm) != PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Missing permission: " + perm);
                missingPermissions.add(perm);
            } else {
                Log.d(TAG, "Granted permission: " + perm);
            }
        }
        if (!missingPermissions.isEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                permissionLauncher.launch(missingPermissions.toArray(new String[0]));
            }
        }
    }
}
