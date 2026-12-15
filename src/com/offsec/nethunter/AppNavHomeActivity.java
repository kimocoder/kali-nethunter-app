package com.offsec.nethunter;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.Color;
import android.nfc.NfcAdapter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.IBinder;
import android.text.SpannableString;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationView;
import com.offsec.nethunter.databinding.BaseLayoutBinding;
import com.offsec.nethunter.databinding.SidenavHeaderBinding;
import com.offsec.nethunter.Executor.CopyBootFilesExecutor;
import com.offsec.nethunter.SQL.CustomCommandsSQL;
import com.offsec.nethunter.SQL.KaliServicesSQL;
import com.offsec.nethunter.SQL.NethunterSQL;
import com.offsec.nethunter.SQL.USBArsenalSQL;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.gps.KaliGPSUpdates;
import com.offsec.nethunter.gps.LocationUpdateService;
import com.offsec.nethunter.service.CompatCheckService;
import com.offsec.nethunter.utils.CheckForRoot;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.PermissionCheck;
import com.offsec.nethunter.utils.SharePrefTag;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Stack;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ContextThemeWrapper;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import com.offsec.nethunter.utils.TechToast;

public class AppNavHomeActivity extends AppCompatActivity implements KaliGPSUpdates.Provider {
    public final static String TAG = "AppNavHomeActivity";
    private static final SimpleDateFormat SDF = new SimpleDateFormat("yyyy-MM-dd KK:mm:ss a zzz", Locale.US);
    public static final String CHROOT_INSTALLED_TAG = "CHROOT_INSTALLED_TAG";
    public static final String GPS_BACKGROUND_FRAGMENT_TAG = "BG_FRAGMENT_TAG";
    public static final String BOOT_CHANNEL_ID = "BOOT_CHANNEL";
    public static final String SNOWFALL_PREF = "snowfall_enabled";
    /**
     * Fragment managing the behaviors, interactions and presentation of the navigation drawer.
     */
    private DrawerLayout mDrawerLayout;
    private ActionBarDrawerToggle mDrawerToggle;
    private com.google.android.material.navigation.NavigationView navigationView;
    private com.google.android.material.navigation.NavigationView navigationViewWear;
    // base_layout chrome, bound once by setRootView(); the phone/watch twins share the
    // binding (config-specific views — snowfall, the watch controls — arrive @Nullable
    // and keep their runtime guards, watch_twin_check.py pins the contract).
    private BaseLayoutBinding binding;
    private CharSequence mTitle;
    private final Stack<String> titles = new Stack<>();
    private SharedPreferences prefs;
    public static MenuItem lastSelectedMenuItem;
    private boolean locationUpdatesRequested = false;
    private KaliGPSUpdates.Receiver locationUpdateReceiver;
    private NhPaths nhPaths;
    private PermissionCheck permissionCheck;
    private BroadcastReceiver nethunterReceiver;
    public static Boolean isBackPressEnabled = true;
    private int desiredFragment = -1;
    public CopyBootFilesExecutor copyBootFilesExecutor;
    public static MenuItem customCMDitem;
    private volatile boolean rootViewInitialized = false;
    // USB Arsenal configfs support: cached root probe, so a drawer tap never runs su on
    // the main thread (startup audit, issue #415). Null until the probe lands.
    private volatile Boolean usbArsenalConfigfs = null;
    private Thread rootCheckThread;

    private Thread permissionWaitThread;
    private NfcAdapter nfcAdapter;
    private PendingIntent nfcPendingIntent;

