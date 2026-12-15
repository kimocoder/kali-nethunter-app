package com.offsec.nethunter.command;

import androidx.lifecycle.LiveData;

/**
 * The observable life of one command: RUNNING while it executes, then exactly one terminal
 * state. Screens enable and disable their controls from this state — never from button text.
 */
public abstract class CommandState {

    private CommandState() { }

    public boolean isRunning() { return this instanceof Running; }

    /** Terminal-state result, or null while the command is still running. */
    public CommandResult result() {
        if (this instanceof Terminal) return ((Terminal) this).result;
        return null;
    }

    private abstract static class Terminal extends CommandState {
        final CommandResult result;
        Terminal(CommandResult result) { this.result = result; }
        @Override public CommandResult result() { return result; }
    }

    /** Live state; cancel() is safe from the main thread and idempotent. */
    public static final class Running extends CommandState {
        private final Cancellation cancellation;

        Running(Cancellation cancellation) { this.cancellation = cancellation; }

        public void cancel() { cancellation.cancel(); }

        /** True once cancel() was called; show a stopping hint from this, not from button text. */
        public boolean cancelRequested() { return cancellation.cancelRequested(); }
    }

    public static final class Succeeded extends Terminal {
        Succeeded(CommandResult result) { super(result); }
    }

    public static final class Failed extends Terminal {
        Failed(CommandResult result) { super(result); }
    }

    public static final class Cancelled extends Terminal {
        Cancelled(CommandResult result) { super(result); }
    }

    /** Implemented by the runner; a Running state forwards to it. */
    interface Cancellation {
        void cancel();
        boolean cancelRequested();
    }

    /** Convenience for observers that only care whether work remains. */
    public static boolean finished(LiveData<CommandState> state) {
        CommandState value = state.getValue();
        return value != null && !(value instanceof Running);
    }
}
