package com.offsec.nethunter;

import android.app.Application;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Long-lived state for the NFC Advanced tab: console memory, hardware
 * capability and the command in flight. Scoped to the NFC host fragment so it
 * survives tab switches and rotation while an attack runs (the command itself
 * keeps running under RootCommand either way).
 */
public class NFCAdvancedViewModel extends AndroidViewModel {

    private final CommandConsoleBuffer consoleBuffer = new CommandConsoleBuffer();
    private final MutableLiveData<NfcCapabilityEngine.Capability> capability = new MutableLiveData<>();
    private final ExecutorService prober = Executors.newSingleThreadExecutor();

    @Nullable
    private LiveData<CommandState> activeRun;
    @Nullable
    private String activeLabel;
    @Nullable
    private CommandState seenTerminal;

    public NFCAdvancedViewModel(@NonNull Application application) {
        super(application);
        RootCommand.init(application);
    }

    CommandConsoleBuffer console() {
        return consoleBuffer;
    }

    LiveData<NfcCapabilityEngine.Capability> capability() {
        return capability;
    }

    @Nullable
    LiveData<CommandState> activeRun() {
        return activeRun;
    }

    @Nullable
    String activeLabel() {
        return activeLabel;
    }

    /* NfcCapabilityEngine runs root probes, so detection happens off the main
       thread; the LiveData carries the real state back. */
    void probeHardware() {
        if (prober.isShutdown()) return;
        final Context appContext = getApplication().getApplicationContext();
        prober.execute(() ->
                capability.postValue(NfcCapabilityEngine.get(appContext, true)));
    }

    /** Runs a Kali-side command through RootCommand; the stream drives the UI. */
    LiveData<CommandState> run(String label, String command) {
        consoleBuffer.append("$ " + command);
        activeLabel = label;
        // autopwn/mfoc/sim wait on the card indefinitely; take the runner's
        // longest deadline (the run bar's Stop still cancels at any time).
        activeRun = RootCommand.runChroot(RootCommand.MAX_SECONDS, consoleBuffer, command);
        return activeRun;
    }

    /**
     * True the first time this terminal state is delivered; sticky replays
     * (returning to the tab, rotation) must not re-log the failure line.
     */
    boolean firstTerminalDelivery(CommandState state) {
        if (seenTerminal == state) return false;
        seenTerminal = state;
        return true;
    }

    @Override
    protected void onCleared() {
        prober.shutdownNow();
        super.onCleared();
    }
}
