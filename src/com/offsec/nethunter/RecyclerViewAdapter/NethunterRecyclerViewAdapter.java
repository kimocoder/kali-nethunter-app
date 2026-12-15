package com.offsec.nethunter.RecyclerViewAdapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.widget.Filter;
import android.widget.Filterable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.offsec.nethunter.R;
import com.offsec.nethunter.RecyclerViewData.NethunterData;
import com.offsec.nethunter.SQL.NethunterSQL;
import com.offsec.nethunter.databinding.NethunterRecyclerviewMainBinding;
import com.offsec.nethunter.models.NethunterModel;

import java.util.ArrayList;
import java.util.List;

public class NethunterRecyclerViewAdapter extends RecyclerView.Adapter<NethunterRecyclerViewAdapter.ItemViewHolder> implements Filterable {
    public static final String TAG = "NethunterRecyclerView";
    private final Context context;
    private final List<NethunterModel> nethunterModelList;
    /**
     * What the list actually shows: the source list minus the seeded probe
     * titles while the home status cards are on screen (compact mode). The
     * source list is the live LiveData value; this view of it is rebuilt on
     * every notifyDataSetChanged, the same beat the fragment refreshes on.
     */
    private final List<NethunterModel> displayedItems = new ArrayList<>();
    private boolean hideStatusCardItems;
    @Nullable
    private OnItemEditListener onItemEditListener;

    /** Long press on an item asks the fragment for the edit sheet (full-list index). */
    public interface OnItemEditListener {
        void onItemEdit(int fullListPosition);
    }

    public NethunterRecyclerViewAdapter(Context context, List<NethunterModel> nethunterModelList) {
        this.context = context;
        this.nethunterModelList = nethunterModelList;
        rebuildDisplayedItems();
    }

    /**
     * True while the screen renders the seeded probe items (kernel version and
     * friends) as rows in its own status cards: they then leave the list so
     * each probe is shown exactly once. Watch keeps this false - there the
     * cards hide and the list still carries every item.
     */
    public void setHideStatusCardItems(boolean hide) {
        if (hideStatusCardItems == hide) return;
        hideStatusCardItems = hide;
        rebuildDisplayedItems();
    }

    public void setOnItemEditListener(@Nullable OnItemEditListener listener) {
        this.onItemEditListener = listener;
    }

    /** Rebuild the displayed view of the list and tell the RecyclerView about it. */
    public void refresh() {
        rebuildDisplayedItems();
        notifyDataSetChanged();
    }

    private void rebuildDisplayedItems() {
        displayedItems.clear();
        for (NethunterModel model : nethunterModelList) {
            if (hideStatusCardItems && NethunterSQL.isStatusCardTitle(model.getTitle())) continue;
            displayedItems.add(model);
        }
    }

    @NonNull
    @Override
    public NethunterRecyclerViewAdapter.ItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        NethunterRecyclerviewMainBinding binding =
                NethunterRecyclerviewMainBinding.inflate(LayoutInflater.from(context), parent, false);
        return new ItemViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull NethunterRecyclerViewAdapter.ItemViewHolder holder, int position) {
        NethunterModel model = displayedItems.get(position);
        holder.binding.fNethunterItemTitleTv.setText(model.getTitle());
        holder.binding.fNethunterItemResultRecyclerview.setLayoutManager(
                new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        // The seeded rows read root commands (kernel version and friends);
        // until the probe lands the value area reads as broken — the SQL seeds
        // a blank line, not zero lines. A dim dash holds the row open instead.
        String[] result = model.getResult();
        boolean pending = true;
        if (result != null) {
            for (String line : result) {
                if (line != null && !line.trim().isEmpty()) {
                    pending = false;
                    break;
                }
            }
        }
        holder.binding.fNethunterItemResultRecyclerview.setAdapter(
                new NethunterRecyclerViewAdapterResult(context,
                        pending ? new String[] {context.getString(R.string.nh_home_value_pending)} : result,
                        pending));
        holder.binding.fNethunterItemTitleTv.setOnClickListener(v -> {
            // Index against the FULL list (the executor's list): the display
            // list may be shorter than the full one while the status cards
            // hold the seeded probes, or filtered by the search field.
            int fullIndex = NethunterData.getInstance().nethunterModelListFull.indexOf(model);
            if (fullIndex >= 0) NethunterData.getInstance().runCommandforItem(fullIndex);
        });
        holder.binding.fNethunterItemTitleTv.setOnLongClickListener(v -> {
            if (onItemEditListener != null) {
                int fullIndex = NethunterData.getInstance().nethunterModelListFull.indexOf(model);
                if (fullIndex >= 0) onItemEditListener.onItemEdit(fullIndex);
            }
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return displayedItems.size();
    }

    @Override
    public Filter getFilter() {
        return NethunterModelListFilter;
    }

    private final Filter NethunterModelListFilter = new Filter() {
        @Override
        protected FilterResults performFiltering(CharSequence constraint) {
            FilterResults results = new FilterResults();
            if (constraint == null || constraint.length() == 0) {
                results.values = new ArrayList<>(NethunterData.getInstance().nethunterModelListFull);
            } else {
                String filterPattern = constraint.toString().toLowerCase().trim();
                List<NethunterModel> tempNethunterModelList = new ArrayList<>();
                for (NethunterModel nethunterModel: NethunterData.getInstance().nethunterModelListFull) {
                    if (nethunterModel.getTitle().toLowerCase().contains(filterPattern)) {
                        tempNethunterModelList.add(nethunterModel);
                    }
                }
                results.values = tempNethunterModelList;
            }
            return results;
        }

        @Override
        protected void publishResults(CharSequence constraint, FilterResults results) {
            List<NethunterModel> live = NethunterData.getInstance().getNethunterModels().getValue();
            if (live == null || results.values == null) return;
            if (results.values instanceof List<?>) {
                live.clear();
                for (Object o : (List<?>) results.values) {
                    if (o instanceof NethunterModel) {
                        live.add((NethunterModel) o);
                    }
                }
                NethunterData.getInstance().getNethunterModels().postValue(live);
            }
        }
    };

    public static class ItemViewHolder extends RecyclerView.ViewHolder {
        final NethunterRecyclerviewMainBinding binding;

        public ItemViewHolder(NethunterRecyclerviewMainBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