    private Context context;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // Watch (Wear OS): round-screen layouts come from res/layout-watch; they carry their own
        // toolbar, so the window action bar goes, and the screen does not rotate on tilt.
        watchUi = com.offsec.nethunter.utils.WatchUi.isWatch(this);
        // System splash screen (AndroidManifest theme is Theme.Nethunter.Splash; the lib swaps in
        // the postSplashScreenTheme), then draw edge to edge under the system bars.
        androidx.core.splashscreen.SplashScreen.installSplashScreen(this);
        androidx.activity.EdgeToEdge.enable(this);
        if (watchUi) {
            setTheme(R.style.Theme_Nethunter_Watch);
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_NOSENSOR);
        }
        super.onCreate(savedInstanceState);
        // System bars in the DayNight screen colour, icon appearance by its luminance.
        com.offsec.nethunter.utils.TechSystemUi.apply(this);
        if (watchUi) {
            // Watch: the app has no ambient (AOD) mode of its own, so Wear OS drew a stock clock over it
            // when the screen dozed. Go to the watch face instead, so its own AOD shows.
            // When the screen comes back on soon after, bring the app back to the front, so waking the
            // watch returns to NetHunter (like stock Wear OS) instead of leaving the user on the face.
            // Stepping aside starts the home screen at once (root `am start` as a fallback); coming
            // back goes through root `am start`, as a background app may not start activities itself.
            screenOffReceiver = new android.content.BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) {
                        if (isFinishing() || !hasWindowFocusAtScreenOff()) return;
                        steppedAsideAt = android.os.SystemClock.elapsedRealtime();
                        // Wear has just put its stock "ambient lite" clock over us and is about to
                        // pin NetHunter as the task to auto-resume. Bring the watch face (Wear's home)
                        // up at once: within that short window SysUI re-checks the top task, sees
                        // home and shows the watch face's own AOD instead. Moving our task back alone
                        // would expose whatever app was open behind NetHunter. Waking brings us back
                        // below (SCREEN_ON).
                        try {
                            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception e) {
                            new Thread(() -> new com.offsec.nethunter.utils.ShellExecuter().RunAsRoot(
                                    "am start -a android.intent.action.MAIN -c android.intent.category.HOME")).start();
                        }
                    } else if (Intent.ACTION_SCREEN_ON.equals(i.getAction()) && steppedAsideAt > 0) {
                        long away = android.os.SystemClock.elapsedRealtime() - steppedAsideAt;
                        steppedAsideAt = 0;
                        if (away < 5 * 60 * 1000L) {
                            new Thread(() -> new com.offsec.nethunter.utils.ShellExecuter().RunAsRoot(
                                    "am start --activity-reorder-to-front -n " + getPackageName() + "/" + AppNavHomeActivity.class.getName()))
                                    .start();
                        }
                    }
                }
            };
            android.content.IntentFilter screenFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
            screenFilter.addAction(Intent.ACTION_SCREEN_ON);
            registerReceiver(screenOffReceiver, screenFilter);
            // Watch: fit every section's view to the round screen as it is created
            getSupportFragmentManager().registerFragmentLifecycleCallbacks(
                    new FragmentManager.FragmentLifecycleCallbacks() {
                        @Override
                        public void onFragmentViewCreated(@NonNull FragmentManager fm, @NonNull androidx.fragment.app.Fragment f,
                                                          @NonNull View v, @Nullable Bundle state) {
                            com.offsec.nethunter.utils.WatchUi.adapt(v);
                            if (f instanceof BTShared) com.offsec.nethunter.utils.WatchUi.adaptForm(v);
                        }
                    }, true);
        }

        desiredFragment = getIntent().getBooleanExtra("open_wifi", false)
                ? R.id.wifi_item : getIntent().getIntExtra("menuFragment", -1);

        context = getApplicationContext();
        nfcAdapter = NfcAdapter.getDefaultAdapter(this);

        Intent nfcIntent = new Intent(this, getClass());
        nfcIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);

        nfcPendingIntent = PendingIntent.getActivity(
                this, 0, nfcIntent, PendingIntent.FLAG_MUTABLE
        );

        // Initiate the NhPaths singleton class, and it will then keep living until the app dies.
        // Also with its sharepreference listener registered, the CHROOT_PATH variable can be updated immediately on sharepreference changes.
        nhPaths = NhPaths.getInstance(context);

        // Shared root runner (command package) for every screen; init is idempotent and
        // only stashes the application context. One call here, no per-fragment init.
        RootCommand.init(context);

        mTitle = getString(R.string.app_name);

        // Handle the back button press
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                // watch: back / swipe-to-dismiss first slides the menu sheet up
                if (watchUi && mDrawerLayout != null && mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                    mDrawerLayout.closeDrawers();
                    return;
                }
                if (isBackPressEnabled) {
                    FragmentManager fm = getSupportFragmentManager();
                    if (fm.getBackStackEntryCount() > (titles.size() - 1)) {
                        fm.popBackStack();
                        return;
                    }
                    if (titles.size() > 1) {
                        if (fm.getBackStackEntryCount() > 0) {
                            fm.popBackStack();
                        }
                        titles.pop();
                        mTitle = titles.peek();
                        // update menu selection and action bar
                        Menu menuNav = navigationView.getMenu();
                        int i = 0;
                        int mSize = menuNav.size();
                        while (i < mSize) {
                            if (menuNav.getItem(i).getTitle() == mTitle) {
                                MenuItem _current = menuNav.getItem(i);
                                if (lastSelectedMenuItem != _current) {
                                    Intent intent = new Intent(context, AppNavHomeActivity.class);
                                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                    startActivity(intent);
                                    finish();
                                }
                                _current.setChecked(true);
                                i = mSize;
                            }
                            i++;
                        }
                        restoreActionBar();
                        // Do not call super.onBackPressed() here!
                    } else {
                        // If only one title left, finish the activity
                        finish();
                    }
                }
            }
        });

        // Root gate (startup audit, issue #415): CheckForRoot.isRoot() spawns su and blocks
        // while a superuser prompt is up, so it never runs on the main thread anymore. The
        // probe runs in the background; the root dialog waits for its result instead of
        // stalling onCreate, and the app keeps waiting for root to be granted late.
        rootCheckThread = new Thread(() -> {
            boolean rooted = CheckForRoot.isRoot();
            // First answer is in (granted or not): release the startup su work queued
            // behind it, so its prompts never stack on top of this one.
            runOnUiThread(this::releaseRootGate);
            if (rooted) return;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    showWarningDialog(getString(R.string.nh_nav_cannot_run), getString(R.string.nh_nav_root_required), true);
                }
            });
            // This function just delays here until root is given.
            // Purpose: don't run anything else until root access is given :)
            while (!CheckForRoot.isRoot()) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "nh-root-gate");
        rootCheckThread.start();

        // Initiate the PermissionCheck class.
        permissionCheck = new PermissionCheck(this, context);
        // Register the NetHunter receiver with intent actions.
        nethunterReceiver = new NethunterReceiver();
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(BuildConfig.APPLICATION_ID + ".CHECKCOMPAT");
        intentFilter.addAction(BuildConfig.APPLICATION_ID + ".BACKPRESSED");
        intentFilter.addAction(BuildConfig.APPLICATION_ID + ".CHECKCHROOT");
        intentFilter.addAction("ChrootManager");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            this.registerReceiver(nethunterReceiver, intentFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            ContextCompat.registerReceiver(this, nethunterReceiver, intentFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
        }
        // initiate prefs.
        prefs = getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);

        Boolean iswatch = getBaseContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);

        // Changelog first run
        int versionCode = BuildConfig.VERSION_CODE;
        int lastChangelog = prefs.getInt("last_changelog", 0);
        if (lastChangelog != versionCode && !iswatch) afterRootGate(this::showChangelog);

        // Start copying the app files to the corresponding path.
        copyBootFilesExecutor = new CopyBootFilesExecutor(context, this);
        //setContentView(R.layout.base_layout);
        //ProgressBar progressBar = findViewById(R.id.progressBar);
        //copyBootFilesExecutor = new CopyBootFilesExecutor(context, this, progressBar);
        copyBootFilesExecutor.setListener(new CopyBootFilesExecutor.CopyBootFilesExecutorListener() {
            public void onPrepare() {
                //progressBar.setVisibility(View.VISIBLE);
                //progressBar.setIndeterminate(true);
                //progressBar.setProgress(0);
                //progressBar.setMax(100);
            }

            public void onFinished(String result) {
                //progressBar.setVisibility(View.GONE);
                Log.d(TAG, "CopyBootFilesExecutor finished with result: " + result);
                if (result != null && !result.isEmpty()) {
                    showWarningDialog(getString(R.string.nh_nav_cannot_run), result, true);
                } else {
                    Log.d(TAG, "Boot files copied successfully.");
                }
            }

            public void onExecutorPrepare() {
                //progressBar.setVisibility(View.GONE);
            }

            public void onExecutorFinished(String result) {
                // Fetch the busybox path again after the busybox_nh is copied.
                //progressBar.setVisibility(View.GONE);
                NhPaths.BUSYBOX = NhPaths.getBusyboxPath();
                // Initialize SQL singletons
                ExecutorService executor = Executors.newFixedThreadPool(4);
                try {
                    executor.execute(() -> NethunterSQL.getInstance(context));
                    executor.execute(() -> KaliServicesSQL.getInstance(context));
                    executor.execute(() -> CustomCommandsSQL.getInstance(context));
                    executor.execute(() -> USBArsenalSQL.getInstance(context));
                } finally {
                    executor.shutdown();
                }
                // Setup default SharedPreferences
                setDefaultSharePreference();

                // Check for busybox installation
                if (!CheckForRoot.isBusyboxInstalled()) {
                    showWarningDialog(getString(R.string.nh_nav_cannot_run), getString(R.string.nh_nav_busybox_missing), true);
                }

                // Check if NetHunter terminal app is installed.
                if (context.getPackageManager().getLaunchIntentForPackage("com.offsec.nhterm") == null) {
                    showWarningDialog(getString(R.string.nh_nav_cannot_run), getString(R.string.nh_nav_nhterm_missing), true);
                }

                // Check if all required permissions are granted.
                if (isAllRequiredPermissionsGranted()) {
                    ensureRootView();
                }
            }
        });

        // Request permissions after initialization
        List<String> permissionsToRequest = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(AppNavHomeActivity.this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            // Android 13+: Wi‑Fi-related ops (scan/connect) require NEARBY_WIFI_DEVICES
            if (ContextCompat.checkSelfPermission(AppNavHomeActivity.this, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.NEARBY_WIFI_DEVICES);
            }
        }
        if (ContextCompat.checkSelfPermission(AppNavHomeActivity.this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (ContextCompat.checkSelfPermission(AppNavHomeActivity.this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (!permissionsToRequest.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(permissionsToRequest.toArray(new String[0]), 2001);
        }

        // We must not attempt to copy files unless we have storage permissions
        if (isAllRequiredPermissionsGranted()) {
            afterRootGate(copyBootFilesExecutor::execute);
        } else {
            // Wait for permissions on a background thread to avoid ANR
            permissionWaitThread = new Thread(() -> {
                int t = 0;
                while (!permissionCheck.isAllPermitted(PermissionCheck.DEFAULT_PERMISSIONS)) {
                    try {
                        Thread.sleep(1000);
                        t++;
                        Log.d(TAG, "Permissions missing. Waiting ..." + t);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                    if (t >= 10) {
                        break;
                    }
                }
                runOnUiThread(() -> {
                    if (permissionCheck.isAllPermitted(PermissionCheck.DEFAULT_PERMISSIONS)) {
                        afterRootGate(copyBootFilesExecutor::execute);
                    } else {
                        showWarningDialog(getString(R.string.nh_nav_permissions_title), getString(R.string.nh_nav_permissions_restart), true);
                    }
                });
            });
            permissionWaitThread.start();
        }

    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (mDrawerToggle.onOptionsItemSelected(item)) {
            return true;
        }
        if (item.getItemId() == android.R.id.home) {
            if (mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                mDrawerLayout.closeDrawers();
            } else {
                mDrawerLayout.openDrawer(GravityCompat.START);
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        if (requestCode == PermissionCheck.DEFAULT_PERMISSION_RQCODE) {
            boolean allGranted = true;
            for (int grantResult : grantResults) {
                if (grantResult != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                ensureRootView();
            } else {
                showWarningDialog(getString(R.string.nh_nav_cannot_run), getString(R.string.nh_nav_permissions_missing), true);
            }
        }
    }

    @Override
    public boolean onReceiverReattach(KaliGPSUpdates.Receiver receiver) {
        //Log.d(TAG, "onReceiverReattach");
        if (LocationUpdateService.isInstanceCreated()) {
            // there is already a service running, we should re-attach to it
            this.locationUpdateReceiver = receiver;
            Log.d(TAG, "locationService: " + !(locationService==null));
            if (locationService != null) {
                locationService.requestUpdates(locationUpdateReceiver);
            } else {
                onLocationUpdatesRequested(receiver);
            }
            return true;
        }
        return false;
    }

    @Override
    public void onLocationUpdatesRequested(KaliGPSUpdates.Receiver receiver) {
        locationUpdatesRequested = true;
        this.locationUpdateReceiver = receiver;
        Intent intent = new Intent(context, LocationUpdateService.class);
        bindService(intent, locationServiceConnection, Context.BIND_AUTO_CREATE);
    }

    private LocationUpdateService locationService;
    private boolean updateServiceBound = false;
    private final ServiceConnection locationServiceConnection = new ServiceConnection() {

        @Override
        public void onServiceConnected(ComponentName className, IBinder service) {
            // We've bound to Update Service, cast the IBinder and get LocalService instance
            LocationUpdateService.ServiceBinder binder = (LocationUpdateService.ServiceBinder) service;
            locationService = binder.getService();
            updateServiceBound = true;
            if (locationUpdatesRequested) {
                locationService.requestUpdates(locationUpdateReceiver);
            }
        }

        public void onServiceDisconnected(ComponentName arg0) {
            updateServiceBound = false;
        }
    };

    @Override
    public void onStopRequested() {
        locationUpdatesRequested = false;
        if (locationService != null) {
            locationService.stopUpdates();
            locationService = null;
        }
        if (updateServiceBound) {
            updateServiceBound = false;
            unbindService(locationServiceConnection);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();

        // Run CompatCheck Service
        if (navigationView != null) startService(new Intent(context, CompatCheckService.class));
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedNow = true;
        Boolean iswatch = getBaseContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
        if (!iswatch) {
            if (nfcAdapter != null) {
                nfcAdapter.enableForegroundDispatch(
                        this,
                        nfcPendingIntent,
                        null,
                        null
                );
            }
        }

        // If user just granted MANAGE_EXTERNAL_STORAGE from Settings, finalize the SD sync without re-running full executor
        if (copyBootFilesExecutor != null) {
            copyBootFilesExecutor.resumePendingSyncIfPermitted();
        }
    }

    @Override
    protected void onDestroy() {
        if (screenOffReceiver != null) { try { unregisterReceiver(screenOffReceiver); } catch (IllegalArgumentException ignored) { } }
        binding = null;
        super.onDestroy();
        if (permissionWaitThread != null) {
            permissionWaitThread.interrupt();
        }
        if (rootCheckThread != null) {
            rootCheckThread.interrupt();
        }
        unregisterReceiver(nethunterReceiver);
        // static MenuItem references root this activity's whole menu; without
        // this a rotation keeps the old activity alive until the next drawer tap
        lastSelectedMenuItem = null;
        customCMDitem = null;
        nhPaths.onDestroy();
    }

    private void hideMenuItemIfExists(int index) {
        if (navigationView == null) return;
        Menu menu = navigationView.getMenu();
        if (index >= 0 && index < menu.size()) {
            menu.getItem(index).setVisible(false);
        }
    }

    private void hideMenuItemById(int id) {
        if (navigationView == null) return;
        Menu menu = navigationView.getMenu();
        MenuItem item = menu.findItem(id);
        if (item != null) {
            item.setVisible(false);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumedNow = false;
        pausedAt = android.os.SystemClock.elapsedRealtime();
        Boolean iswatch = getBaseContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
        if (!iswatch) {
            if (nfcAdapter != null) {
                nfcAdapter.disableForegroundDispatch(this);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);

        if (intent == null) return;

        if (intent.getBooleanExtra("open_wifi", false)) {
            setIntent(intent);
            if (rootViewInitialized) openWifiScreen();
            else desiredFragment = R.id.wifi_item;
        }

        String action = intent.getAction();
        if (NfcAdapter.ACTION_TAG_DISCOVERED.equals(action) ||
                NfcAdapter.ACTION_TECH_DISCOVERED.equals(action) ||
                NfcAdapter.ACTION_NDEF_DISCOVERED.equals(action)) {

            // Forward NFC intent to NFCFragment
            NFCFragment.dispatchIntent(this, intent);
        }
    }

    private synchronized void ensureRootView() {
        if (rootViewInitialized) return;
        try {
            setRootView();
        } finally {
            rootViewInitialized = true;
        }
    }

    private void showChangelog() {
        final int versionCode = BuildConfig.VERSION_CODE;
        // Changelog fetch (startup audit, issue #415): the curl used to run as a blocking
        // root call on the main thread. RootCommand runs it in the background; the dialog
        // appears once the text is in — and only when there is text to show, like before.
        RootCommand.run(60, null, "curl -fs https://gitlab.com/kalilinux/nethunter/store/nethunter-store-data/-/raw/master/metadata/com.offsec.nethunter/en-US/changelogs/" + versionCode + ".txt")
                .observe(this, state -> {
                    if (state.isRunning()) return;
                    CommandResult result = state.result();
                    if (result == null || !result.isSuccess()) return;
                    String latest = result.stdout.trim();
                    if (latest.isEmpty() || isFinishing() || isDestroyed()) return;

                    TextView messageView = new TextView(this);
                    messageView.setText(latest);
                    messageView.setTextSize(12);
                    int pad = getResources().getDimensionPixelSize(R.dimen.system_space_md);
                    messageView.setPadding(pad, pad, pad, pad / 2);
                    ScrollView scrollView = new ScrollView(this);
                    scrollView.addView(messageView);

                    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this, R.style.DialogStyleCompat);
                    builder.setTitle(getString(R.string.nh_nav_changelog_title));
                    builder.setView(scrollView);
                    builder.setPositiveButton(getString(R.string.nh_nav_ok), (dialogInterface, i) -> {
                        prefs.edit().putInt("last_changelog", versionCode).apply();
                    });
                    builder.show();
                });
    }

    private void setRootView() {
        binding = BaseLayoutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        // Bind required views immediately. The binding now carries the layout contract:
        // drawer_layout / navigation_view / toolbar exist in both twins (watch_twin_check.py),
        // so the old "missing views in base_layout" guard can no longer fire — a broken
        // layout would fail at inflate time instead.
        mDrawerLayout = (DrawerLayout) binding.drawerLayout;
        navigationView = binding.navigationView;

        // Watch: use an in-layout Toolbar so the top controls sit inside the round screen.
        // Phone: the same id/toolbar from base_layout becomes the support action bar —
        // the window action bar overlaid content under edge-to-edge, so the app now owns
        // the bar: it is part of the page (content starts below it, scrolls under it).
        mToolbar = (Toolbar) binding.toolbar;
        if (mToolbar != null) setSupportActionBar(mToolbar);
        if (watchUi) {
            setupWatchChrome(mToolbar);
        }

        // Edge-to-edge: the toolbar pads below the status bar (phone only; the watch
        // layout insets itself via watch_content_* dims).
        if (!watchUi && mToolbar != null) {
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(mToolbar, (v, insets) -> {
                v.setPadding(v.getPaddingLeft(),
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()).top,
                        v.getPaddingRight(),
                        v.getPaddingBottom());
                return insets;
            });
        }

        // Action bar
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setHomeButtonEnabled(true);
            ab.setDisplayHomeAsUpEnabled(true);
        }

        // Snowfall: applied once here; the NetHunter section toggles the pref
        // and calls applySnowfall() so it takes effect without a restart

        // inapp term enable
        Boolean inappterm;
        inappterm = prefs.getBoolean("inapp_terminal_enabled", false);
        if (!inappterm) hideMenuItemById(R.id.terminal_item);

        Boolean iswatch = getBaseContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
        String model = Build.HARDWARE;
        if (iswatch) {
            // Safe index-based hiding
            //hideMenuItemById(R.id.terminal_item);
            hideMenuItemById(R.id.settings_item);
            hideMenuItemById(R.id.kernel_item);
            hideMenuItemById(R.id.modules_item);
            if (model.equals("catfish") || model.equals("catshark") || model.equals("catshark-4g")) hideMenuItemById(R.id.vnc_item);
            hideMenuItemById(R.id.audio_item);
            hideMenuItemById(R.id.wifipumpkin_item);
            hideMenuItemById(R.id.eviltwin_item);
            hideMenuItemById(R.id.nfc_item);
            hideMenuItemById(R.id.set_item);
            hideMenuItemById(R.id.mpc_item);
            hideMenuItemById(R.id.searchsploit_item);
            hideMenuItemById(R.id.pineapple_item);
            hideMenuItemById(R.id.can_item);
            hideMenuItemById(R.id.wearhunter_item);
        }

        // watch: "Settings" at the end of the section menu stands in for the overflow button
        navigationView.getMenu().setGroupVisible(R.id.watchSettingsGroup, iswatch);

        applySnowfall();

        // Disable USB arsenal for devices without ConfigFS support. The sandbox stat is
        // the instant first guess; the authoritative root probe lands in the background
        // and changeDrawer reads its cached result instead of running su on the tap.
        if (!new File("/config/usb_gadget/g1").exists()) {
            hideMenuItemById(R.id.usbarsenal_item);
        }
        afterRootGate(this::probeUsbArsenalConfigfs);

        // Edge-to-edge (Foundation A): AppCompat's ActionBarOverlayLayout pads the window
        // action bar below the status bar by itself, but nothing keeps the drawer content
        // clear of the gesture bar. Phone only; the watch layout insets by dimens.
        if (!watchUi) applyEdgeToEdgeInsets();

        // Header. The drawer header is inflated into the NavigationView (addHeaderView),
        // so it is bound with its own generated binding class; the sidenav_header twins
        // pin identical ids/types (watch_twin_check.py), so one binding serves both.
        LayoutInflater inflater = (LayoutInflater) getSystemService(Context.LAYOUT_INFLATER_SERVICE);
        SidenavHeaderBinding headerBinding = SidenavHeaderBinding.inflate(inflater, navigationView, false);
        navigationView.addHeaderView(headerBinding.getRoot());
        if (iswatch && headerBinding.getRoot().getChildCount() > 0) {
            headerBinding.getRoot().getChildAt(0).setVisibility(View.GONE);   // logo row
            float hdp = getResources().getDisplayMetrics().density;
            headerBinding.getRoot().setPadding((int) (40 * hdp), (int) (34 * hdp), (int) (40 * hdp), 0);
            headerBinding.getRoot().setBackgroundColor(0x00000000);
        }

        // Build info
        final String buildTime = SDF.format(BuildConfig.BUILD_TIME);
        TextView buildInfo1 = headerBinding.buildinfo1;
        TextView buildInfo2 = headerBinding.buildinfo2;
        buildInfo1.setText(getString(R.string.nh_nav_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        buildInfo2.setText(getString(R.string.nh_nav_build_date, buildTime));

        // License/about used to open from a FloatingActionButton floating in this header;
        // the screenshot review flagged the teal circle as drawer chrome, so the trigger
        // moved onto the version stamp (the settings-tap-the-build-number idiom). On watch
        // the old FAB was hidden with the logo row, so the dialog was unreachable there —
        // the version lines survive the watch hiding, so it is reachable now.
        View.OnClickListener aboutListener = v -> showLicense();
        String aboutHint = getString(R.string.nh_nav_info_fab_cd);
        for (TextView stamp : new TextView[] {buildInfo1, buildInfo2}) {
            stamp.setOnClickListener(aboutListener);
            // View#setTooltipText is API 26; minSdk is 21 (NoSuchMethodError at startup)
            androidx.appcompat.widget.TooltipCompat.setTooltipText(stamp, aboutHint);
        }

        setupDrawerContent(navigationView);

        // Use allowingStateLoss to avoid IllegalStateException if state was already saved
        getSupportFragmentManager().beginTransaction()
                .replace(R.id.container, NetHunterFragment.newInstance(R.id.nethunter_item))
                .commitAllowingStateLoss();

        // First menu item title
        Menu nvMenu = navigationView.getMenu();
        if (nvMenu.size() > 0) {
            MenuItem firstMenuItem = nvMenu.getItem(0);
            if (firstMenuItem != null && firstMenuItem.getTitle() != null) {
                titles.push(firstMenuItem.getTitle().toString());
            }
        }

        // Enable chroot-dependent group
        setChrootMenuEnabled(true);

        // Check for protocol-id issue. Both checks are root calls into the chroot,
        // so they run in the background and cannot hold the main thread (ANR).
        new Thread(() -> {
            ShellExecuter shell = new ShellExecuter();
            if (shell.RunAsRootReturnValue(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"status\"") != 0) return;
            String protocol_id = shell.RunAsChrootOutput("grep -qE \"[mM]achine-id.*[pP]rotocol driver not attached\" /var/log/apt/term.log 2>/dev/null && echo 1 || echo 0");
            if (!"1".equals(protocol_id)) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this, R.style.DialogStyleCompat);
                builder.setTitle(getString(R.string.nh_nav_systemd_issue_title));
                builder.setMessage(getString(R.string.nh_nav_systemd_issue_message));
                builder.setPositiveButton(getString(R.string.nh_nav_yes), (dialogInterface, i) -> {
                    run_cmd("echo -ne \"\\033]0;Systemd patch\\007\" && cmp --silent /sdcard/nh_files/modules/start-kismet /usr/bin/start-kismet || cp /sdcard/nh_files/modules/start-kismet /usr/bin/start-kismet; " +
                            "clear; echo '#!/bin/true' > /var/lib/dpkg/info/systemd.postinst && chmod +x /var/lib/dpkg/info/systemd.postinst && " +
                            "apt install -f && sed -i '/[mM]achine-id.*[pP]rotocol driver not attached/d' /var/log/apt/term.log || echo 'Failed to patch systemd.postinst!'; echo 'Done! Exiting..'; sleep 2; exit");
                });
                builder.setNegativeButton(getString(R.string.nh_nav_no), (dialogInterface, i) -> {
                    dialogInterface.cancel();
                });
                builder.show();
            });
        }, "nh-protocol-id-check").start();

        // Open drawer on first launch
        boolean seenNav = prefs.getBoolean("seenNav", false);
        if (!seenNav) {
            mDrawerLayout.openDrawer(GravityCompat.START);
            prefs.edit().putBoolean("seenNav", true).apply();
        }

        if (lastSelectedMenuItem == null && nvMenu.size() > 0) {
            lastSelectedMenuItem = nvMenu.getItem(0);
            if (lastSelectedMenuItem != null) lastSelectedMenuItem.setChecked(true);
        }

        mDrawerToggle = (mToolbar != null)
                ? new ActionBarDrawerToggle(this, mDrawerLayout, mToolbar,
                        R.string.drawer_opened, R.string.drawer_closed)
                : new ActionBarDrawerToggle(this, mDrawerLayout,
                        R.string.drawer_opened, R.string.drawer_closed);
        mDrawerLayout.addDrawerListener(mDrawerToggle);
        mDrawerToggle.syncState();

        // The watch screen can doze while the root checks run; starting a
        // service from the background then throws on Android 12+.
        try {
            startService(new Intent(context, CompatCheckService.class));
        } catch (IllegalStateException e) {
            Log.w(TAG, "CompatCheckService not started (app in background)", e);
        }

        if (desiredFragment != -1) {
            if (desiredFragment == R.id.wifi_item) openWifiScreen();
            else {
                MenuItem wanted = navigationView.getMenu().findItem(desiredFragment);
                if (watchUi && wanted != null && wanted.getTitle() != null) {
                    mTitle = wanted.getTitle();
                    titles.push(mTitle.toString());
                    restoreActionBar();
                }
                changeDrawer(desiredFragment);
            }
            desiredFragment = -1;
        }
    }

    // Snowfall (HO HO HO): on by default, off on watches. Never rendered in a
    // light theme, and parked while the system disables animations.
    public boolean isSnowfallPrefOn() {
        boolean iswatch = getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
        return prefs.getBoolean(SNOWFALL_PREF, !iswatch);
    }

    public void setSnowfallPref(boolean on) {
        prefs.edit().putBoolean(SNOWFALL_PREF, on).apply();
    }

    /** What the pref asks for, minus the cases where snow must not fall. */
    public boolean isSnowfallWanted() {
        return isSnowfallPrefOn() && !isLightThemeActive() && !isReducedMotionActive();
    }

    /** Shows or hides the SnowfallView right now; returns what it decided. */
    public boolean applySnowfall() {
        boolean wanted = isSnowfallWanted();
        BaseLayoutBinding b = binding;
        // snowfall is phone-only chrome (watch_twin_check.py), so the binding field
        // is @Nullable: on watch this stays null, like the old guarded lookup.
        View snowfallView = b != null ? b.snowfall : null;
        if (snowfallView != null) {
            // the snowfall view resets its flakes on GONE, so toggling is instant
            snowfallView.setVisibility(wanted ? View.VISIBLE : View.GONE);
        }
        return wanted;
    }

    /** Reduced motion: animator duration scale 0 parks the snow. */
    public boolean isReducedMotionActive() {
        return com.offsec.nethunter.utils.ReduceMotion.enabled(this);
    }

    /** Snow is a dark-theme thing; resolved from the activity theme, not the system mode. */
    private boolean isLightThemeActive() {
        TypedValue tv = new TypedValue();
        if (!getTheme().resolveAttribute(androidx.appcompat.R.attr.isLightTheme, tv, true)) return false;
        return tv.type == TypedValue.TYPE_INT_BOOLEAN && tv.data != 0;
    }

    private void showLicense() {
        String readmeData = String.format("%s\n\n%s\n\n%s",
                getResources().getString(R.string.licenseInfo),
                getResources().getString(R.string.nhwarning),
                getResources().getString(R.string.nhteam));
        final SpannableString readmeText = new SpannableString(readmeData);
        Linkify.addLinks(readmeText, Linkify.WEB_URLS);

        // Ensure a MaterialComponents overlay is applied
        Context themed = new ContextThemeWrapper(this, com.google.android.material.R.style.ThemeOverlay_Material3_MaterialAlertDialog);

        MaterialAlertDialogBuilder adb = new MaterialAlertDialogBuilder(themed, R.style.DialogStyle);
        adb.setTitle(getString(R.string.nh_nav_about_title))
                .setMessage(readmeText)
                .setNegativeButton(getString(R.string.cancel), (dialog, id) -> dialog.cancel())
                .setCancelable(true);

        AlertDialog ad = adb.create();
        ad.setCancelable(false);
        if (ad.getWindow() != null) {
            ad.getWindow().getAttributes().windowAnimations = R.style.DialogStyle;
        }
        ad.show();
        TextView msg = ad.findViewById(android.R.id.message);
        if (msg != null) {
            msg.setMovementMethod(LinkMovementMethod.getInstance());
        }
    }

    private void setupDrawerContent(NavigationView navigationView) {
        // Component gallery is a developer reference for the design system, not a tool.
        if (!BuildConfig.DEBUG) {
            MenuItem gallery = navigationView.getMenu().findItem(R.id.component_gallery_item);
            if (gallery != null) gallery.setVisible(false);
        }
        navigationView.setNavigationItemSelectedListener(
                menuItem -> {
                    if (menuItem.getItemId() == R.id.watch_settings_item) {
                        openWatchSectionSettings();
                        return false;
                    }
                    // only change it if is not the same as the last one
                    if (lastSelectedMenuItem != menuItem) {
                        //remove last
                        if(lastSelectedMenuItem != null)
                            lastSelectedMenuItem.setChecked(false);
                        // update for the next
                        lastSelectedMenuItem = menuItem;
                    }
                    //set checked
                    menuItem.setChecked(true);
                    mDrawerLayout.closeDrawers();
                    mTitle = menuItem.getTitle();
                    assert mTitle != null;
                    titles.push(mTitle.toString());

                    int itemId = menuItem.getItemId();
                    changeDrawer(itemId);
                    restoreActionBar();
                    return true;
                });
    }

    private void setupDrawerContentWear(NavigationView navigationViewWear) {
        navigationViewWear.setNavigationItemSelectedListener(
                menuItem -> {
                    if (menuItem.getItemId() == R.id.watch_settings_item) {
                        openWatchSectionSettings();
                        return false;
                    }
                    // only change it if is not the same as the last one
                    if (lastSelectedMenuItem != menuItem) {
                        //remove last
                        if(lastSelectedMenuItem != null)
                            lastSelectedMenuItem.setChecked(false);
                        // update for the next
                        lastSelectedMenuItem = menuItem;
                    }
                    //set checked
                    menuItem.setChecked(true);
                    mDrawerLayout.closeDrawers();
                    mTitle = menuItem.getTitle();
                    assert mTitle != null;
                    titles.push(mTitle.toString());

                    int itemId = menuItem.getItemId();
                    changeDrawer(itemId);
                    restoreActionBar();
                    return true;
                });
    }

    private void openWifiScreen() {
        mTitle = getString(R.string.wifi_title);
        boolean alreadyOpen = getSupportFragmentManager().findFragmentById(R.id.container) instanceof WifiFragment;
        if (!alreadyOpen) titles.push(mTitle.toString());
        if (lastSelectedMenuItem != null) lastSelectedMenuItem.setChecked(false);
        if (navigationView != null) {
            lastSelectedMenuItem = navigationView.getMenu().findItem(R.id.wifi_item);
            if (lastSelectedMenuItem != null) lastSelectedMenuItem.setChecked(true);
        }
        if (!alreadyOpen) changeDrawer(R.id.wifi_item);
        else ((WifiFragment) getSupportFragmentManager().findFragmentById(R.id.container)).showRequestedTab();
        mDrawerLayout.closeDrawers();
        restoreActionBar();
    }

    // ---- startup root gate: su work waits for the first root answer (main thread only) ----
    private boolean rootGateOpen;
    private final java.util.List<Runnable> rootGateQueue = new java.util.ArrayList<>();

    private void afterRootGate(Runnable work) {
        if (rootGateOpen) work.run();
        else rootGateQueue.add(work);
    }

    private void releaseRootGate() {
        if (rootGateOpen) return;
        rootGateOpen = true;
        if (isFinishing() || isDestroyed()) { rootGateQueue.clear(); return; }
        java.util.List<Runnable> queued = new java.util.ArrayList<>(rootGateQueue);
        rootGateQueue.clear();
        for (Runnable work : queued) work.run();
    }

    private void probeUsbArsenalConfigfs() {
        // /config is not readable from the app sandbox on every kernel, so the menu check
        // is a real root probe. It runs in the background once the root view exists and the
        // cached result feeds the drawer tap — the tap itself never spawns su anymore
        // (startup audit, issue #415).
        RootCommand.run(15, null, "ls /config/usb_gadget/g1").observe(this, state -> {
            if (state.isRunning()) return;
            CommandResult result = state.result();
            if (result == null) return;
            if (result.isSuccess()) {
                usbArsenalConfigfs = true;
            } else if (state instanceof CommandState.Failed) {
                usbArsenalConfigfs = false;
            }
            if (navigationView != null && usbArsenalConfigfs != null) {
                MenuItem usbItem = navigationView.getMenu().findItem(R.id.usbarsenal_item);
                if (usbItem != null) usbItem.setVisible(usbArsenalConfigfs);
            }
        });
    }

    private void applyEdgeToEdgeInsets() {
        // Phone shell only — the watch base_layout insets itself through dimens. Keep the
        // section content and the drawer list clear of the gesture/nav bar. The container
        // consumes the bottom inset so self-insetting children (TechRunBar) don't pad twice.
        // Both views are non-null through the binding (they exist in every twin), so the
        // old guarded lookups collapse into direct binding access.
        BaseLayoutBinding b = binding;
        if (b == null) return;
        View content = b.container;
        final int contentBasePad = content.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(content, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    contentBasePad + bars.bottom);
            return insets.inset(0, 0, 0, bars.bottom);
        });
        View drawerList = b.navigationView;
        final int drawerBasePad = drawerList.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(drawerList, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(),
                    drawerBasePad + bars.bottom);
            return insets;
        });
    }

    private void setChrootMenuEnabled(boolean enabled) {
        Menu menu = navigationView.getMenu();
        menu.setGroupEnabled(R.id.chrootDependentGroup, enabled);
        // Its historical drawer position is in this group; library/uploads need no chroot.
        menu.findItem(R.id.wifi_item).setEnabled(true);
    }

    private void changeDrawer(int itemId) {
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (itemId == R.id.nethunter_item) {
            changeFragment(fragmentManager, NetHunterFragment.newInstance(itemId));
        } else if (itemId == R.id.wearhunter_item) {
            changeFragment(fragmentManager, WearHunterFragment.newInstance(itemId));
        } else if (itemId == R.id.can_item) {
            changeFragment(fragmentManager, CARsenalFragment.newInstance(itemId));
        } else if (itemId == R.id.kaliservices_item) {
            changeFragment(fragmentManager, KaliServicesFragment.newInstance(itemId));
        } else if (itemId == R.id.custom_commands_item) {
            changeFragment(fragmentManager, CustomCommandsFragment.newInstance(itemId));
        } else if (itemId == R.id.hid_item) {
            changeFragment(fragmentManager, HidFragment.newInstance(itemId));
        } else if (itemId == R.id.duckhunter_item) {
            changeFragment(fragmentManager, com.offsec.nethunter.DuckHunterFragment.newInstance(itemId));
        } else if (itemId == R.id.eviltwin_item) {
            changeFragment(fragmentManager, new EvilTwinFragment());
        } else if (itemId == R.id.wifi_item) {
            changeFragment(fragmentManager, WifiFragment.newInstance(itemId));
        } else if (itemId == R.id.usbarsenal_item) {
            // Cached configfs probe (probeUsbArsenalConfigfs); the sandbox stat stands in
            // until the background probe lands. Never a root call on the tap itself.
            Boolean configfs = usbArsenalConfigfs;
            if (configfs == null) configfs = new File("/config/usb_gadget/g1").exists();
            if (configfs) {
                changeFragment(fragmentManager, USBArsenalFragment.newInstance(itemId));
            } else {
                showWarningDialog("", getString(R.string.nh_nav_usbarsenal_unsupported), false);
            }
        } else if (itemId == R.id.badusb_item) {
            changeFragment(fragmentManager, BadusbFragment.newInstance(itemId));
        } else if (itemId == R.id.wifipumpkin_item) {
            changeFragment(fragmentManager, WifipumpkinFragment.newInstance(itemId));
        } else if (itemId == R.id.wps_item) {
            changeFragment(fragmentManager, WPSFragment.newInstance(itemId));
        } else if (itemId == R.id.bt_item) {
            changeFragment(fragmentManager, BTFragment.newInstance(itemId));
        } else if (itemId == R.id.nfc_item) {
            changeFragment(fragmentManager, NFCFragment.newInstance(itemId));
        } else if (itemId == R.id.audio_item) {
            changeFragment(fragmentManager, com.offsec.nethunter.AudioFragment.newInstance(itemId));
        } else if (itemId == R.id.macchanger_item) {
            changeFragment(fragmentManager, MacchangerFragment.newInstance(itemId));
        } else if (itemId == R.id.createchroot_item) {
            changeFragment(fragmentManager, ChrootManagerFragment.newInstance(itemId));
        } else if (itemId == R.id.mpc_item) {
            changeFragment(fragmentManager, MPCFragment.newInstance(itemId));
        } else if (itemId == R.id.vnc_item) {
            if (context.getPackageManager().getLaunchIntentForPackage("com.offsec.nethunter.kex") == null) {
                showWarningDialog("", getString(R.string.nh_nav_kex_missing), false);
            } else {
                changeFragment(fragmentManager, VNCFragment.newInstance(itemId));
            }
        } else if (itemId == R.id.searchsploit_item) {
            changeFragment(fragmentManager, com.offsec.nethunter.SearchSploitFragment.newInstance(itemId));
        } else if (itemId == R.id.terminal_item) {
            changeFragment(fragmentManager, TerminalFragment.newInstance(itemId));
        } else if (itemId == R.id.nmap_item) {
            changeFragment(fragmentManager, NmapFragment.newInstance(itemId));
        } else if (itemId == R.id.pineapple_item) {
            changeFragment(fragmentManager, PineappleFragment.newInstance(itemId));
        } else if (itemId == R.id.gps_item) {
            changeFragment(fragmentManager, KaliGpsServiceFragment.newInstance(itemId));
        } else if (itemId == R.id.settings_item) {
            changeFragment(fragmentManager, SettingsFragment.newInstance(itemId));
        } else if (itemId == R.id.kernel_item) {
            changeFragment(fragmentManager, KernelFragment.newInstance(itemId));
        } else if (itemId == R.id.modules_item) {
            changeFragment(fragmentManager, ModulesFragment.newInstance(itemId));
        } else if (itemId == R.id.set_item) {
            changeFragment(fragmentManager, SETFragment.newInstance(itemId));
        } else if (itemId == R.id.component_gallery_item) {
            changeFragment(fragmentManager, com.offsec.nethunter.components.ComponentGalleryFragment.newInstance(itemId));
        }
    }

    // ---- Watch (round screen) chrome -------------------------------------------
    private boolean watchUi;
    private Toolbar watchToolbar;
    // Phone + watch: the in-layout toolbar that is the support action bar.
    private Toolbar mToolbar;
    private android.content.BroadcastReceiver screenOffReceiver;
    private long steppedAsideAt = 0;
    private boolean resumedNow = false;
    private long pausedAt = 0;
    // only step aside if NetHunter itself was on screen when the display went off (onPause may arrive just before)
    private boolean hasWindowFocusAtScreenOff() {
        return resumedNow || android.os.SystemClock.elapsedRealtime() - pausedAt < 3000;
    }

    // Watch: the header has no overflow button; "Settings" at the end of the drawer shows
    // the options of the section that is open right now.
    private void openWatchSectionSettings() {
        if (mDrawerLayout != null) mDrawerLayout.closeDrawers();
        Menu m = watchToolbar != null ? watchToolbar.getMenu() : null;
        CharSequence section = mTitle != null ? mTitle : getString(R.string.app_name);
        // let the drawer finish closing before the full-screen list appears
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!com.offsec.nethunter.utils.WatchUi.showMenu(this, m, getString(R.string.watch_section_settings, section))) {
                TechToast.show(this, getString(R.string.watch_no_settings, section));
            }
        }, 250);
    }

    private void setupWatchChrome(Toolbar toolbar) {
        BaseLayoutBinding b = binding;
        if (b == null) return;
        watchToolbar = toolbar;
        TextView title = b.watchTitle;
        if (toolbar instanceof WatchToolbar && title != null) {
            ((WatchToolbar) toolbar).setTitleListener(t -> title.setText(t));
        }
        View nav = b.watchNavBtn;
        // the menu is a sheet that drops down from this button; the button turns into ⌃ to close it
        if (mDrawerLayout instanceof WatchTopSheetLayout && navigationView != null) {
            WatchTopSheetLayout sheet = (WatchTopSheetLayout) mDrawerLayout;
            sheet.setTopSheet(navigationView);
            sheet.setSheetListener(open -> {
                if (nav instanceof android.widget.ImageView) {
                    ((android.widget.ImageView) nav).setImageResource(
                            open ? R.drawable.ic_watch_menu_up : R.drawable.ic_watch_menu);
                }
            });
        }
        if (nav != null) nav.setOnClickListener(v -> {
            if (mDrawerLayout == null) return;
            if (mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                mDrawerLayout.closeDrawers();
            } else if (mDrawerLayout.getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED) {
                mDrawerLayout.openDrawer(GravityCompat.START);
            }
        });
        View menuBtn = b.watchMenuBtn;
        if (menuBtn != null) menuBtn.setOnClickListener(v ->
                com.offsec.nethunter.utils.WatchUi.showMenu(this, toolbar != null ? toolbar.getMenu() : null));
        // drawer: full screen, items kept inside the circle, compact header
        if (navigationView != null && navigationView.getChildCount() > 0) {
            View menuList = navigationView.getChildAt(0);
            float dp = getResources().getDisplayMetrics().density;
            if (menuList instanceof ViewGroup) ((ViewGroup) menuList).setClipToPadding(false);
            if (menuList instanceof androidx.recyclerview.widget.RecyclerView)
                com.offsec.nethunter.utils.WatchUi.scaleFromCentre((androidx.recyclerview.widget.RecyclerView) menuList, true);
            menuList.setPadding((int) (32 * dp), 0, (int) (32 * dp),
                    getResources().getDisplayMetrics().heightPixels / 2 - (int) (28 * dp));
        }
        // DrawerLayout caps match_parent at (width - 64dp); give it the whole round screen
        if (navigationView != null) {
            ViewGroup.LayoutParams lp = navigationView.getLayoutParams();
            lp.width = getResources().getDisplayMetrics().widthPixels;
            navigationView.setLayoutParams(lp);
        }
    }

    // Watch: the crown scrolls the open drawer, otherwise the current section.
    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
        if (watchUi && com.offsec.nethunter.utils.WatchUi.isRotary(ev)) {
            BaseLayoutBinding b = binding;
            // no root view yet (root/permission gate still up): the content lookup
            // stays null, exactly like the guarded lookup before setContentView ran.
            View root = (mDrawerLayout != null && mDrawerLayout.isDrawerOpen(GravityCompat.START))
                    ? navigationView : (b != null ? b.container : null);
            View target = com.offsec.nethunter.utils.WatchUi.findScrollable(root);
            if (target != null && com.offsec.nethunter.utils.WatchUi.scroll(target, ev, this)) return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    public void restoreActionBar() {
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setHomeButtonEnabled(true);
            ab.setDisplayHomeAsUpEnabled(true);
            ab.setDisplayShowTitleEnabled(true);
            mDrawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED);
            ab.setTitle(mTitle);
        }
    }

    public void blockActionBar() {
        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setHomeButtonEnabled(false);
            ab.setDisplayHomeAsUpEnabled(false);
            mDrawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        }
    }

    public void setDefaultSharePreference() {
        prefs.edit().putString(SharePrefTag.DUCKHUNTER_LANG_SHAREPREF_TAG, "us").apply();
        prefs.edit().putString(SharePrefTag.CHROOT_DEFAULT_BACKUP_SHAREPREF_TAG, NhPaths.APP_SD_FILES_PATH + "/backups/kalifs-backup.tar.gz").apply();
        prefs.edit().putString(SharePrefTag.CHROOT_DEFAULT_STORE_DOWNLOAD_SHAREPREF_TAG, NhPaths.SD_PATH + "/Download").apply();
    }

    private void changeFragment(FragmentManager fragmentManager, Fragment fragment) {
        if (fragmentManager.isStateSaved()) {
            fragmentManager
                    .beginTransaction()
                    .replace(R.id.container, fragment)
                    .addToBackStack(null)
                    .commitAllowingStateLoss();
        } else {
            fragmentManager
                    .beginTransaction()
                    .replace(R.id.container, fragment)
                    .addToBackStack(null)
                    .commit();
        }
    }

    private boolean isAllRequiredPermissionsGranted() {
        if (!permissionCheck.isAllPermitted(PermissionCheck.DEFAULT_PERMISSIONS)) {
            permissionCheck.checkPermissions(PermissionCheck.DEFAULT_PERMISSIONS, PermissionCheck.DEFAULT_PERMISSION_RQCODE);
            return false;
        } else {
            return true;
        }
    }

    public void showWarningDialog(String title, String message, boolean NeedToExit) {
        MaterialAlertDialogBuilder warningAD = new MaterialAlertDialogBuilder(this, R.style.DialogStyleCompat);
        warningAD.setCancelable(false);
        warningAD.setTitle(title);
        warningAD.setMessage(message);
        warningAD.setPositiveButton(getString(R.string.nh_nav_close), (dialog, which) -> {
            dialog.dismiss();
            if (NeedToExit)
                finish();
        });
        warningAD.create().show();
    }

    public void run_cmd(String cmd) {
        if (context != null) {
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
            this.startActivity(intent);
        }
    }

    // Main app broadcastReceiver to response for different actions.
    public class NethunterReceiver extends BroadcastReceiver{
        public static final String CHECKCOMPAT = BuildConfig.APPLICATION_ID + ".CHECKCOMPAT";
        public static final String BACKPRESSED = BuildConfig.APPLICATION_ID + ".BACKPRESSED";
        public static final String CHECKCHROOT = BuildConfig.APPLICATION_ID + ".CHECKCHROOT";

        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent.getAction() != null) {
                switch (intent.getAction()) {
                    case CHECKCOMPAT:
                        showWarningDialog(getString(R.string.nh_nav_cannot_run),
                            intent.getStringExtra("message"),
                            true);
                        break;
                    case BACKPRESSED:
                        isBackPressEnabled = (intent.getBooleanExtra("isEnable", true));
                        if (isBackPressEnabled) {
                            restoreActionBar();
                        } else {
                            blockActionBar();
                        }
                        break;
                    case CHECKCHROOT:
                        try{
                            if (intent.getBooleanExtra("ENABLEFRAGMENT", false)){
                                setChrootMenuEnabled(true);
                            } else {
                                setChrootMenuEnabled(false);
                                if (lastSelectedMenuItem != null &&
                                    lastSelectedMenuItem.getItemId() != R.id.nethunter_item &&
                                    lastSelectedMenuItem.getItemId() != R.id.createchroot_item &&
                                    lastSelectedMenuItem.getItemId() != R.id.wifi_item) {
                                    FragmentManager fragmentManager = getSupportFragmentManager();
                                    changeFragment(fragmentManager, NetHunterFragment.newInstance(R.id.nethunter_item));
                                }
                            }
                        } catch (Exception e) {
                            if (e.getMessage() != null) {
                                Log.e(AppNavHomeActivity.TAG, e.getMessage());
                            } else {
                                Log.e(AppNavHomeActivity.TAG, "e.getMessage is Null.");
                            }
                        }
                        break;
                }
            }
        }
    }
}
