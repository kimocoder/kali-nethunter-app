package com.offsec.nethunter.SQL;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.database.sqlite.SQLiteStatement;
import android.os.Environment;
import android.util.Log;

import com.offsec.nethunter.BuildConfig;
import com.offsec.nethunter.models.KaliServicesModel;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

public class KaliServicesSQL extends SQLiteOpenHelper {
	private static KaliServicesSQL instance;
    private final Context appContext;
	private static final String DATABASE_NAME = "KaliServicesFragment";
	public static final String TAG = "KaliServicesSQL";
	private static final String TABLE_NAME = DATABASE_NAME;
	private static final ArrayList<String> COLUMNS = new ArrayList<>();
	static {
		COLUMNS.add("id");
		COLUMNS.add("ServiceName");
		COLUMNS.add("CommandforStartService");
		COLUMNS.add("CommandforStopService");
		COLUMNS.add("CommandforCheckServiceStatus");
		COLUMNS.add("RunOnChrootStart");
	}
	private static final String[][] kaliserviceData = {
			{"1", "Apache", "service apache2 start", "service apache2 stop", "apache2", "0"},
			{"2", "Bluetooth", "service bluetooth start", "service bluetooth stop", "bluetoothd", "0"},
			{"3", "DBus", "service dbus start", "service dbus stop", "dbus-daemon", "0"},
			{"4", "DNSmasq", "service dnsmasq start", "service dnsmasq stop", "dnsmasq", "0"},
			{"5", "GPSd", "service gpsd start", "service gpsd stop", "gpsd", "0"},
			{"6", "PostgreSQL", "service postgresql start", "service postgresql stop", "postgres", "0"},
			{"7", "SSH", "service ssh start", "service ssh stop", "sshd", "0"},
			{"8", "Networking", "service networking start", "service networking stop", "networking", "0"},
	};

	public static synchronized KaliServicesSQL getInstance(Context context) {
		if (instance == null) {
			instance = new KaliServicesSQL(context.getApplicationContext());
		}
		return instance;
	}

	private KaliServicesSQL(Context context) {
		super(context, DATABASE_NAME, null, 1);
		this.appContext = context.getApplicationContext();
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
		ContentValues initialValues = new ContentValues();
		db.beginTransaction();
		for (String[] data: kaliserviceData){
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

	// Migration history:
	//  v1 (2019-12): id..RunOnChrootStart, seeded with the 8 services above.
	// Only v1 has ever shipped, so there is no real step to walk yet. The old
	// body was DROP + reseed, which erased every service the user had added
	// or edited. Future bumps: add per-version steps here (plain ALTER TABLE
	// ADD COLUMN when the bump only adds columns); safeRecreate is the
	// backstop that keeps an unhandled bump from wiping the table.
	// Seed names were ALL CAPS until 2026-12; they are proper case now
	// (STYLE.md sentence-case law). Seeds only reach fresh databases —
	// onCreate and resetData — so no version bump and no migration rewrites
	// what an install already shows.
	@Override
	public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
		DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
	}

	// App downgrade: rebuild for the schema this APK expects, keep the rows.
	// The framework default here throws, which crashed on open.
	@Override
	public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
		DbMigrations.safeRecreate(db, TABLE_NAME, createTableSql(), COLUMNS);
	}

	public List<KaliServicesModel> bindData(List<KaliServicesModel> kaliServicesModelArrayList) {
		// Heal tables left gapped/duplicated by the old move/delete before positions are handed out.
		healIds(getWritableDatabase());
		try (SQLiteDatabase db = getWritableDatabase();
			 Cursor cursor = db.rawQuery("SELECT * FROM " + TABLE_NAME + " ORDER BY " + COLUMNS.get(0) + ", rowid;", null)) {
			while (cursor.moveToNext()) {
				int columnIndex1 = cursor.getColumnIndex(COLUMNS.get(1));
				int columnIndex2 = cursor.getColumnIndex(COLUMNS.get(2));
				int columnIndex3 = cursor.getColumnIndex(COLUMNS.get(3));
				int columnIndex4 = cursor.getColumnIndex(COLUMNS.get(4));
				int columnIndex5 = cursor.getColumnIndex(COLUMNS.get(5));

				String columnValue1 = columnIndex1 != -1 ? cursor.getString(columnIndex1) : null;
				String columnValue2 = columnIndex2 != -1 ? cursor.getString(columnIndex2) : null;
				String columnValue3 = columnIndex3 != -1 ? cursor.getString(columnIndex3) : null;
				String columnValue4 = columnIndex4 != -1 ? cursor.getString(columnIndex4) : null;
				String columnValue5 = columnIndex5 != -1 ? cursor.getString(columnIndex5) : null;

				kaliServicesModelArrayList.add(new KaliServicesModel(
						columnValue1,
						columnValue2,
						columnValue3,
						columnValue4,
						columnValue5,
						"[-] Service is NOT running"
				));
			}
		}
		return kaliServicesModelArrayList;
	}

