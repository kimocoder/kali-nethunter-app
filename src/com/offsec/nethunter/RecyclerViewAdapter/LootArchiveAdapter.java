package com.offsec.nethunter.RecyclerViewAdapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.offsec.nethunter.R;
import com.offsec.nethunter.databinding.UsbLootItemBinding;
import com.offsec.nethunter.models.LootArchive;

import java.util.List;

public class LootArchiveAdapter extends RecyclerView.Adapter<LootArchiveAdapter.ViewHolder> {
    private final Context context;
    private final List<LootArchive> archives;
    private final LootArchiveListener listener;

    public interface LootArchiveListener {
        void onViewArchive(LootArchive archive);
        void onDeleteArchive(LootArchive archive);
    }

    public LootArchiveAdapter(Context context, List<LootArchive> archives, LootArchiveListener listener) {
        this.context = context;
        this.archives = archives;
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(UsbLootItemBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        LootArchive archive = archives.get(position);
        holder.binding.tvLootFilename.setText(archive.getFilename());
        holder.binding.tvLootSize.setText(context.getString(R.string.nh_exfil_loot_size, archive.getFormattedSize()));
        holder.binding.tvLootDate.setText(context.getString(R.string.nh_exfil_loot_date, archive.getFormattedDate()));

        holder.binding.btnViewArchive.setOnClickListener(v -> listener.onViewArchive(archive));
        holder.binding.btnDeleteArchive.setOnClickListener(v -> listener.onDeleteArchive(archive));
    }

    @Override
    public int getItemCount() {
        return archives.size();
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final UsbLootItemBinding binding;

        public ViewHolder(UsbLootItemBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
