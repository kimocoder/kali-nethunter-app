package com.offsec.nethunter;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.LiveData;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.DuckHunterPreviewBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.util.List;
import java.util.Objects;

public class DuckHunterPreviewFragment extends Fragment {
    private static final String ARG_IN_PATH = "arg_in_path";
    private static final String ARG_OUT_PATH = "arg_out_path";
    private static final String TAG = "DuckHunterPreview";
    private static final String HID_GADGET = "/dev/hidg0";

    @Nullable
    private DuckHunterPreviewBinding binding;
    private String duckyInputFile;
    private String duckyOutputFile;
    private Context appContext;
    private boolean isReceiverRegistered;

    private final BroadcastReceiver previewDuckyBroadcastReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String actionExtra = intent != null ? intent.getStringExtra("ACTION") : null;
            if (!Objects.equals(actionExtra, "PREVIEWDUCKY")) return;

            Context app = appContext != null ? appContext : context.getApplicationContext();
            app.sendBroadcast(new Intent()
                    .putExtra("ACTION", "SHOULDCONVERT")
                    .putExtra("SHOULDCONVERT", false)
                    .setAction(BuildConfig.APPLICATION_ID + ".SHOULDCONVERT")
                    .setPackage(app.getPackageName()));
            runConversion();
        }
    };

    public static DuckHunterPreviewFragment newInstance(String inFilePath, String outFilePath) {
        DuckHunterPreviewFragment fragment = new DuckHunterPreviewFragment();
        Bundle args = new Bundle();
        args.putString(ARG_IN_PATH, inFilePath);
        args.putString(ARG_OUT_PATH, outFilePath);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        appContext = requireContext().getApplicationContext();
        Bundle args = getArguments();
        if (args != null) {
            duckyInputFile = args.getString(ARG_IN_PATH);
            duckyOutputFile = args.getString(ARG_OUT_PATH);
        }
        if (!isReceiverRegistered) {
            ContextCompat.registerReceiver(appContext, previewDuckyBroadcastReceiver,
                    new IntentFilter(BuildConfig.APPLICATION_ID + ".PREVIEWDUCKY"),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            isReceiverRegistered = true;
        }
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = DuckHunterPreviewBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        binding.previewEmpty.setTitle(getString(R.string.nh_duck_preview_empty_title));
        binding.previewEmpty.setDetail(getString(R.string.nh_duck_preview_empty_detail));

        DuckHunterFragment host = hostFragment();
        CommandConsoleBuffer console = host != null ? host.getConsoleBuffer() : null;
        if (console != null) {
            binding.source.attachTo(console);
            console.live().observe(getViewLifecycleOwner(), this::renderConsoleState);
        }
        renderHidState();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (isReceiverRegistered && appContext != null) {
            appContext.unregisterReceiver(previewDuckyBroadcastReceiver);
            isReceiverRegistered = false;
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    @Nullable
    private DuckHunterFragment hostFragment() {
        Fragment parent = getParentFragment();
        return parent instanceof DuckHunterFragment ? (DuckHunterFragment) parent : null;
    }

    private void renderConsoleState(List<String> lines) {
        if (binding == null) return;
        boolean empty = lines == null || lines.isEmpty();
        binding.source.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.previewEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    /** The HID gadget node is real state: without it the attack cannot run at all. */
    private void renderHidState() {
        if (binding == null) return;
        boolean present = new File(HID_GADGET).exists();
        binding.hidStatus.setStatus(present ? TechStatus.ON : TechStatus.OFF,
                getString(present ? R.string.nh_duck_status_present : R.string.nh_duck_status_missing));
    }

    /**
     * Converts the editor content (written by the Convert tab) and streams the
     * converter chatter plus the generated script into the shared console.
     * RootCommand keeps this off the main thread and rotation-safe.
     */
    private void runConversion() {
        if (binding == null || duckyInputFile == null || duckyOutputFile == null) return;
        DuckHunterFragment host = hostFragment();
        CommandConsoleBuffer console = host != null ? host.getConsoleBuffer() : null;
        if (console == null) return;

        String cmd = "sh " + NhPaths.APP_SCRIPTS_PATH + "/duckyconverter -i " + duckyInputFile
                + " -o " + duckyOutputFile + " -l " + DuckHunterFragment.lang;
        console.append("$ " + cmd);
        binding.conversionStatus.setStatus(TechStatus.RUNNING);
        if (host != null) host.onConversionStarted();

        LiveData<CommandState> run = RootCommand.run(console, cmd + " && cat " + duckyOutputFile);
        run.observe(getViewLifecycleOwner(), state -> {
            if (binding == null) return;
            if (state.isRunning()) return;
            boolean ok = state instanceof CommandState.Succeeded;
            CommandResult result = state.result();
            if (ok) {
                binding.conversionStatus.setStatus(TechStatus.ON,
                        getString(R.string.nh_duck_status_converted));
            } else {
                console.append(getString(R.string.duckhunter_conversion_failed));
                if (result != null) console.append(result.describeFailure());
                binding.conversionStatus.setStatus(TechStatus.ERROR);
            }
            if (host != null) host.onConversionFinished(ok);
        });
    }
}