	public void addData(int targetPositionId, List<String> Data) {
		SQLiteDatabase db = this.getWritableDatabase();
		ContentValues initialValues = new ContentValues();
		db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(0) + " = " + COLUMNS.get(0) + " + 1 WHERE " + COLUMNS.get(0) + " >= " + targetPositionId + ";");
		initialValues.put(COLUMNS.get(0), targetPositionId);
		initialValues.put(COLUMNS.get(1), Data.get(0));
		initialValues.put(COLUMNS.get(2), Data.get(1));
		initialValues.put(COLUMNS.get(3), Data.get(2));
		initialValues.put(COLUMNS.get(4), Data.get(3));
		initialValues.put(COLUMNS.get(5), Data.get(4));
		db.beginTransaction();
		db.insert(TABLE_NAME, null, initialValues);
		db.setTransactionSuccessful();
		db.endTransaction();
		db.close();
	}

	// selectedTargetIds are display positions + 1 (see KaliServicesData.deleteData);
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

	public void editData(Integer targetPosition, List<String> editData) {
		SQLiteDatabase db = this.getWritableDatabase();
		db.execSQL("UPDATE " + TABLE_NAME + " SET " + COLUMNS.get(1) + " = '" + editData.get(0).replace("'", "''") + "', " +
				COLUMNS.get(2) + " = '" + editData.get(1).replace("'", "''") + "', " +
				COLUMNS.get(3) + " = '" + editData.get(2).replace("'", "''") + "', " +
				COLUMNS.get(4) + " = '" + editData.get(3).replace("'", "''") + "', " +
				COLUMNS.get(5) + " = '" + editData.get(4).replace("'", "''") + "'" +
				" WHERE " + COLUMNS.get(0) + " = " + (targetPosition + 1));
		db.close();
	}

	public void resetData() {
		SQLiteDatabase db = this.getWritableDatabase();
		db.execSQL("DROP TABLE IF EXISTS " + TABLE_NAME);
		db.execSQL("CREATE TABLE " + TABLE_NAME + " (" + COLUMNS.get(0) + " INTEGER, " +
				COLUMNS.get(1) + " TEXT, " + COLUMNS.get(2) + " TEXT, " + COLUMNS.get(3) + " TEXT, " +
				COLUMNS.get(4) + " TEXT, " + COLUMNS.get(5) + " INTEGER)");
		ContentValues initialValues = new ContentValues();
		db.beginTransaction();
		for (String[] data: kaliserviceData){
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
		db.close();
	}

    public String backupData(String storedDBpath) {
        try {
            File data = Environment.getDataDirectory();
            File sd = appContext.getExternalFilesDir(null);
            String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + getDatabaseName();
            if (sd != null && sd.canWrite()) {
                File currentDB = new File(currentDBPath);
                File backupDB = new File(storedDBpath);
                if (currentDB.exists()) {
                    try (FileInputStream fis = new FileInputStream(currentDB);
                         FileOutputStream fos = new FileOutputStream(backupDB);
                         FileChannel src = fis.getChannel();
                         FileChannel dst = fos.getChannel()) {
                        dst.transferFrom(src, 0, src.size());
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "backupData failed", e); // or "restoreData failed" where appropriate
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
            File sd = appContext.getExternalFilesDir(null);
            String currentDBPath = data.getAbsolutePath() + "/data/" + BuildConfig.APPLICATION_ID + "/databases/" + getDatabaseName();
            if (sd != null && sd.canWrite()) {
                File currentDB = new File(currentDBPath);
                File backupDB = new File(storedDBpath);
                if (backupDB.exists()) {
                    try (FileInputStream fis = new FileInputStream(backupDB);
                         FileOutputStream fos = new FileOutputStream(currentDB);
                         FileChannel src = fis.getChannel();
                         FileChannel dst = fos.getChannel()) {
                        dst.transferFrom(src, 0, src.size());
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "restoreData failed", e);
            return e.toString();
        }
        return null;
    }

	private boolean verifyDB(String storedDBpath) {
		try (SQLiteDatabase tempDB = SQLiteDatabase.openDatabase(storedDBpath, null, SQLiteDatabase.OPEN_READWRITE)) {
			try (Cursor c = tempDB.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name='" + TABLE_NAME + "'", null)) {
				if (c.getCount() != 1) return false;
			}
			try (Cursor c = tempDB.query(TABLE_NAME, null, null, null, null, null, null)) {
				String[] tempColumnNames = c.getColumnNames();
				if (tempColumnNames.length != COLUMNS.size()) {
					return false;
				}
				for (int i = 0; i < tempColumnNames.length; i++) {
					if (!tempColumnNames[i].equals(COLUMNS.get(i))) {
						return false;
					}
				}
			}
			return true;
		}
	}
}
