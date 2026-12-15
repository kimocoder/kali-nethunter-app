package com.offsec.nethunter.RecyclerViewAdapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Filter;
import android.widget.Filterable;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.textview.MaterialTextView;
import com.offsec.nethunter.R;
import com.offsec.nethunter.RecyclerViewData.CustomCommandsData;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.CustomcommandsRecyclerviewMainBinding;
import com.offsec.nethunter.models.CustomCommandsModel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rows for the Custom Commands list: label (long press to edit), command in
 * monospace, env/mode/boot badges and the Run button. A background run marks
 * its row RUNNING while it executes and Succeeded/Failed from the command's
 * real exit state — the Run button stays disabled for the duration, and no
 * row ever claims success before the command finished. Dialogs live in the
 * fragment; rows only report taps.
 */
public class CustomCommandsRecyclerViewAdapter extends RecyclerView.Adapter<CustomCommandsRecyclerViewAdapter.ItemViewHolder> implements Filterable {
	public static final String TAG = "CustomCommandsRecycleView";

	/** Row taps; the fragment routes them to the terminal launch or the CRUD dialogs. */
	public interface Listener {
		void onRunCommand(CustomCommandsModel model);
		void onEditCommand(CustomCommandsModel model);
	}

	private final Context context;
	private final List<CustomCommandsModel> customCommandsModelList;
	/** Transient run state keyed by model instance; entries die with their rows. */
	private final Map<CustomCommandsModel, CommandState> runStates = new HashMap<>();
	private Listener listener;
	private CharSequence lastConstraint;

	public CustomCommandsRecyclerViewAdapter(Context context, List<CustomCommandsModel> customCommandsModelList) {
		this.context = context;
		this.customCommandsModelList = customCommandsModelList;
	}

	public void setListener(Listener listener) {
		this.listener = listener;
	}

	@NonNull
	@Override
	public CustomCommandsRecyclerViewAdapter.ItemViewHolder onCreateViewHolder(@NonNull ViewGroup viewGroup, int i) {
		CustomcommandsRecyclerviewMainBinding binding = CustomcommandsRecyclerviewMainBinding
				.inflate(LayoutInflater.from(context), viewGroup, false);
		return new CustomCommandsRecyclerViewAdapter.ItemViewHolder(binding);
	}

	@Override
	public void onBindViewHolder(@NonNull final ItemViewHolder itemViewHolder, int position) {
		final CustomCommandsModel model = customCommandsModelList.get(position);

		itemViewHolder.binding.fCustomcommandsRecyclerviewTvCmdlabel.setText(model.getCommandLabel());
		itemViewHolder.binding.fCustomcommandsRecyclerviewTvCommand.setText(orEmpty(model.getCommand()));
		itemViewHolder.binding.fCustomcommandsRecyclerviewTvExecenvironment.setText(orEmpty(model.getRuntimeEnv()));
		itemViewHolder.binding.fCustomcommandsRecyclerviewTvExecmode.setText(orEmpty(model.getExecutionMode()));
		itemViewHolder.binding.fCustomcommandsRecyclerviewTvRunonboot.setVisibility(
				"1".equals(model.getRunOnBoot()) ? View.VISIBLE : View.GONE);

		CommandState runState = runStates.get(model);
		bindRunState(itemViewHolder, runState);		itemViewHolder.binding.fCustomcommandsRecyclerviewBtnRun.setEnabled(runState == null || !runState.isRunning());

		itemViewHolder.binding.fCustomcommandsRecyclerviewTvCmdlabel.setOnLongClickListener(v -> {
			if (listener != null) listener.onEditCommand(model);
			return true;
		});
		itemViewHolder.binding.fCustomcommandsRecyclerviewBtnRun.setOnClickListener(v -> {
			if (listener != null) listener.onRunCommand(model);
		});
	}

	/** Status word + color from the run's real state; hidden when this row never ran. */
	private void bindRunState(ItemViewHolder holder, CommandState state) {
		MaterialTextView statusView = holder.binding.fCustomcommandsRecyclerviewTvStatus;
		if (state == null) {
			statusView.setVisibility(View.GONE);
			return;
		}
		TechStatus status;
		String word;
		if (state.isRunning()) {
			status = TechStatus.RUNNING;
			word = context.getString(TechStatus.RUNNING.labelRes);
		} else if (state instanceof CommandState.Succeeded) {
			status = TechStatus.ON;
			word = context.getString(R.string.nh_ccmd_row_success);
		} else {
			status = TechStatus.ERROR;
			word = context.getString(R.string.nh_ccmd_row_failed);
		}
		statusView.setVisibility(View.VISIBLE);
		statusView.setText(word);
		statusView.setTextColor(ContextCompat.getColor(context, status.colorRes));
	}

	/** Marks one row with the outcome of its background run and rebinds. */
	public void setRunState(CustomCommandsModel model, CommandState state) {
		if (model == null || state == null) return;
		// Drop entries for rows that no longer exist (delete/restore swap instances)
		List<CustomCommandsModel> full = CustomCommandsData.getInstance().customCommandsModelListFull;
		if (full != null) runStates.keySet().retainAll(full);
		runStates.put(model, state);
		notifyDataSetChanged();
	}

	@Override
	public int getItemCount() {
		return customCommandsModelList == null ? 0 : customCommandsModelList.size();
	}

	/** True while a search filter narrows the list (drives the empty state text). */
	public boolean isFilterActive() {
		return lastConstraint != null && lastConstraint.length() > 0;
	}

	@Override
	public Filter getFilter() {
		return CustomCommandsModelListFilter;
	}

	private final Filter CustomCommandsModelListFilter = new Filter() {
		@Override
		protected FilterResults performFiltering(CharSequence constraint) {
			FilterResults results = new FilterResults();
			if (constraint == null || constraint.length() == 0) {
				results.values = new ArrayList<>(CustomCommandsData.getInstance().customCommandsModelListFull);
			} else {
				String filterPattern = constraint.toString().toLowerCase().trim();
				List<CustomCommandsModel> tempCustomCommandsModelList = new ArrayList<>();
				for (CustomCommandsModel customCommandsModel : CustomCommandsData.getInstance().customCommandsModelListFull) {
					if (customCommandsModel.getCommandLabel().toLowerCase().contains(filterPattern)) {
						tempCustomCommandsModelList.add(customCommandsModel);
					}
				}
				results.values = tempCustomCommandsModelList;
			}
			return results;
		}

		@SuppressWarnings("unchecked")
		@Override
		protected void publishResults(CharSequence constraint, FilterResults results) {
			if (results.values == null) return;
			lastConstraint = constraint;
			List<CustomCommandsModel> value = CustomCommandsData.getInstance().getCustomCommandsModels().getValue();
			if (value == null) return;
			List<CustomCommandsModel> filtered = (List<CustomCommandsModel>) results.values;
			value.clear();
			value.addAll(filtered);
			CustomCommandsData.getInstance().getCustomCommandsModels().postValue(value);
		}
	};

	private static String orEmpty(String value) {
		return value == null ? "" : value;
	}

	public class ItemViewHolder extends RecyclerView.ViewHolder {
		final CustomcommandsRecyclerviewMainBinding binding;

		private ItemViewHolder(CustomcommandsRecyclerviewMainBinding binding) {
			super(binding.getRoot());
			this.binding = binding;
		}
	}
}
