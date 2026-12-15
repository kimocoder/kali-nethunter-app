package com.offsec.nethunter.SQL;

import android.content.ContentValues;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.os.Environment;
import android.util.Log;

import androidx.annotation.NonNull;

import com.offsec.nethunter.BuildConfig;
import com.offsec.nethunter.models.CustomCommandsModel;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

public class CustomCommandsSQL extends SQLiteOpenHelper {
    private static CustomCommandsSQL instance;
    private static final String DATABASE_NAME = "CustomCommandsFragment";
    private final Context appContext;
    private static final String TAG = "CustomCommandsSQL";
    private static final String TABLE_NAME = DATABASE_NAME;
    private static final ArrayList<String> COLUMNS = new ArrayList<>();
    private static final String[][] customcommandsData = {
            {"1", "Update Kali Metapackages",
                    "echo -ne \"\\033]0;Updating Kali\\007\" && clear;apt update && apt -y upgrade",
                    "kali", "interactive", "0"},
            {"2", "Start wlan0 in monitor mode",
                    "echo -ne \"\\033]0;Wlan0 Monitor Mode\\007\" && clear;sh '" + NhPaths.APP_SD_FILES_PATH + "/modules/start-monitormode.sh' && sleep 2 && exit",
                    "android", "interactive", "0"},
            {"3", "Stop wlan0 monitor mode",
                    "echo -ne \"\\033]0;Stopping Wlan0 Mon Mode\\007\" && clear;sh '" + NhPaths.APP_SD_FILES_PATH + "/modules/stop-monitormode.sh' && sleep 2 && exit",
                    "android", "interactive", "0"},
            {"4", "Start wlan1 in monitor mode",
                    "echo -ne \"\\033]0;Wlan1 monitor mode\\007\" && clear;ip link set wlan1 down && iw wlan1 set monitor control && ip link set wlan1 up;sleep 2 && exit",
                    "kali", "interactive", "0"},
            {"5", "Launch Wifite",
                    "echo -ne \"\\033]0;Wifite\\007\" && clear;bash /sdcard/nh_files/modules/start-wifite.sh && sleep 2 && exit",
                    "kali", "interactive", "0"},
    };

    public static synchronized CustomCommandsSQL getInstance(Context context){
        if (instance == null) {
            instance = new CustomCommandsSQL(context.getApplicationContext());
        }
        return instance;
    }

    private CustomCommandsSQL(Context context) {
        super(context, DATABASE_NAME, null, 3);
        this.appContext = context.getApplicationContext();
        COLUMNS.add("id");
        COLUMNS.add("CommandLabel");
        COLUMNS.add("Command");
        COLUMNS.add("RuntimeEnv");
        COLUMNS.add("ExecutionMode");
        COLUMNS.add("RunOnBoot");
    }

    // onCreate() and the migrations below must agree on the schema, so both
    // build it here instead of each carrying their own copy of the string.
    private static String createTableSql() {
        return "CREATE TABLE " + TABLE_NAME + " (" + COLUMNS.get(0) + " INTEGER, " +
                COLUMNS.get(1) + " TEXT, " + COLUMNS.get(2) + " TEXT, " +
                COLUMNS.get(3) + " TEXT, " + COLUMNS.get(4) + " TEXT, " +
                COLUMNS.get(5) + " INTEGER)";
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(createTableSql());
        if (new File(NhPaths.APP_DATABASE_PATH + "/KaliLaunchers").exists()) {
            convertOldDBtoNewDB(db);
        } else {
            ContentValues initialValues = new ContentValues();
            db.beginTransaction();
            for (String[] data : customcommandsData) {
                initialValues.put(COLUMNS.get(0), data[0]);
                initialValues.put(COLUMNS.get(1), data[1]);
                initialValues.put(COLUMNS.get(2), data[2]);
                initialValues.put(COLUMNS.get(3), data[3]);
                initialValues.put(COLUMNS.get(4), data[4]);
                initialValues.put(COLUMNS.get(5), data[5]);
                db.insert(TABLE_NAME, null, initialValues);
            }
            db.setTransactionSuccessful();
            db.endTransaction();
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Migration history (dug out of git):
        //  v1 (2019-11, MVVM rework): the six columns above, unchanged since.
        //  v2: never shipped; the version jumped straight to 3 (2020-01) for
        //      the backup-format checks in restoreData(), same schema.
        //  v3: current, same columns, so v1/v2 installs need no column work.
        // The empty body this replaces silently ignored every bump after 3;
        // any future step without an explicit case now rebuilds through
        // safeRecreate and keeps every row it can.
        for (int version = oldVersion + 1; version <= newVersion; version++) {
            switch (version) {
                case 2: // never shipped, schema identical to v1
                    break;
                case 3: // backup-format bump only, schema identical
                    break;
                default:
                    DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
                    break;
            }
        }
    }

    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // App downgrade: rebuild for the schema this APK expects, keep the
        // rows. The framework default here throws, which crashed on open.
        DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
    }

