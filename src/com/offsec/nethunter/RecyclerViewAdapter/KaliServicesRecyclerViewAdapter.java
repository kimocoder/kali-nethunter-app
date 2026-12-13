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

import com.offsec.nethunter.R;
import com.offsec.nethunter.RecyclerViewData.KaliServicesData;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.KaliservicesRecyclerviewServicetitleBinding;
import com.offsec.nethunter.models.KaliServicesModel;
import com.offsec.nethunter.utils.WatchUi;

import java.util.ArrayList;
import java.util.List;

/**
 * Rows for the Kali Services list. Status text, status color and the switch all
 * come from the model's probe-derived state; rebinds sync the switch quietly so
 * probe results never fire the change listener (issue #372). Dialogs live in
 * the fragment — rows only report taps.
 */
public class KaliServicesRecyclerViewAdapter extends RecyclerView.Adapter<KaliServicesRecyclerViewAdapter.ItemViewHolder> implements Filterable {
	public static final String TAG = "KaliServiceRecycleView";

	/** Row taps; the fragment routes them to KaliServicesData and the dialogs. */
	public interface Listener {
		void onServiceToggle(KaliServicesModel service, boolean start);
		void onServiceEdit(KaliServicesModel service);
		void onRunOnChrootStartChanged(KaliServicesModel service, boolean checked);
	}

	private final Context context;
	private final List<KaliServicesModel> kaliServicesModelList;
	private Listener listener;
	private CharSequence lastConstraint;

	public KaliServicesRecyclerViewAdapter(Context context, List<KaliServicesModel> kaliServicesModelList){
		this.context = context;
		this.kaliServicesModelList = kaliServicesModelList;
	}

	public void setListener(Listener listener) {
		this.listener = listener;
	}

	@NonNull
	@Override
	public KaliServicesRecyclerViewAdapter.ItemViewHolder onCreateViewHolder(@NonNull ViewGroup viewGroup, int i) {
		KaliservicesRecyclerviewServicetitleBinding binding = KaliservicesRecyclerviewServicetitleBinding
				.inflate(LayoutInflater.from(context), viewGroup, false);
		return new KaliServicesRecyclerViewAdapter.ItemViewHolder(binding);
	}

