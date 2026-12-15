package com.offsec.nethunter.SQL;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Data-preserving table migrations for the app's hand-rolled SQLiteOpenHelpers.
 *
 * Every onUpgrade()/onDowngrade() used to be DROP TABLE + onCreate(), so any
 * version bump erased whatever the user had put into the table. safeRecreate()
 * instead renames the old table aside, builds the fresh schema, copies every
 * column the two schemas still share. One transaction, so the move either
 * lands whole or leaves the database exactly as it was.
 */
public final class DbMigrations {

    private static final String TAG = "DbMigrations";

    private DbMigrations() {
    }

    /**
     * Rebuild tableName with createSql and carry the old rows over.
     *
     * Old columns missing from columnList are dropped; new columns missing
     * from the old table stay at their default (usually NULL). Both sides of
     * that are logged. Pass the exact CREATE TABLE statement onCreate() uses
     * so the two schemas cannot drift apart.
     */
    public static void safeRecreate(SQLiteDatabase db, String tableName, String createSql, List<String> columnList) {
        if (!tableExists(db, tableName)) {
            // Fresh file, or a table this schema never had: nothing to keep.
            db.execSQL(createSql);
            Log.i(TAG, tableName + ": no previous table, created fresh");
            return;
        }

        List<String> oldColumns = tableColumns(db, tableName);
        List<String> sharedColumns = new ArrayList<>();
        for (String column : columnList) {
            if (oldColumns.contains(column)) {
                sharedColumns.add(column);
            }
        }

        String backupTable = nextBackupName(db, tableName);

        db.beginTransaction();
        try {
            db.execSQL("ALTER TABLE " + tableName + " RENAME TO " + backupTable);
            db.execSQL(createSql);
            if (sharedColumns.isEmpty()) {
                // Total schema change with nothing in common: park the old
                // rows under the backup name instead of destroying them: a
                // hand recovery beats a silent wipe. nextBackupName() steps
                // past it on the next attempt.
                Log.w(TAG, tableName + ": no shared columns; " + countRows(db, backupTable)
                        + " row(s) parked in " + backupTable + " for manual recovery");
            } else {
                String columnSql = TextUtils.join(",", sharedColumns);
                db.execSQL("INSERT INTO " + tableName + " (" + columnSql + ")"
                        + " SELECT " + columnSql + " FROM " + backupTable);
                Log.i(TAG, tableName + ": schema rebuilt, " + countRows(db, tableName) + "/"
                        + countRows(db, backupTable) + " row(s) carried over"
                        + describeColumnDiff(oldColumns, columnList));
                db.execSQL("DROP TABLE " + backupTable);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // Actual column names of a table, read straight from the file; never
    // assume the old schema looked like the new one.
    private static List<String> tableColumns(SQLiteDatabase db, String tableName) {
        List<String> columns = new ArrayList<>();
        try (Cursor cursor = db.rawQuery("PRAGMA table_info(" + tableName + ")", null)) {
            int nameIndex = cursor.getColumnIndex("name");
            while (cursor.moveToNext()) {
                columns.add(cursor.getString(nameIndex));
            }
        }
        return columns;
    }

    // <table>_old_1, _old_2, ... - pick a name no earlier (crashed) migration
    // already left behind, so a retry never clobbers its own backup.
    private static String nextBackupName(SQLiteDatabase db, String tableName) {
        int highest = 0;
        try (Cursor cursor = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE '"
                + tableName + "_old_%'", null)) {
            while (cursor.moveToNext()) {
                String suffix = cursor.getString(0).substring(tableName.length() + "_old_".length());
                try {
                    highest = Math.max(highest, Integer.parseInt(suffix));
                } catch (NumberFormatException ignored) {
                    // not one of ours, skip it
                }
            }
        }
        return tableName + "_old_" + (highest + 1);
    }

    private static boolean tableExists(SQLiteDatabase db, String tableName) {
        try (Cursor cursor = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='"
                + tableName + "'", null)) {
            return cursor.moveToFirst();
        }
    }

    private static int countRows(SQLiteDatabase db, String tableName) {
        try (Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + tableName, null)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    private static String describeColumnDiff(List<String> oldColumns, List<String> newColumns) {
        List<String> dropped = new ArrayList<>();
        for (String column : oldColumns) {
            if (!newColumns.contains(column)) {
                dropped.add(column);
            }
        }
        List<String> fresh = new ArrayList<>();
        for (String column : newColumns) {
            if (!oldColumns.contains(column)) {
                fresh.add(column);
            }
        }
        String diff = "";
        if (!dropped.isEmpty()) {
            diff += "; dropped old columns " + dropped;
        }
        if (!fresh.isEmpty()) {
            diff += "; new columns left default " + fresh;
        }
        return diff;
    }
}
