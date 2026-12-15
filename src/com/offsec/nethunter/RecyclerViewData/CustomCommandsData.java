package com.offsec.nethunter.RecyclerViewData;

import android.content.Context;
import android.content.Intent;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.offsec.nethunter.Executor.CustomCommandsExecutor;
import com.offsec.nethunter.SQL.CustomCommandsSQL;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.models.CustomCommandsModel;
import com.offsec.nethunter.service.NotificationChannelService;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class CustomCommandsData {
	/** DB values for RuntimeEnv / ExecutionMode; raw tokens, never localized. */
	public static final String ENV_ANDROID = "android";
	public static final String ENV_KALI = "kali";
	public static final String MODE_INTERACTIVE = "interactive";
	public static final String MODE_BACKGROUND = "background";

	private static CustomCommandsData instance;
	public static boolean isDataInitiated = false;
	private final ArrayList<CustomCommandsModel> customCommandsModelArrayList = new ArrayList<>();
	private final MutableLiveData<List<CustomCommandsModel>> data = new MutableLiveData<>();
	private final MutableLiveData<RunInfo> lastRun = new MutableLiveData<>();
	public List<CustomCommandsModel> customCommandsModelListFull;

	/** One background run: the model that ran plus the command's real state. */
	public static final class RunInfo {
		public final CustomCommandsModel model;
		public final CommandState state;

		RunInfo(CustomCommandsModel model, CommandState state) {
			this.model = model;
			this.state = state;
		}
	}

	public static synchronized CustomCommandsData getInstance() {
		if (instance == null) {
			instance = new CustomCommandsData();
		}
		return instance;
	}

	public MutableLiveData<List<CustomCommandsModel>> getCustomCommandsModels(Context context) {
		if (!isDataInitiated) {
			List<CustomCommandsModel> boundData = CustomCommandsSQL.getInstance(context).bindData(customCommandsModelArrayList);
			if (boundData != null) {
				data.setValue(boundData);
				customCommandsModelListFull = new ArrayList<>(Objects.requireNonNull(data.getValue()));
				isDataInitiated = true;
			}
		}
		return data;
	}

	public MutableLiveData<List<CustomCommandsModel>> getCustomCommandsModels() {
		return data;
	}

	/** Life of the most recent background command; drives the status card and rows. */
	public LiveData<RunInfo> getLastRun() {
		return lastRun;
	}

	/**
	 * Background run that cannot lie: the command goes through RootCommand
	 * (root on the phone or wrapped in the chroot) and the published state is
	 * whatever that run reports — RUNNING while it executes, then
	 * Succeeded/Failed from the real exit code. The legacy companion
	 * notifications (start + result wording) keep working.
	 */
	public void runBackgroundCommand(final CustomCommandsModel model, Context context) {
		if (model == null) return;
		final String command = model.getCommand();
		if (command == null || command.trim().isEmpty()) return;
		final Context appContext = context.getApplicationContext();
		final boolean inKali = ENV_KALI.equals(model.getRuntimeEnv());

		appContext.startService(new Intent(appContext, NotificationChannelService.class)
				.setAction(NotificationChannelService.CUSTOMCOMMAND_START)
				.putExtra("ENV", model.getRuntimeEnv())
				.putExtra("CMD", command));

		// Detached, like the legacy ShellExecuter path: a background command may start
		// daemons (`nohup x &`) that must outlive it, which the supervised runner's
		// group kill on exit would take down. Longest deadline the runner allows.
		final LiveData<CommandState> run = inKali
				? RootCommand.runChrootDetached(RootCommand.MAX_SECONDS, null, command)
				: RootCommand.runDetached(RootCommand.MAX_SECONDS, null, command);
		run.observeForever(new Observer<CommandState>() {
			@Override
			public void onChanged(CommandState state) {
				lastRun.postValue(new RunInfo(model, state));
				if (state.isRunning()) return;
				run.removeObserver(this);
				int returnCode = state instanceof CommandState.Succeeded
						? (inKali ? CustomCommandsExecutor.KALI_CMD_SUCCESS : CustomCommandsExecutor.ANDROID_CMD_SUCCESS)
						: (inKali ? CustomCommandsExecutor.KALI_CMD_FAIL : CustomCommandsExecutor.ANDROID_CMD_FAIL);
				appContext.startService(new Intent(appContext, NotificationChannelService.class)
						.setAction(NotificationChannelService.CUSTOMCOMMAND_FINISH)
						.putExtra("RETURNCODE", returnCode)
						.putExtra("CMD", command));
			}
		});
	}

	public void editData(CustomCommandsModel model, List<String> dataArrayList, CustomCommandsSQL customCommandsSQL) {
		int position = indexOfFullList(model);
		if (position < 0) return;
		CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.EDITDATA, position, (ArrayList<String>) dataArrayList, customCommandsSQL);
		customCommandsExecutor.setListener(this::publishList);
		customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
	}

	public void addData(int position, List<String> dataArrayList, CustomCommandsSQL customCommandsSQL) {
		CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.ADDDATA, position, (ArrayList<String>) dataArrayList, customCommandsSQL);
		customCommandsExecutor.setListener(this::publishList);
		customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
	}

	public void deleteData(List<Integer> selectedPositionsIndex, CustomCommandsSQL customCommandsSQL) {
		ArrayList<Integer> selectedTargetIds = new ArrayList<>();
		for (Integer position : selectedPositionsIndex) selectedTargetIds.add(position + 1);
		CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.DELETEDATA, (ArrayList<Integer>) selectedPositionsIndex, selectedTargetIds, customCommandsSQL);
		customCommandsExecutor.setListener(this::publishList);
		customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
	}

	public void moveData(int originalPositionIndex, int targetPositionIndex, CustomCommandsSQL customCommandsSQL) {
		CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.MOVEDATA, originalPositionIndex, targetPositionIndex, customCommandsSQL);
		customCommandsExecutor.setListener(this::publishList);
		customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
	}

	public String backupData(CustomCommandsSQL customCommandsSQL, String storedDBpath) {
		return customCommandsSQL.backupData(storedDBpath);
	}

	public String restoreData(CustomCommandsSQL customCommandsSQL, String storedDBpath) {
		String returnedResult = customCommandsSQL.restoreData(storedDBpath);
		if (returnedResult == null) {
			CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.RESTOREDATA, customCommandsSQL);
			customCommandsExecutor.setListener(this::publishList);
			customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
			return null;
		} else {
			return returnedResult;
		}
	}

	public void resetData(CustomCommandsSQL customCommandsSQL) {
		customCommandsSQL.resetData();
		CustomCommandsExecutor customCommandsExecutor = new CustomCommandsExecutor(CustomCommandsExecutor.RESTOREDATA, customCommandsSQL);
		customCommandsExecutor.setListener(this::publishList);
		customCommandsExecutor.execute(getInitCopyOfCustomCommandsModelListFull());
	}

	public void updateCustomCommandsModelListFull(List<CustomCommandsModel> copyOfCustomCommandsModelList) {
		customCommandsModelListFull.clear();
		customCommandsModelListFull.addAll(copyOfCustomCommandsModelList);
	}

	public int indexOfFullList(CustomCommandsModel model) {
		return customCommandsModelListFull == null ? -1 : customCommandsModelListFull.indexOf(model);
	}

	private void publishList(List<CustomCommandsModel> customCommandsModelList) {
		if (customCommandsModelList == null || getCustomCommandsModels().getValue() == null) return;
		updateCustomCommandsModelListFull(customCommandsModelList);
		getCustomCommandsModels().getValue().clear();
		getCustomCommandsModels().getValue().addAll(customCommandsModelList);
		getCustomCommandsModels().postValue(getCustomCommandsModels().getValue());
	}

	// A fresh snapshot per executor: each executor runs on its own thread, so one
	// shared copy could be cleared/refilled by the next action mid-iteration.
	private List<CustomCommandsModel> getInitCopyOfCustomCommandsModelListFull() {
		return new ArrayList<>(customCommandsModelListFull);
	}
}