	@Override
	public void onBindViewHolder(@NonNull final ItemViewHolder itemViewHolder, int position) {
		final KaliServicesModel model = kaliServicesModelList.get(position);
		TechStatus status = techStatusOf(model);
		boolean inFlight = status == TechStatus.RUNNING;

		itemViewHolder.binding.fKaliservicesRecyclerviewServicetitleTv.setText(model.getServiceName());
		itemViewHolder.binding.fKaliservicesRecyclerviewServiceresultTv.setText(context.getString(status.labelRes));
		itemViewHolder.binding.fKaliservicesRecyclerviewServiceresultTv.setTextColor(
				ContextCompat.getColor(context, status.colorRes));

		// probe-driven sync: move the controls without firing their listeners
		itemViewHolder.binding.fKaliservicesRecyclerviewSwitchToggle.setOnCheckedChangeListener(null);
		itemViewHolder.binding.fKaliservicesRecyclerviewSwitchToggle.setChecked(status == TechStatus.ON || KaliServicesData.STATUS_STARTING.equals(model.getStatus()));
		itemViewHolder.binding.fKaliservicesRecyclerviewSwitchToggle.setEnabled(!inFlight);
		itemViewHolder.binding.fKaliservicesRecyclerviewRunonchrootstartCheckbox.setOnCheckedChangeListener(null);
		itemViewHolder.binding.fKaliservicesRecyclerviewRunonchrootstartCheckbox.setChecked("1".equals(model.getRunOnChrootStart()));

		itemViewHolder.binding.fKaliservicesRecyclerviewServicetitleTv.setOnLongClickListener(v -> {
			if (listener != null) listener.onServiceEdit(model);
			return true;
		});
		itemViewHolder.binding.fKaliservicesRecyclerviewSwitchToggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
			if (listener != null) listener.onServiceToggle(model, isChecked);
		});
		itemViewHolder.binding.fKaliservicesRecyclerviewRunonchrootstartCheckbox.setOnCheckedChangeListener((buttonView, isChecked) -> {
			if (listener != null) listener.onRunOnChrootStartChanged(model, isChecked);
		});
	}

	@Override
	public int getItemCount() {
		return kaliServicesModelList == null ? 0 : kaliServicesModelList.size();
	}

	/** True while a search filter narrows the list (drives the empty state text). */
	public boolean isFilterActive() {
		return lastConstraint != null && lastConstraint.length() > 0;
	}

	@Override
	public Filter getFilter() {
		return KaliServicesModelListFilter;
	}

	private final Filter KaliServicesModelListFilter = new Filter() {
		@Override
		protected FilterResults performFiltering(CharSequence constraint) {
			FilterResults results = new FilterResults();
			if (constraint == null || constraint.length() == 0){
				results.values = new ArrayList<>(KaliServicesData.getInstance().kaliServicesModelListFull);
			} else {
				String filterPattern = constraint.toString().toLowerCase().trim();
				List<KaliServicesModel> tempKaliServicesModelList = new ArrayList<>();
				for (KaliServicesModel kaliServicesModel: KaliServicesData.getInstance().kaliServicesModelListFull) {
					if (kaliServicesModel.getServiceName().toLowerCase().contains(filterPattern)){
						tempKaliServicesModelList.add(kaliServicesModel);
					}
				}
				results.values = tempKaliServicesModelList;
			}
			return results;
		}

        @SuppressWarnings("unchecked")
		@Override
        protected void publishResults(CharSequence constraint, FilterResults results) {
            if (results.values == null) return;
            lastConstraint = constraint;
            List<KaliServicesModel> value = KaliServicesData.getInstance().getKaliServicesModels().getValue();
            if (value == null) return;
            List<KaliServicesModel> filtered = (List<KaliServicesModel>) results.values;
            value.clear();
            value.addAll(filtered);
            KaliServicesData.getInstance().getKaliServicesModels().postValue(value);
        }
	};

    public class ItemViewHolder extends RecyclerView.ViewHolder {
		final KaliservicesRecyclerviewServicetitleBinding binding;

		private ItemViewHolder(KaliservicesRecyclerviewServicetitleBinding binding) {
			super(binding.getRoot());
			this.binding = binding;
			// bg_card_tech carries 8dp of drawable padding, which stacks on
			// the layout's zeroed vertical padding; pin the card to 8dp sides
			// and no top/bottom so the compact lines own the box height.
			int side = binding.getRoot().getResources()
					.getDimensionPixelSize(R.dimen.system_space_sm);
			binding.getRoot().setPadding(side, 0, side, 0);
			// Compact row block (~84dp card): the switch and checkbox boxes are
			// pinned to system_touch_target in the layout, and the status line
			// overlaps the toggle line by system_space_md so the two centred
			// text lines sit at one tight rhythm (the dense Material two-line
			// row idiom) with both 48dp touch targets intact. AAPT rejects
			// negative dimen references, so the pull rides here.
			ViewGroup.MarginLayoutParams row2 =
					(ViewGroup.MarginLayoutParams) binding.fKaliservicesRecyclerviewRowSecondary.getLayoutParams();
			row2.topMargin = -binding.getRoot().getResources()
					.getDimensionPixelSize(R.dimen.system_space_md);
			binding.fKaliservicesRecyclerviewRowSecondary.setLayoutParams(row2);
			// WearOS optimisation: the boot checkbox does not fit the round screen
			if (WatchUi.isWatch(context)) {
				binding.fKaliservicesRecyclerviewRunonchrootstartCheckbox.setVisibility(View.GONE);
			}
		}
	}

	/** Maps the model's status string (ServiceStatus name or in-flight marker) to the chip state. */
	public static TechStatus techStatusOf(KaliServicesModel model) {
		String status = model.getStatus();
		if (status == null) return TechStatus.UNKNOWN;
		if (KaliServicesData.STATUS_STARTING.equals(status)
				|| KaliServicesData.STATUS_STOPPING.equals(status)
				|| ServiceStatus.RUNNING.name().equals(status)) return TechStatus.RUNNING;
		if (ServiceStatus.ON.name().equals(status)) return TechStatus.ON;
		if (ServiceStatus.OFF.name().equals(status)) return TechStatus.OFF;
		if (ServiceStatus.ERROR.name().equals(status)) return TechStatus.ERROR;
		return status.startsWith("[+]") ? TechStatus.ON : TechStatus.UNKNOWN;
	}
}
