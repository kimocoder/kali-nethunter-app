package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SearchView;
import androidx.core.view.MenuHost;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.MutableLiveData;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechEmptyView;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.SearchsploitBinding;
import com.offsec.nethunter.databinding.SearchsploitItemBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class SearchSploitFragment extends Fragment {
    public static final String TAG = "SearchSploitFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";
    private static final String PREFS_NAME = "com.offsec.nethunter";
    private static final String PREF_FIRST_RUN_KEY = "searchsploit_first_run";
    private static final String DEPS_COMMAND = "apt update && apt install exploitdb python3-six -y";
    private static final String EXPLOITDB_CHROOT_PATH = "/usr/share/exploitdb";
    private static final String DATABASE_NAME = "SearchSploit";

    // Import state must survive rotation: one worker, a static snapshot feed
    // and a static console. The feed itself (doDbFeed) is SearchSploitSQL's.
    private static final MutableLiveData<DbSnapshot> DB_STATE = new MutableLiveData<>();
    private static final CommandConsoleBuffer CONSOLE = new CommandConsoleBuffer();
    private static final AtomicBoolean IMPORTING = new AtomicBoolean(false);
    private static final ExecutorService DB_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "nh-ss-db");
        thread.setDaemon(true);
        return thread;
    });

    private SearchsploitBinding binding;
    private SearchSploitSQL database;
    private ExploitLoader exploitAdapter;
    private final MutableLiveData<List<SearchSploit>> results = new MutableLiveData<>(Collections.<SearchSploit>emptyList());

    private boolean withFilters = true;
    private boolean populating;         // suppress spinner listeners while wiring adapters
    private boolean dbReady;            // cached from the last snapshot render
    private boolean queryPending;       // a search query is in flight; skip the empty flash
    private int hidRun;                 // only the newest send-to-HID run owns the run bar
    private String selType;
    private String selPlatform;
    private String selSearch = "";
    private List<SearchSploit> allExploits = Collections.emptyList();

    public static SearchSploitFragment newInstance(int sectionNumber) {
        SearchSploitFragment fragment = new SearchSploitFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RootCommand.init(requireContext());
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = SearchsploitBinding.inflate(inflater, container, false);
        // app context: the helper outlives the worker that uses it across rotation
        database = new SearchSploitSQL(requireContext().getApplicationContext());
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        exploitAdapter = new ExploitLoader(requireContext(), this::sendToHid);
        binding.searchResultsList.setAdapter(exploitAdapter);

        binding.nhSsConsole.attachTo(CONSOLE);
        CONSOLE.live().observe(getViewLifecycleOwner(), lines ->
                binding.nhSsConsole.setVisibility(lines == null || lines.isEmpty() ? View.GONE : View.VISIBLE));

        DB_STATE.observe(getViewLifecycleOwner(), this::renderDbState);
        results.observe(getViewLifecycleOwner(), this::renderResults);

        binding.nhSsRunbar.setOnRunListener(this::loadDatabase);
        binding.nhSsRunbar.setSecondaryListener(CONSOLE::clear);
        binding.nhSsEmpty.setRetryListener(this::showSetupDialog);

        binding.searchSploitSearchbar.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String query) {
                selSearch = query != null && query.length() > 1 ? query : "";
                loadExploits();
                return false;
            }

            @Override
            public boolean onQueryTextChange(String query) {
                if (query == null || query.isEmpty()) {
                    selSearch = "";
                    loadExploits();
                }
                return false;
            }
        });

        binding.exdbPlatformSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View selectedItemView, int position, long id) {
                if (populating) return;
                selPlatform = String.valueOf(parent.getItemAtPosition(position));
                loadExploits();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        binding.exdbTypeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View selectedItemView, int position, long id) {
                if (populating) return;
                selType = String.valueOf(parent.getItemAtPosition(position));
                loadExploits();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        MenuHost menuHost = requireActivity();
        menuHost.addMenuProvider(new MenuProvider() {
            @Override
            public void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
                inflater.inflate(R.menu.searchsploit, menu);
                MenuItem raw = menu.findItem(R.id.rawSearch_ON);
                if (raw != null) {
                    raw.setTitle(withFilters ? R.string.nh_ss_menu_raw_enable : R.string.nh_ss_menu_raw_disable);
                }
            }

            @Override
            public boolean onMenuItemSelected(@NonNull MenuItem item) {
                int id = item.getItemId();
                if (id == R.id.rawSearch_ON) {
                    toggleRawSearch(item);
                    return true;
                } else if (id == R.id.action_setup_searchsploit) {
                    showSetupDialog();
                    return true;
                } else if (id == R.id.action_reload_searchsploit) {
                    loadDatabase();
                    return true;
                }
                return false;
            }
        }, getViewLifecycleOwner(), Lifecycle.State.RESUMED);

        maybeShowFirstRunSetup();

        // First open or plain re-entry: read what the local DB holds. A running
        // import keeps its own thread and publishes the fresh snapshot itself.
        DbSnapshot current = DB_STATE.getValue();
        if (current == null || !current.importing) refreshDbState();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    ////
    // State renders — everything on screen derives from DbSnapshot/results
    ////

    private void renderDbState(@Nullable DbSnapshot snapshot) {
        if (binding == null) return;
        boolean importing = snapshot != null && snapshot.importing;
        dbReady = snapshot != null && snapshot.count > 0;
        boolean failed = snapshot != null && snapshot.error;

        binding.nhSsRunbar.setBusy(importing);
        binding.nhSsRunbar.setRunEnabled(!importing);
        if (importing) {
            binding.nhSsRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_ss_importing));
        } else if (failed) {
            binding.nhSsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_ss_import_failed));
        } else if (dbReady) {
            binding.nhSsRunbar.setStatus(TechStatus.ON, getString(R.string.nh_ss_status_loaded, snapshot.count));
        } else if (snapshot == null) {
            binding.nhSsRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_ss_reading_title));
        } else {
            binding.nhSsRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_ss_status_not_loaded));
        }

        binding.searchFilters.setVisibility(dbReady && withFilters ? View.VISIBLE : View.GONE);

        if (snapshot != null && snapshot.all != null) allExploits = snapshot.all;
        // Rebuild the dropdowns for fresh data only — not for the transient
        // importing snapshot, which would reset the user's selection.
        if (!importing && snapshot != null && snapshot.platforms != null && snapshot.types != null
                && !snapshot.platforms.isEmpty() && !snapshot.types.isEmpty()) {
            populateFilters(snapshot.platforms, snapshot.types);
        }

        if (!dbReady) {
            binding.searchResultsList.setVisibility(View.GONE);
            binding.nhSsSkeleton.setVisibility(View.GONE);
            binding.nhSsEmpty.setVisibility(View.VISIBLE);
            binding.numex.setText("");
            if (importing) {
                binding.nhSsEmpty.setTone(TechEmptyView.TONE_EMPTY);
                binding.nhSsEmpty.setIcon(R.drawable.ic_download);
                binding.nhSsEmpty.setTitle(getString(R.string.nh_ss_importing_title));
                binding.nhSsEmpty.setDetail(getString(R.string.nh_ss_importing_detail));
                binding.nhSsEmpty.showRetry(false);
            } else if (snapshot == null) {
                binding.nhSsEmpty.setTone(TechEmptyView.TONE_EMPTY);
                binding.nhSsEmpty.setIcon(R.drawable.ic_search_black_24dp);
                binding.nhSsEmpty.setTitle(getString(R.string.nh_ss_reading_title));
                binding.nhSsEmpty.setDetail(getString(R.string.nh_ss_reading_detail));
                binding.nhSsEmpty.showRetry(false);
            } else {
                binding.nhSsEmpty.setTone(TechEmptyView.TONE_ERROR);
                binding.nhSsEmpty.setIcon(R.drawable.ic_x);
                binding.nhSsEmpty.setTitle(getString(R.string.nh_ss_db_not_loaded_title));
                binding.nhSsEmpty.setDetail(getString(R.string.nh_ss_db_not_loaded_detail));
                binding.nhSsEmpty.showRetry(true);
            }
        } else {
            binding.searchResultsList.setVisibility(View.VISIBLE);
            renderResults(results.getValue());
        }
    }

    private void renderResults(@Nullable List<SearchSploit> list) {
        if (binding == null || !dbReady) return;
        List<SearchSploit> safe = list == null ? Collections.<SearchSploit>emptyList() : list;
        boolean pending = queryPending && safe.isEmpty();
        exploitAdapter.setData(safe);
        binding.numex.setText(String.format(Locale.getDefault(),
                getString(R.string.nh_ss_results_count), safe.size()));
        if (pending) {
            // first result set has not landed yet: loading > empty — the
            // skeleton owns the pane while the db query runs, no empty flash
            binding.nhSsSkeleton.setVisibility(View.VISIBLE);
            binding.nhSsEmpty.setVisibility(View.GONE);
            return;
        }
        binding.nhSsSkeleton.setVisibility(View.GONE);
        if (safe.isEmpty()) {
            binding.nhSsEmpty.setVisibility(View.VISIBLE);
            binding.nhSsEmpty.setTone(TechEmptyView.TONE_EMPTY);
            binding.nhSsEmpty.setIcon(R.drawable.ic_search_black_24dp);
            binding.nhSsEmpty.setTitle(getString(R.string.nh_ss_empty_no_results_title));
            binding.nhSsEmpty.setDetail(getString(R.string.nh_ss_empty_no_results_detail));
            binding.nhSsEmpty.showRetry(false);
        } else {
            binding.nhSsEmpty.setVisibility(View.GONE);
        }
    }

    private void populateFilters(@NonNull List<String> platforms, @NonNull List<String> types) {
        ArrayAdapter<String> platformAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, platforms);
        platformAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        ArrayAdapter<String> typeAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_list_item_1, types);
        typeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);

        populating = true;
        try {
            binding.exdbPlatformSpinner.setAdapter(platformAdapter);
            binding.exdbTypeSpinner.setAdapter(typeAdapter);
            binding.exdbPlatformSpinner.setSelection(0);
            binding.exdbTypeSpinner.setSelection(0);
            selPlatform = platforms.get(0);
            selType = types.get(0);
        } finally {
            populating = false;
        }
        loadExploits();
    }

    private void loadExploits() {
        if (!dbReady || selPlatform == null || selType == null) return;
        final boolean filtered = withFilters;
        final String search = selSearch;
        final String type = selType;
        final String platform = selPlatform;
        final List<SearchSploit> cached = allExploits;
        final SearchSploitSQL db = database;
        queryPending = true;
        // loading > empty: an empty pane switches to the skeleton for the
        // query's duration; a pane that already shows results keeps them
        // (no skeleton flicker over content, same spirit as queryPending's
        // empty-flash suppression below)
        if (binding != null && exploitAdapter.getCount() == 0) {
            binding.nhSsSkeleton.setVisibility(View.VISIBLE);
            binding.nhSsEmpty.setVisibility(View.GONE);
        }
        DB_EXECUTOR.execute(() -> {
            List<SearchSploit> found;
            if (filtered) {
                found = db.getAllExploitsFiltered(search, type, platform);
            } else if (search.isEmpty()) {
                found = cached;
            } else {
                found = db.getAllExploitsRaw(search);
            }
            queryPending = false;
            results.postValue(found == null ? Collections.<SearchSploit>emptyList() : found);
        });
    }

    ////
    // Database feed — SearchSploitSQL.doDbFeed() does the root work; this side
    // owns progress state, the import console lines and the /sdcard copy.
    ////

    private void refreshDbState() {
        final SearchSploitSQL db = database;
        DB_EXECUTOR.execute(() -> DB_STATE.postValue(readSnapshot(db)));
    }

    private void loadDatabase() {
        if (!IMPORTING.compareAndSet(false, true)) return;
        final Context app = requireContext().getApplicationContext();
        final SearchSploitSQL db = database;
        DbSnapshot snapshot = DB_STATE.getValue();
        final DbSnapshot prev = snapshot != null ? snapshot : DbSnapshot.empty();
        DB_STATE.postValue(DbSnapshot.importing(prev));
        DB_EXECUTOR.execute(() -> {
            CONSOLE.append(app.getString(R.string.nh_ss_console_import_start));
            boolean fed = db.doDbFeed();
            if (!fed) {
                CONSOLE.append(app.getString(R.string.nh_ss_console_import_failed_csv));
                IMPORTING.set(false);
                DB_STATE.postValue(DbSnapshot.failed(prev));
                return;
            }
            String copyError = importDbFile(db);
            if (copyError != null) {
                CONSOLE.append(app.getString(R.string.nh_ss_console_import_failed_copy, copyError));
                IMPORTING.set(false);
                DB_STATE.postValue(DbSnapshot.failed(prev));
                return;
            }
            DbSnapshot fresh = readSnapshot(db);
            CONSOLE.append(app.getString(R.string.nh_ss_console_import_done, fresh.count));
            IMPORTING.set(false);
            DB_STATE.postValue(fresh);
        });
    }

    private static DbSnapshot readSnapshot(SearchSploitSQL db) {
        long count = db.getCount();
        if (count == 0) return DbSnapshot.empty();
        return DbSnapshot.loaded(count, db.getPlatforms(), db.getTypes(), db.getAllExploits());
    }

    /** Copies the generated DB over the app copy; null on success, else a short reason. */
    @Nullable
    private static String importDbFile(SearchSploitSQL db) {
        db.close();   // never swap the file under an open handle
        File source = new File(NhPaths.APP_SD_FILES_PATH, DATABASE_NAME);
        File target = new File(NhPaths.APP_PATH, "databases/" + DATABASE_NAME);
        try (FileInputStream fis = new FileInputStream(source);
             FileOutputStream fos = new FileOutputStream(target);
             FileChannel src = fis.getChannel();
             FileChannel dst = fos.getChannel()) {
            dst.transferFrom(src, 0, src.size());
            return null;
        } catch (IOException e) {
            return String.valueOf(e.getMessage());
        }
    }

    ////
    // Send to HID — bootkali file2hid-file via the shared root runner
    ////

    private void sendToHid(SearchSploit exploit) {
        String file = exploit.getFile();
        if (binding == null || file == null || file.isEmpty()) return;
        final int run = ++hidRun;
        binding.nhSsRunbar.setBusy(true);
        binding.nhSsRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_ss_hid_sending));
        String command = NhPaths.APP_SCRIPTS_PATH + "/bootkali file2hid-file \""
                + EXPLOITDB_CHROOT_PATH + "/" + file + "\"";
        RootCommand.run(CONSOLE, command).observe(getViewLifecycleOwner(), state -> {
            if (binding == null || run != hidRun) return;   // a newer run owns the bar
            if (state.isRunning()) {
                binding.nhSsRunbar.setBusy(true);
                return;
            }
            binding.nhSsRunbar.setBusy(false);
            if (state instanceof CommandState.Succeeded) {
                binding.nhSsRunbar.setStatus(TechStatus.ON, getString(R.string.nh_ss_hid_sent));
            } else {
                CommandResult result = state.result();
                if (result != null) CONSOLE.append(result.describeFailure());
                binding.nhSsRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_ss_hid_failed));
            }
        });
    }

    ////
    // Menu + dialogs
    ////

    private void toggleRawSearch(@NonNull MenuItem item) {
        if (binding == null) return;
        if (!withFilters) {
            withFilters = true;
            item.setTitle(R.string.nh_ss_menu_raw_enable);
            binding.searchFilters.setVisibility(dbReady ? View.VISIBLE : View.GONE);
            loadExploits();
            hideSoftKeyboard(requireView());
        } else {
            new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                    .setTitle(R.string.nh_ss_raw_warning_title)
                    .setMessage(R.string.nh_ss_raw_warning_message)
                    .setNegativeButton(R.string.cancel, (d, i) -> d.dismiss())
                    .setPositiveButton(R.string.nh_ss_raw_enable, (d, i) -> {
                        if (binding == null) return;
                        withFilters = false;
                        item.setTitle(R.string.nh_ss_menu_raw_disable);
                        binding.searchFilters.setVisibility(View.GONE);
                        loadExploits();
                        hideSoftKeyboard(requireView());
                    })
                    .setCancelable(false)
                    .show();
        }
    }

    private void maybeShowFirstRunSetup() {
        if (!isAdded()) return;
        SharedPreferences sp = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (!sp.getBoolean(PREF_FIRST_RUN_KEY, true)) return;
        sp.edit().putBoolean(PREF_FIRST_RUN_KEY, false).apply();
        showSetupDialog();
    }

    private void showSetupDialog() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireActivity(), R.style.DialogStyleCompat)
                .setTitle(R.string.nh_ss_setup_title)
                .setMessage(R.string.nh_ss_setup_message)
                .setNegativeButton(R.string.cancel, (d, i) -> d.dismiss())
                .setPositiveButton(R.string.action_setup, (d, i) -> check_which_cmd(DEPS_COMMAND))
                .setCancelable(false)
                .show();
    }

    ////
    // Dependency install side (bridge / in-app terminal)
    ////

    public void check_which_cmd(String cmd) {
        SharedPreferences sp = requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        boolean inappterm = sp.getBoolean("inapp_terminal_enabled", false);
        if (inappterm) run_cmd_inapp(cmd);
        else run_cmd(cmd);
    }

    public void run_cmd(String cmd) {
        Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        requireActivity().startActivity(intent);
    }

    // Helper: open TerminalFragment with an initial command; if not possible, fallback to legacy bridge
    private void run_cmd_inapp(@NonNull String cmd) {
        Activity act = getActivity();
        try {
            if (act instanceof androidx.appcompat.app.AppCompatActivity) {
                androidx.appcompat.app.AppCompatActivity app = (androidx.appcompat.app.AppCompatActivity) act;
                TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
                app.getSupportFragmentManager()
                        .beginTransaction()
                        .replace(R.id.container, tf)
                        .addToBackStack(null)
                        .commitAllowingStateLoss();
                return;
            }
        } catch (Throwable t) {
            // Ignore and fallback
        }
        run_cmd(cmd);
    }

    private static void hideSoftKeyboard(final View caller) {
        caller.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) caller.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(caller.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS);
        }, 100);
    }

    /**
     * Immutable read of the local DB; the payload every render comes from.
     * Failed imports keep the previous data so an old database stays usable.
     */
    private static final class DbSnapshot {
        final boolean importing;
        final boolean error;
        final long count;
        @Nullable final List<String> platforms;
        @Nullable final List<String> types;
        @Nullable final List<SearchSploit> all;

        private DbSnapshot(boolean importing, boolean error, long count,
                           @Nullable List<String> platforms, @Nullable List<String> types,
                           @Nullable List<SearchSploit> all) {
            this.importing = importing;
            this.error = error;
            this.count = count;
            this.platforms = platforms;
            this.types = types;
            this.all = all;
        }

        static DbSnapshot empty() {
            return new DbSnapshot(false, false, 0, null, null, null);
        }

        static DbSnapshot loaded(long count, @NonNull List<String> platforms,
                                 @NonNull List<String> types, @NonNull List<SearchSploit> all) {
            return new DbSnapshot(false, false, count, platforms, types, all);
        }

        static DbSnapshot importing(DbSnapshot prev) {
            return new DbSnapshot(true, false, prev.count, prev.platforms, prev.types, prev.all);
        }

        static DbSnapshot failed(DbSnapshot prev) {
            return new DbSnapshot(false, true, prev.count, prev.platforms, prev.types, prev.all);
        }
    }
}

