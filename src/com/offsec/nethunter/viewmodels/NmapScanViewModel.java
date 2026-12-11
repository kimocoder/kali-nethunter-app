package com.offsec.nethunter.viewmodels;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModel;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;

/*
    Holds the in-app nmap run across rotation: the console buffer mirroring its
    output and the LiveData of the active scan, so a recreated fragment
    re-observes the same run instead of dropping back to idle mid-scan.
 */
public class NmapScanViewModel extends ViewModel {

    private final CommandConsoleBuffer console = new CommandConsoleBuffer();
    @Nullable
    private LiveData<CommandState> activeRun;
    @Nullable
    private CommandState announcedTerminal;
    private boolean handedOffExternal;

    public CommandConsoleBuffer getConsole() {
        return console;
    }

    /** The run a fresh view should re-observe; null before the first scan. */
    @Nullable
    public LiveData<CommandState> getActiveRun() {
        return activeRun;
    }

    /** Starts a chroot-side scan with its output streamed into the console buffer. */
    public LiveData<CommandState> startScan(String command) {
        handedOffExternal = false;
        activeRun = RootCommand.runChroot(console, command);
        return activeRun;
    }

    /** The last scan went to the external terminal, which this app cannot observe. */
    public void markHandedOff() {
        handedOffExternal = true;
    }

    public boolean wasHandedOff() {
        return handedOffExternal;
    }

    /** True once per terminal state, so rotation re-delivery does not double-log. */
    public boolean markTerminal(CommandState state) {
        if (announcedTerminal == state) return false;
        announcedTerminal = state;
        return true;
    }
}