    public List<CustomCommandsModel> bindData(List<CustomCommandsModel> list) {
        // Heal tables left gapped/duplicated by the old move/delete before positions are handed out.
        healIds(getWritableDatabase());
        try (SQLiteDatabase db = getWritableDatabase();
             Cursor cursor = db.rawQuery("SELECT * FROM " + TABLE_NAME + " ORDER BY " + COLUMNS.get(0) + ", rowid;", null)) {
            while (cursor.moveToNext()) {
                int i1 = cursor.getColumnIndex(COLUMNS.get(1));
                int i2 = cursor.getColumnIndex(COLUMNS.get(2));
                int i3 = cursor.getColumnIndex(COLUMNS.get(3));
                int i4 = cursor.getColumnIndex(COLUMNS.get(4));
                int i5 = cursor.getColumnIndex(COLUMNS.get(5));
                if (i1 >= 0 && i2 >= 0 && i3 >= 0 && i4 >= 0 && i5 >= 0) {
                    list.add(new CustomCommandsModel(
                            cursor.getString(i1),
                            cursor.getString(i2),
                            cursor.getString(i3),
                            cursor.getString(i4),
                            cursor.getString(i5)
                    ));
                }
            }
        }
        return list;
    }

    public void addData(int targetPositionId, @NonNull List<String> data) {
        SQLiteDatabase db = this.getWritableDatabase();
        ContentValues values = new ContentValues();
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " + 1 WHERE " + COLUMNS.get(0) + " >= " + targetPositionId + ";");
        values.put(COLUMNS.get(0), targetPositionId);
        values.put(COLUMNS.get(1), data.get(0));
        values.put(COLUMNS.get(2), data.get(1));
        values.put(COLUMNS.get(3), data.get(2));
        values.put(COLUMNS.get(4), data.get(3));
        values.put(COLUMNS.get(5), data.get(4));
        db.beginTransaction();
        db.insert(TABLE_NAME, null, values);
        db.setTransactionSuccessful();
        db.endTransaction();
        db.close();
    }

    // selectedTargetIds are display positions + 1 (see CustomCommandsData.deleteData);
    // resolve them against the display order so a stray id can't miss its row.
    public void deleteData(List<Integer> selectedTargetIds){
        SQLiteDatabase db = this.getWritableDatabase();
        db.beginTransaction();
        try {
            List<Long> rowIds = rowIdsInDisplayOrder(db);
            List<Long> kept = new ArrayList<>();
            for (int i = 0; i < rowIds.size(); i++) {
                if (selectedTargetIds.contains(i + 1)) {
                    db.execSQL("DELETE FROM " + TABLE_NAME + " WHERE rowid = " + rowIds.get(i) + ";");
                } else {
                    kept.add(rowIds.get(i));
                }
            }
            renumberIds(db, kept);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    // Reorders by display position and rewrites every id, in one transaction:
    // the old shift-by-range updates left duplicate or gapped ids whenever the
    // table wasn't already a clean 1..N.
    public void moveData(Integer originalPosition, Integer targetPosition) {
        SQLiteDatabase db = this.getWritableDatabase();
        db.beginTransaction();
        try {
            List<Long> rowIds = rowIdsInDisplayOrder(db);
            if (originalPosition >= 0 && originalPosition < rowIds.size()) {
                Long moved = rowIds.remove((int) originalPosition);
                rowIds.add(Math.max(0, Math.min(targetPosition, rowIds.size())), moved);
            }
            renumberIds(db, rowIds);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
            db.close();
        }
    }

    // Ids double as display positions (edit/delete address rows by position + 1),
    // so they must be exactly 1..N in display order. Rows are addressed by rowid
    // (stable: id is a plain column, not the rowid alias) and parked above every
    // existing id first, so even a restored table with a unique id never collides.
    private static List<Long> rowIdsInDisplayOrder(SQLiteDatabase db) {
        List<Long> rowIds = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT rowid FROM " + TABLE_NAME + " ORDER BY " + COLUMNS.get(0) + ", rowid;", null)) {
            while (c.moveToNext()) rowIds.add(c.getLong(0));
        }
        return rowIds;
    }

    private static void healIds(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT COUNT(*), COUNT(DISTINCT " + COLUMNS.get(0) + "), MIN(" + COLUMNS.get(0) + "), MAX(" + COLUMNS.get(0) + ") FROM " + TABLE_NAME + ";", null)) {
            if (!c.moveToFirst() || c.getLong(0) == 0) return;
            long n = c.getLong(0);
            if (c.getLong(1) == n && !c.isNull(2) && c.getLong(2) == 1 && c.getLong(3) == n) return;
        }
        db.beginTransaction();
        try {
            renumberIds(db, rowIdsInDisplayOrder(db));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void renumberIds(SQLiteDatabase db, List<Long> rowIdsInOrder) {
        long offset;
        try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(ABS(" + COLUMNS.get(0) + ")), 0) + COUNT(*) + 1 FROM " + TABLE_NAME + ";", null)) {
            offset = c.moveToFirst() ? c.getLong(0) : rowIdsInOrder.size() + 1;
        }
        try (SQLiteStatement park = db.compileStatement("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = ? WHERE rowid = ?;")) {
            for (int i = 0; i < rowIdsInOrder.size(); i++) {
                park.bindLong(1, offset + i + 1);
                park.bindLong(2, rowIdsInOrder.get(i));
                park.executeUpdateDelete();
            }
        }
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " - " + offset + " WHERE " + COLUMNS.get(0) + " > " + offset + ";");
    }

    public void editData(Integer targetPosition, List<String> editData){
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(1) + " = '" + editData.get(0).replace("'", "''") + "', " +
                COLUMNS.get(2) + " = '" + editData.get(1).replace("'", "''") + "', " +
                COLUMNS.get(3) + " = '" + editData.get(2).replace("'", "''") + "', " +
                COLUMNS.get(4) + " = '" + editData.get(3).replace("'", "''") + "', " +
                COLUMNS.get(5) + " = '" + editData.get(4).replace("'", "''") + "'" +
                " WHERE " + COLUMNS.get(0) + " = " + (targetPosition + 1));
        db.close();
    }

    public void resetData(){
        SQLiteDatabase db = this.getWritableDatabase();
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_NAME);
        db.execSQL("CREATE TABLE " + TABLE_NAME + " (" + COLUMNS.get(0) + " INTEGER, " +
                COLUMNS.get(1) + " TEXT, " +
                COLUMNS.get(2) + " TEXT, " +
                COLUMNS.get(3) + " TEXT, " +
                COLUMNS.get(4) + " TEXT, " +
                COLUMNS.get(5) + " TEXT);");
        ContentValues values = new ContentValues();
        db.beginTransaction();
        for (String[] data: customcommandsData){
            values.put(COLUMNS.get(0), data[0]);
            values.put(COLUMNS.get(1), data[1]);
            values.put(COLUMNS.get(2), data[2]);
            values.put(COLUMNS.get(3), data[3]);
            values.put(COLUMNS.get(4), data[4]);
            values.put(COLUMNS.get(5), data[5]);
            db.insert(TABLE_NAME, null, values);
        }
        db.setTransactionSuccessful();
        db.endTransaction();
        db.close();
    }

    public String backupData(String storedDBpath) {
        try {
            File data = Environment.getDataDirectory();
            String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + DATABASE_NAME;
            File currentDB = new File(currentDBPath);
            File backupDB = new File(storedDBpath);
            if (currentDB.exists()) {
                try (FileInputStream fis = new FileInputStream(currentDB);
                     FileOutputStream fos = new FileOutputStream(backupDB);
                     FileChannel src = fis.getChannel();
                     FileChannel dst = fos.getChannel()) {
                    dst.transferFrom(src, 0, src.size());
                } catch (IOException e) {
                    Log.e(TAG, e.toString());
                }
            }
        } catch (Exception e) {
            Log.e(TAG, e.toString());
        }
        return null;
    }

    public String restoreData(String storedDBpath) {
        if (!new File(storedDBpath).exists()) return null;
        if (SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READONLY).getVersion() != 3) return null;
        if (!verifyDB(storedDBpath)) return null;
        try {
            File sd = appContext.getExternalFilesDir(null);
            File data = Environment.getDataDirectory();
            if (sd != null && sd.canWrite()) {
                String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + DATABASE_NAME;
                File currentDB = new File(currentDBPath);
                File backupDB = new File(storedDBpath);
                if (currentDB.exists()) {
                    try (FileInputStream fis = new FileInputStream(backupDB);
                         FileOutputStream fos = new FileOutputStream(currentDB);
                         FileChannel src = fis.getChannel();
                         FileChannel dst = fos.getChannel()) {
                        dst.transferFrom(src, 0, src.size());
                    } catch (IOException e) {
                        Log.e(TAG, "Error during file transfer: " + e.getMessage());
                    }
                }
            }
        } catch (IllegalStateException | SecurityException e) {
            Log.e(TAG, "Unexpected error: " + e.getMessage());
        }
        return null;
    }

    private boolean verifyDB(String storedDBpath){
        SQLiteDatabase tempDB = SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READWRITE);
        boolean ok = ifTableExists(tempDB, TABLE_NAME);
        tempDB.close();
        return ok;
    }

    private boolean isOldDB(String storedDBpath) {
        try (SQLiteDatabase tempDB = SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READWRITE)) {
            String oldDBTableName = "LAUNCHERS";
            return ifTableExists(tempDB, oldDBTableName);
        }
    }

    private boolean restoreOldDBtoNewDB(String storedDBpath) {
        try (SQLiteDatabase tempDB = SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READWRITE)) {
            convertOldDBtoNewDB(tempDB);
            return true;
        } catch (Exception e) {
            Log.e(TAG, e.toString());
            return false;
        }
    }

    private void convertOldDBtoNewDB(SQLiteDatabase currentDB) {
        currentDB.execSQL("ATTACH DATABASE ? AS oldDB", new String[]{NhPaths.APP_DATABASE_PATH + "/KaliLaunchers"});
        currentDB.execSQL("INSERT INTO " + TABLE_NAME + "(" + COLUMNS.get(0) + "," +
                COLUMNS.get(1) + "," + COLUMNS.get(2) + "," + COLUMNS.get(3) + "," +
                COLUMNS.get(4) + "," + COLUMNS.get(5) + ")" +
                " SELECT id, CommandLabel, Command, RuntimeEnv, ExecutionMode, RunOnBoot FROM oldDB.LAUNCHERS;");
        currentDB.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(3) + " = LOWER(" + COLUMNS.get(3) + ");");
        currentDB.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(4) + " = LOWER(" + COLUMNS.get(4) + ");");
        SQLiteDatabase.deleteDatabase(new File(NhPaths.APP_DATABASE_PATH + "/KaliLaunchers"));
    }

    private boolean ifTableExists (SQLiteDatabase tempDB, String tableName) {
        boolean exists = false;
        try (Cursor c = tempDB.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='" + tableName + "'", null)) {
            exists = c.getCount() == 1;
        } catch (Exception e) {
            Log.e(TAG, e.toString());
        }
        return exists;
    }
}
