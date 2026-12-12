package com.offsec.nethunter.viewmodels;

import androidx.lifecycle.ViewModel;

import com.offsec.nethunter.command.CommandConsoleBuffer;

import java.util.ArrayList;
import java.util.List;

/**
 * Rotation-scoped state for the kernel screen: the shared console buffer, so
 * check and download output is still on screen after a turn, and the repo
 * codename list, so the root fetch does not repeat per rotation.
 *
 * Flows are deliberately never auto-continued across a recreation: the flash
 * needs a fresh hold-to-confirm, so a screen that died mid-download only
 * leaves a console hint next to the downloaded zip.
 */
public class KernelViewModel extends ViewModel {
    public final CommandConsoleBuffer console = new CommandConsoleBuffer();
    public final List<String> repoEntries = new ArrayList<>();
    public boolean repoLoaded = false;
}