class ExploitLoader extends BaseAdapter {
    interface Listener {
        void onSendHid(SearchSploit exploit);
    }

    private final Context context;
    private final LayoutInflater inflater;
    private final Listener listener;
    private final List<SearchSploit> exploits = new ArrayList<>();

    ExploitLoader(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        this.inflater = LayoutInflater.from(context);
    }

    void setData(@Nullable List<SearchSploit> list) {
        exploits.clear();
        if (list != null) exploits.addAll(list);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return exploits.size();
    }

    @Override
    public SearchSploit getItem(int position) {
        return exploits.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        SearchsploitItemBinding row;
        if (convertView == null) {
            row = SearchsploitItemBinding.inflate(inflater, parent, false);
            row.getRoot().setTag(row);
        } else {
            row = (SearchsploitItemBinding) convertView.getTag();
        }
        final SearchSploit exploit = getItem(position);

        row.description.setText(exploit.getDescription());
        row.platform.setText(exploit.getPlatform());
        row.type.setText(exploit.getType());
        row.author.setText(exploit.getAuthor());
        row.exploitDate.setText(exploit.getDate());
        row.nhSsFile.setText(exploit.getFile());

        row.viewSource.setOnClickListener(v -> viewSource(exploit));
        row.openWeb.setOnClickListener(v -> openWeb(exploit));
        row.searchsploitSendhidButton.setOnClickListener(v -> listener.onSendHid(exploit));
        return row.getRoot();
    }

    private void viewSource(SearchSploit exploit) {
        Intent i = new Intent(context, EditSourceActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.putExtra("path", NhPaths.CHROOT_SYMLINK_PATH + "/usr/share/exploitdb/" + exploit.getFile());
        context.startActivity(i);
    }

    private void openWeb(SearchSploit exploit) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        i.setData(Uri.parse("https://www.exploit-db.com/exploits/" + exploit.getId() + "/"));
        context.startActivity(i);
    }
}
