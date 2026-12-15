package com.offsec.nethunter.SQL;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Environment;
import android.text.TextUtils;
import android.util.Log;

import com.offsec.nethunter.BuildConfig;
import com.offsec.nethunter.models.NethunterModel;
import com.offsec.nethunter.utils.VulkanChecker;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

public class NethunterSQL extends SQLiteOpenHelper {
    private final Context context;
    private static final String DATABASE_NAME = "NethunterFragment";
    private static final int DATABASE_VERSION = 2;
    private static NethunterSQL instance;
    public static final String TAG = "NethunterSQL";
    private static final String TABLE_NAME = DATABASE_NAME;
    private static final ArrayList<String> COLUMNS = new ArrayList<>();
    static {
        COLUMNS.add("id");
        COLUMNS.add("TitleName");
        COLUMNS.add("CommandforResult");
        COLUMNS.add("Delimiter");
        COLUMNS.add("RunOnCreate");
    }
    // Seed titles the home screen renders as compact rows inside its
    // System/Interfaces status cards instead of list cards. Titles are DB
    // constants (seeded here, never localized), so string equality holds.
    public static final String TITLE_KERNEL_VERSION = "Kernel Version";
    public static final String TITLE_BUSYBOX_VERSION = "Busybox Version";
    public static final String TITLE_ROOT_STATUS = "Root Status";
    public static final String TITLE_HID_STATUS = "HID Status";
    public static final String TITLE_CAN_STATUS = "CAN Status";
    public static final String TITLE_TERMINAL_STATUS = "NetHunter Terminal Status";
    private static final java.util.Set<String> STATUS_CARD_TITLES =
            java.util.Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
                    TITLE_KERNEL_VERSION, TITLE_BUSYBOX_VERSION, TITLE_ROOT_STATUS,
                    TITLE_HID_STATUS, TITLE_CAN_STATUS, TITLE_TERMINAL_STATUS)));

    /** True for the seeded probe items home shows as status-card rows (rows 1-6). */
    public static boolean isStatusCardTitle(String title) {
        return title != null && STATUS_CARD_TITLES.contains(title);
    }

    private static final String[][] nethunterData = {
            {"1", TITLE_KERNEL_VERSION, "uname -a", "\\n", "1"},
            {"2", TITLE_BUSYBOX_VERSION, "busybox_nh | head -n1", "\\n", "1"},
            {"3", TITLE_ROOT_STATUS, "su -v", "\\n", "1"},
            {"4", TITLE_HID_STATUS, "[ -n \"$(ls /dev/hidg* 2>/dev/null)\" ] && ls /dev/hidg* || { echo \"HID interface not found.\"; if [[ $(uname -r | cut -d. -f1) -ge 4 ]]; then echo \"Please enable in USB Arsenal.\"; fi }", "\\n", "1"},
            {"5", TITLE_CAN_STATUS, "busybox_nh ip -o link show | awk -F': ' '{print $2}' | grep -E '^(can|vcan|slcan)[0-9]+$' || echo \"CAN interface not found.\nPlease enable in CARsenal.\"", "\\n", "1"},
            {"6", TITLE_TERMINAL_STATUS, "[ \"$(pm list packages | grep 'com.offsec.nhterm')\" ] && echo \"NetHunter Terminal is installed.\" || echo \"NetHunter Terminal is NOT installed.\"", "\\n", "1"},
            {"7", "Network Interface Status", "ip -o addr show | busybox_nh awk '{print $2, $3, $4}'", "\\n", "1"},
            {"8", "External IP", "busybox_nh which wget > /dev/null 2>&1 && busybox_nh wget -qO - icanhazip.com || curl -s ipv4.icanhazip.com", "\\n", "0"}
    };

    public static synchronized NethunterSQL getInstance(Context context) {
        if (instance == null) {
            instance = new NethunterSQL(context.getApplicationContext());
        }
        return instance;
    }

    private NethunterSQL(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
        this.context = context;
    }

    // onCreate() and the migrations below must agree on the schema, so both
    // build it here instead of each carrying their own copy of the string.
    private static String createTableSql() {
        return "CREATE TABLE " + TABLE_NAME + " (" + COLUMNS.get(0) + " INTEGER, " +
                COLUMNS.get(1) + " TEXT, " + COLUMNS.get(2) + " TEXT, " +
                COLUMNS.get(3) + " TEXT, " + COLUMNS.get(4) + " TEXT)";
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(createTableSql());
        ContentValues initialValues = new ContentValues();
        db.beginTransaction();
        for (String[] data: nethunterData){
            initialValues.put(COLUMNS.get(0), data[0]);
            initialValues.put(COLUMNS.get(1), data[1]);
            initialValues.put(COLUMNS.get(2), data[2]);
            initialValues.put(COLUMNS.get(3), data[3]);
            initialValues.put(COLUMNS.get(4), data[4]);
            db.insert(TABLE_NAME, null, initialValues);
        }
        db.setTransactionSuccessful();
        db.endTransaction();
    }

    // Migration history:
    //  v1 (2019-11): id..RunOnCreate.
    //  v2 (2025-10): same columns; the bump existed to re-seed the default
    //      rows, and the DROP below took the user's rows with it. That is
    //      the wipe this safeRecreate wiring exists to not repeat.
    // Future bumps: add per-version steps here (plain ALTER TABLE ADD COLUMN
    // when the bump only adds columns); safeRecreate is the backstop.
    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
        // Upstream's v2 bump re-seeded defaults by wiping the table; this fork keeps user
        // rows, so repair the known-obsolete seeded probe commands in place instead.
        repairLegacyDefaults(db);
    }

    /*
     * v1-era installs kept the absolute-path probe commands of old seeds ("./system/xbin/...",
     * "/data/data/com.offsec.nethunter/scripts/bin/...") and the fallback-less "External IP"
     * seeds; those paths are exactly what upstream declared broken (they only exist when the
     * legacy /system symlink succeeded). The patterns are seed-only shapes, so a row a user
     * actually typed is not rewritten to something else.
     */
    private void repairLegacyDefaults(SQLiteDatabase db) {
        final String legacyPaths = "CommandforResult LIKE '%system/xbin/busybox_nh%' OR "
                + "CommandforResult LIKE '%/scripts/bin/busybox_nh%'";
        db.execSQL("UPDATE " + TABLE_NAME + " SET CommandforResult = ? WHERE TitleName = ? AND (" + legacyPaths + ")",
                new Object[]{nethunterData[1][2], TITLE_BUSYBOX_VERSION});
        db.execSQL("UPDATE " + TABLE_NAME + " SET CommandforResult = ? WHERE TitleName = 'Network Interface Status' AND (" + legacyPaths + ")",
                new Object[]{nethunterData[6][2]});
        db.execSQL("UPDATE " + TABLE_NAME + " SET CommandforResult = ? WHERE TitleName = 'External IP' AND ("
                        + legacyPaths + " OR CommandforResult = 'curl ifconfig.co'"
                        + " OR (CommandforResult LIKE '%wget -qO - icanhazip.com' AND CommandforResult NOT LIKE '%ipv4.icanhazip.com%'))",
                new Object[]{nethunterData[7][2]});
    }

    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        Log.w(TAG, "Downgrading database from version " + oldVersion + " to " + newVersion + ", preserving rows.");
        DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
    }

    public List<NethunterModel> bindData(List<NethunterModel> nethunterModelArrayList) {
        try (SQLiteDatabase db = getWritableDatabase();
             Cursor cursor = db.rawQuery("SELECT * FROM " + TABLE_NAME + " ORDER BY " + COLUMNS.get(0) + ";", null)) {
            while (cursor.moveToNext()) {
                int columnIndex1 = cursor.getColumnIndex(COLUMNS.get(1));
                int columnIndex2 = cursor.getColumnIndex(COLUMNS.get(2));
                int columnIndex3 = cursor.getColumnIndex(COLUMNS.get(3));
                int columnIndex4 = cursor.getColumnIndex(COLUMNS.get(4));

                String columnValue1 = columnIndex1 != -1 ? cursor.getString(columnIndex1) : null;
                String columnValue2 = columnIndex2 != -1 ? cursor.getString(columnIndex2) : null;
                String columnValue3 = columnIndex3 != -1 ? cursor.getString(columnIndex3) : null;
                String columnValue4 = columnIndex4 != -1 ? cursor.getString(columnIndex4) : null;

                // Check for GPU Info row
                if ("GPU Info".equals(columnValue1) && "vulkan_check".equals(columnValue2)) {
                    boolean supported = VulkanChecker.isVulkanSupported(context);
                    columnValue2 = supported ? "Vulkan supported" : "Vulkan NOT supported";
                    columnValue4 = "0"; // Prevent accidental execution as a shell command
                } else if ("vulkan_check".equals(columnValue2)) {
                    columnValue2 = "Invalid command: vulkan_check";
                }

                nethunterModelArrayList.add(new NethunterModel(
                        columnValue1,
                        columnValue2,
                        columnValue3,
                        columnValue4,
                        "".split("\\n")
                ));
            }
        }
        return nethunterModelArrayList;
    }

    public void addData(int targetPositionId, List<String> addData){
        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues initialValues = new ContentValues();
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " + 1 WHERE " + COLUMNS.get(0) + " >= " + targetPositionId + ";");
        initialValues.put(COLUMNS.get(0), targetPositionId);
        initialValues.put(COLUMNS.get(1), addData.get(0));
        initialValues.put(COLUMNS.get(2), addData.get(1));
        initialValues.put(COLUMNS.get(3), addData.get(2));
        initialValues.put(COLUMNS.get(4), addData.get(3));
        db.beginTransaction();
        db.insert(TABLE_NAME, null, initialValues);
        db.setTransactionSuccessful();
        db.endTransaction();
        db.close();
    }

    public void deleteData(List<Integer> selectedTargetIds){
        try (SQLiteDatabase db = this.getWritableDatabase()) {
            db.execSQL("DELETE FROM " + TABLE_NAME + " WHERE " + COLUMNS.get(0) + " in (" + TextUtils.join(",", selectedTargetIds) + ");");
            try (Cursor cursor = db.rawQuery("SELECT * FROM " + TABLE_NAME + " ORDER BY " + COLUMNS.get(0) + ";", null)) {
                while (cursor.moveToNext()) {
                    db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + cursor.getPosition() + " + 1 WHERE " + COLUMNS.get(0) + " = " + cursor.getInt(0) + ";");
                }
            }
        }
    }

    public void moveData(Integer originalPosition, Integer targetPosition){
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = -1 WHERE " + COLUMNS.get(0) + " = " + (originalPosition + 1) + ";");
        if (originalPosition < targetPosition) {
            db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " - 1 WHERE " + COLUMNS.get(0) + " > " +
                    (originalPosition + 1) + " AND " + COLUMNS.get(0) + " <= " + (targetPosition + 1) + ";");
        } else {
            db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " + 1 WHERE " + COLUMNS.get(0) + " > " +
                    targetPosition + " AND " + COLUMNS.get(0) + " <= " + (originalPosition + 1) + ";");
        }
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + (targetPosition + 1) + " WHERE " + COLUMNS.get(0) + " = -1;");
        db.close();
    }

    public void editData(Integer targetPosition, List<String> editData){
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(1) + " = '" + editData.get(0).replace("'", "''") + "', " +
                COLUMNS.get(2) + " = '" + editData.get(1).replace("'", "''") + "', " +
                COLUMNS.get(3) + " = '" + editData.get(2).replace("'", "''") + "', " +
                COLUMNS.get(4) + " = '" + editData.get(3).replace("'", "''") + "'" +
                " WHERE " + COLUMNS.get(0) + " = " + (targetPosition + 1));
        db.close();
    }

    public void resetData(){
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_NAME);
        db.execSQL("CREATE TABLE " + TABLE_NAME + " (" + COLUMNS.get(0) + " INTEGER, " +
                COLUMNS.get(1) + " TEXT, " + COLUMNS.get(2) +  " TEXT, " + COLUMNS.get(3) + " TEXT, " + COLUMNS.get(4) + " TEXT)");
        ContentValues initialValues = new ContentValues();
        db.beginTransaction();
        for (String[] data: nethunterData){
            initialValues.put(COLUMNS.get(0), data[0]);
            initialValues.put(COLUMNS.get(1), data[1]);
            initialValues.put(COLUMNS.get(2), data[2]);
            initialValues.put(COLUMNS.get(3), data[3]);
            initialValues.put(COLUMNS.get(4), data[4]);
            db.insert(TABLE_NAME, null, initialValues);
        }
        db.setTransactionSuccessful();
        db.endTransaction();
        db.close();
    }

    public String backupData(String storedDBpath) {
        try {
            File data = Environment.getDataDirectory();
            File sd = Environment.getExternalStorageDirectory();
            String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + getDatabaseName();
            if (sd.canWrite()) {
                File currentDB = new File(currentDBPath);
                File backupDB = new File(storedDBpath);
                if (currentDB.exists()) {
                    try (FileInputStream fis = new FileInputStream(currentDB);
                         FileChannel src = fis.getChannel();
                         FileOutputStream fos = new FileOutputStream(backupDB);
                         FileChannel dst = fos.getChannel()) {
                        dst.transferFrom(src, 0, src.size());
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "backupData failed", e);
            return e.toString();
        }
        return null;
    }

    public String restoreData(String storedDBpath) {
        if (!new File(storedDBpath).exists()) {
            return "db file not found.";
        }
        if (!verifyDB(storedDBpath)) {
            return "invalid columns format.";
        }
        try {
            File data = Environment.getDataDirectory();
            File sd = Environment.getExternalStorageDirectory();
            String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + getDatabaseName();
            if (sd.canWrite()) {
                File currentDB = new File(currentDBPath);
                File backupDB = new File(storedDBpath);
                if (backupDB.exists()) {
                    try (FileInputStream fis = new FileInputStream(backupDB);
                         FileChannel src = fis.getChannel();
                         FileOutputStream fos = new FileOutputStream(currentDB);
                         FileChannel dst = fos.getChannel()) {
                        dst.transferFrom(src, 0, src.size());
                    } catch (FileNotFoundException e) {
                        Log.e(TAG, "restoreData file not found: " + storedDBpath, e);
                        return "File not found: " + e.getMessage();
                    } catch (IOException e) {
                        Log.e(TAG, "restoreData I/O error while copying db from: " + storedDBpath, e);
                        return "I/O error: " + e.getMessage();
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "restoreData unexpected error", e);
            return e.toString();
        }
        return null;
    }

    private boolean verifyDB(String storedDBpath){
        try (SQLiteDatabase tempDB = SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READWRITE)) {
            try (Cursor c = tempDB.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='" + TABLE_NAME + "'", null)) {
                if (c.getCount() != 1) return false;
            }
            try (Cursor c = tempDB.query(TABLE_NAME, null, null, null, null, null, null)) {
                String[] tempColumnNames = c.getColumnNames();
                if (tempColumnNames.length != COLUMNS.size()) {
                    return false;
                }
                for (int i = 0; i < tempColumnNames.length; i++){
                    if (!tempColumnNames[i].equals(COLUMNS.get(i))){
                        return false;
                    }
                }
            }
            return true;
        }
    }
}
