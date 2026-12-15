package com.offsec.nethunter.RecyclerViewData;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;

import com.offsec.nethunter.Executor.KaliServicesExecutor;
import com.offsec.nethunter.SQL.KaliServicesSQL;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.models.KaliServicesModel;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class KaliServicesData {
	/**
	 * Transient row states while a start/stop command is in flight; every probe
	 * replaces them with a {@link com.offsec.nethunter.command.ServiceStatus}
	 * name. Switch position never decides service state (issue #372).
	 */
	public static final String STATUS_STARTING = "STARTING";
	public static final String STATUS_STOPPING = "STOPPING";

	private static KaliServicesData instance;
	public static boolean isDataInitiated = false;
	private final ArrayList<KaliServicesModel> kaliServicesModelArrayList = new ArrayList<>();
	private final MutableLiveData<List<KaliServicesModel>> data = new MutableLiveData<>();
	private final MutableLiveData<Boolean> probing = new MutableLiveData<>(false);
	private final MutableLiveData<CommandState> lastToggle = new MutableLiveData<>();
	public List<KaliServicesModel> kaliServicesModelListFull;

	public static synchronized KaliServicesData getInstance(){
		if (instance == null) {
			instance = new KaliServicesData();
		}
		return instance;
	}

	public MutableLiveData<List<KaliServicesModel>> getKaliServicesModels(Context context){
		if (!isDataInitiated) {
			data.setValue(KaliServicesSQL.getInstance(context).bindData(kaliServicesModelArrayList));
			kaliServicesModelListFull = new ArrayList<>(Objects.requireNonNull(data.getValue()));
			isDataInitiated = true;
		}
		return data;
	}

	public MutableLiveData<List<KaliServicesModel>> getKaliServicesModels(){
		return data;
	}

	/** True while a full-list status recheck runs; drives the run bar spinner. */
	public LiveData<Boolean> isProbing() {
		return probing;
	}

	/** Life of the most recent start/stop command, for the Last action status row. */
	public LiveData<CommandState> getLastToggle() {
		return lastToggle;
	}

	public void refreshData() {
		probing.postValue(true);
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.GETITEMSTATUS);
		// Probes only set status on the shared model objects; publish the live
		// list, not the stale snapshot, so an add/delete/move made during the
		// (slow) recheck isn't reverted on screen.
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			publishList(kaliServicesModelListFull);
			probing.postValue(false);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	/**
	 * Toggle flow that cannot lie (#372): optimistic STARTING/STOPPING on the row,
	 * run the start/stop command in the chroot, then re-probe the service through
	 * its own check command — the probe result is the only thing that lands in
	 * the row and the switch.
	 */
	public void toggleService(final KaliServicesModel model, boolean start){
		if (model == null) return;
		int position = indexOfFullList(model);
		if (position < 0) return;
		model.setStatus(start ? STATUS_STARTING : STATUS_STOPPING);
		publishCurrent();
		String command = start ? model.getCommandforStartService() : model.getCommandforStopService();
		if (command == null || command.trim().isEmpty()) {
			// Nothing to run; let the probe report whatever the system says.
			probeServiceAt(position);
			return;
		}
		final LiveData<CommandState> run = start
				? RootCommand.runChrootDetached(command)
				: RootCommand.runChroot(command);
		run.observeForever(new Observer<CommandState>() {
			@Override
			public void onChanged(CommandState state) {
				lastToggle.postValue(state);
				if (state.isRunning()) return;
				run.removeObserver(this);
				int currentPosition = indexOfFullList(model);
				if (currentPosition >= 0) probeServiceAt(currentPosition);
			}
		});
	}

	private void probeServiceAt(int position) {
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.PROBE_SERVICE_FOR_ITEM, position);
		kaliServicesExecutor.setListener(kaliServicesModelList -> publishList(kaliServicesModelListFull));
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void editData(KaliServicesModel model, List<String> dataArrayList, KaliServicesSQL kaliServicesSQL){
		int position = indexOfFullList(model);
		if (position < 0) return;
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.EDITDATA, position, (ArrayList<String>) dataArrayList, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void addData(int position, List<String> dataArrayList, KaliServicesSQL kaliServicesSQL){
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.ADDDATA, position, (ArrayList<String>) dataArrayList, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void deleteData(List<Integer> selectedPositionsIndex, KaliServicesSQL kaliServicesSQL){
		ArrayList<Integer> selectedTargetIds = new ArrayList<>();
		for (Integer position : selectedPositionsIndex) selectedTargetIds.add(position + 1);
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.DELETEDATA, (ArrayList<Integer>) selectedPositionsIndex, selectedTargetIds, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void moveData(int originalPositionIndex, int targetPositionIndex, KaliServicesSQL kaliServicesSQL){
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.MOVEDATA, originalPositionIndex, targetPositionIndex, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public String backupData(KaliServicesSQL kaliServicesSQL, String storedDBpath){
		return kaliServicesSQL.backupData(storedDBpath);
	}

	public String restoreData(KaliServicesSQL kaliServicesSQL, String storedDBpath){
		String returnedResult = kaliServicesSQL.restoreData(storedDBpath);
		if (returnedResult == null){
			KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.RESTOREDATA, kaliServicesSQL);
			kaliServicesExecutor.setListener(kaliServicesModelList -> {
				updateKaliServicesModelListFull(kaliServicesModelList);
				publishList(kaliServicesModelList);
				refreshData();
			});
			kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
			return null;
		} else {
			return returnedResult;
		}
	}

	public void resetData(KaliServicesSQL kaliServicesSQL){
		kaliServicesSQL.resetData();
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.RESTOREDATA, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
			refreshData();
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void updateRunOnChrootStart(KaliServicesModel model, boolean checked, KaliServicesSQL kaliServicesSQL) {
		int position = indexOfFullList(model);
		if (position < 0) return;
		ArrayList<String> dataArrayList = new ArrayList<>();
		dataArrayList.add(model.getServiceName());
		dataArrayList.add(model.getCommandforStartService());
		dataArrayList.add(model.getCommandforStopService());
		dataArrayList.add(model.getCommandforCheckServiceStatus());
		dataArrayList.add(checked ? "1" : "0");
		KaliServicesExecutor kaliServicesExecutor = new KaliServicesExecutor(KaliServicesExecutor.UPDATE_RUNONCHROOTSTART_SCRIPTS, position, dataArrayList, kaliServicesSQL);
		kaliServicesExecutor.setListener(kaliServicesModelList -> {
			updateKaliServicesModelListFull(kaliServicesModelList);
			publishList(kaliServicesModelList);
		});
		kaliServicesExecutor.execute(getInitCopyOfKaliServicesModelListFull());
	}

	public void updateKaliServicesModelListFull(List<KaliServicesModel> copyOfKaliServicesModelList){
		kaliServicesModelListFull.clear();
		kaliServicesModelListFull.addAll(copyOfKaliServicesModelList);
	}

	public int indexOfFullList(KaliServicesModel model){
		return kaliServicesModelListFull == null ? -1 : kaliServicesModelListFull.indexOf(model);
	}

	private void publishCurrent() {
		if (getKaliServicesModels().getValue() != null) {
			getKaliServicesModels().postValue(getKaliServicesModels().getValue());
		}
	}

	private void publishList(List<KaliServicesModel> kaliServicesModelList) {
		if (kaliServicesModelList == null || getKaliServicesModels().getValue() == null) return;
		getKaliServicesModels().getValue().clear();
		getKaliServicesModels().getValue().addAll(kaliServicesModelList);
		getKaliServicesModels().postValue(getKaliServicesModels().getValue());
	}

	// A fresh snapshot per executor: one shared copy was cleared and refilled on
	// the main thread while a status recheck still iterated it on its worker
	// thread (ConcurrentModificationException).
	private List<KaliServicesModel> getInitCopyOfKaliServicesModelListFull(){
		return new ArrayList<>(kaliServicesModelListFull);
	}
}
