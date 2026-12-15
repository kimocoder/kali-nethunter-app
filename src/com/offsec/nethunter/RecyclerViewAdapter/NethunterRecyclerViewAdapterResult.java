package com.offsec.nethunter.RecyclerViewAdapter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.offsec.nethunter.R;
import com.offsec.nethunter.databinding.NethunterRecyclerviewResultBinding;
import com.offsec.nethunter.utils.NhPaths;

public class NethunterRecyclerViewAdapterResult extends RecyclerView.Adapter<NethunterRecyclerViewAdapterResult.ItemViewHolder> {
    public static final String TAG = "NethunterRecyclerView";
    private final String[] resultStrings;
    private final Context context;
    /** Placeholder rows render dim and do not offer copy — they are not data. */
    private final boolean pending;

    public NethunterRecyclerViewAdapterResult(Context context, String[] resultStrings) {
        this(context, resultStrings, false);
    }

    public NethunterRecyclerViewAdapterResult(Context context, String[] resultStrings, boolean pending) {
        this.context = context;
        this.resultStrings = resultStrings;
        this.pending = pending;
    }

    @NonNull
    @Override
    public NethunterRecyclerViewAdapterResult.ItemViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        NethunterRecyclerviewResultBinding binding =
                NethunterRecyclerviewResultBinding.inflate(LayoutInflater.from(context), parent, false);
        return new ItemViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull NethunterRecyclerViewAdapterResult.ItemViewHolder holder, int position) {
        holder.binding.fNethunterItemResultTv.setText(resultStrings[position]);
        if (pending) {
            holder.binding.fNethunterItemResultTv.setTextColor(
                    ContextCompat.getColor(context, R.color.system_tab_text));
            holder.binding.fNethunterItemResultTv.setOnLongClickListener(null);
            return;
        }
        holder.binding.fNethunterItemResultTv.setOnLongClickListener(v -> {
            ClipboardManager cm = (ClipboardManager)context.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cData = ClipData.newPlainText("text", holder.binding.fNethunterItemResultTv.getText());
            cm.setPrimaryClip(cData);
            NhPaths.showMessage(context, context.getString(R.string.nh_home_copied_to_clipboard,
                    holder.binding.fNethunterItemResultTv.getText()));
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return resultStrings.length;
    }

    public static class ItemViewHolder extends RecyclerView.ViewHolder {
        final NethunterRecyclerviewResultBinding binding;

        public ItemViewHolder(NethunterRecyclerviewResultBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
