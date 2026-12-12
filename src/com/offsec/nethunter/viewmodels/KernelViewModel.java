package com.offsec.nethunter.viewmodels;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.ViewModel;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds the kernel screen's state across rotation: the shared console buffer,
 * the repo codename list (so the root fetch runs once, not per recreation),
 * and the LiveData of whichever check or download is in flight so a recreated
 * fragment re-observes the same run instead of dropping back to idle.
 *
 * Flows are deliberately never auto-continued across a recreation: the flash
 * needs a fresh hold-to-confirm, so a screen that died mid-download only
 * leaves the downloaded path in the zip field plus a console hint.
 */
public class KernelViewModel extends ViewModel {

    /** What the active run is doing; the observer dispatches on it. */
    public enum RunKind { CHECK, DOWNLOAD }

    private final CommandConsoleBuffer console = new CommandConsoleBuffer();
    @Nullable
    private LiveData<CommandState> repoRun;
    @Nullable
    private CommandState announcedRepo;
    @Nullable
    private LiveData<CommandState> activeRun;
    @Nullable
    private RunKind activeKind;
    @Nullable
    private CommandState announcedTerminal;
    private final List<String> repoEntries = new ArrayList<>();
    private boolean repoLoaded;
    private boolean deviceChecked;
    @Nullable
    private String downloadTarget;
    @Nullable
    private String checkedCodename;

    public CommandConsoleBuffer getConsole() {
        return console;
    }

    ////
    // Repo codename list
    ////

    /** The run a fresh view should re-observe; null before the first fetch. */
    @Nullable
    public LiveData<CommandState> getRepoRun() {
        return repoRun;
    }

    public LiveData<CommandState> startRepoFetch(String command) {
        repoRun = RootCommand.run(command);
        return repoRun;
    }

    /** True once per terminal state, so rotation re-delivery does not double-log. */
    public boolean markRepoTerminal(CommandState state) {
        if (announcedRepo == state) return false;
        announcedRepo = state;
        return true;
    }

    public boolean isRepoLoaded() {
        return repoLoaded;
    }

    @NonNull
    public List<String> getRepoEntries() {
        return repoEntries;
    }

    public void markRepoLoaded(@NonNull List<String> entries) {
        repoEntries.clear();
        repoEntries.addAll(entries);
        repoLoaded = true;
    }

    ////
    // Device check and download
    ////

    public boolean isDeviceChecked() {
        return deviceChecked;
    }

    /** The one-shot Build.DEVICE check must not repeat on every rotation. */
    public void markDeviceChecked() {
        deviceChecked = true;
    }

    @Nullable
    public LiveData<CommandState> getActiveRun() {
        return activeRun;
    }

    @Nullable
    public RunKind getActiveKind() {
        return activeKind;
    }

    public LiveData<CommandState> startCommand(@NonNull RunKind kind, String command) {
        activeKind = kind;
        activeRun = RootCommand.run(command);
        return activeRun;
    }

    /** True once per terminal state, so rotation re-delivery does not double-log or re-offer. */
    public boolean markTerminal(CommandState state) {
        if (announcedTerminal == state) return false;
        announcedTerminal = state;
        return true;
    }

    /** Absolute path of the auto-flow zip; survives rotation so the field can rebind. */
    @Nullable
    public String getDownloadTarget() {
        return downloadTarget;
    }

    public void setDownloadTarget(@Nullable String path) {
        downloadTarget = path;
    }

    /** A failed or cancelled download leaves nothing worth flashing. */
    public void clearDownloadTarget() {
        downloadTarget = null;
    }

    /** Codename of the check in flight; failure copy names what was searched. */
    @Nullable
    public String getCheckedCodename() {
        return checkedCodename;
    }

    public void setCheckedCodename(@Nullable String codename) {
        checkedCodename = codename;
    }
}
