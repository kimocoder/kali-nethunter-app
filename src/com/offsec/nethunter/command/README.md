# command package — the shared root runner

Foundation for issue #415. Every legacy screen that today calls `ShellExecuter`
(`RunAsRoot*`, `RunAsChroot*`) migrates onto this package. Java only, no new
dependencies, androidx LiveData only.

## One thing you MUST do first

```java
RootCommand.init(getApplicationContext());   // once, e.g. in your Activity onCreate
```

Everything below throws `IllegalStateException` without it. `init` is idempotent
and only stashes the application context (safe to hold).

## RootCommand — one-shot commands

### Observable runs (start from anywhere, even onClick on the main thread)

```java
LiveData<CommandState> run(String... command);
LiveData<CommandState> run(OwnedProcess.LineListener lines, String... command);
LiveData<CommandState> run(int timeoutSeconds, OwnedProcess.LineListener lines, String... command);

LiveData<CommandState> runChroot(String... command);          // same three shapes
LiveData<CommandState> runChroot(OwnedProcess.LineListener lines, String... command);
LiveData<CommandState> runChroot(int timeoutSeconds, OwnedProcess.LineListener lines, String... command);
```

- Each vararg is one shell line; they run in a single root shell, in order
  (same contract as `ShellExecuter.RunAsRoot(String[])`).
- Default deadline 600 s. `runChroot*` wraps with the bootkali chroot wrapper
  (`busybox chroot <mnt> /usr/bin/sudo -E PATH=... su -c ...`), so commands are
  Kali-side strings like `"service apache2 start"`.
- Line events go to the listener on reader threads — hand it a
  `CommandConsoleBuffer` (below), not a View.
- Runs execute under a `setsid` supervisor (from `OwnedProcess`): group-isolated,
  streamed, deadline'd, and `cancel()` verifies the whole group died before the
  state goes terminal. On devices with no setsid at all it degrades to the
  legacy unsupervised mode (destroy-only cancel) rather than refusing to run.

`CommandState` is sealed-style; screens flip controls from state, never button text:

```java
rootCommand.run(buffer, "macchanger -m " + mac + " " + iface)
    .observe(getViewLifecycleOwner(), state -> {
        binding.runButton.setEnabled(!state.isRunning());
        if (state instanceof CommandState.Running) {
            // optional: state.cancelRequested() shows a stopping hint
        } else if (state instanceof CommandState.Succeeded) {
            appendConsole(state.result().stdout);
        } else if (state instanceof CommandState.Failed) {
            appendConsole(state.result().describeFailure());   // one line + stderr tail
        } else if (state instanceof CommandState.Cancelled) {  // user pressed stop
            appendConsole(state.result().describeFailure());
        }
    });

// Stop button:
if (state instanceof CommandState.Running) ((CommandState.Running) state).cancel();
```

Terminal states carry the `CommandResult` (also `state.result()`, null while
running). `CommandResult.isSuccess()` and `describeFailure()` are the only
failure text you should need; `result.command` is already redacted for logs.

### Synchronous runs (you are already on a worker thread — NEVER the main thread)

```java
CommandResult runSync(String... command);                   // 240 s cap
CommandResult runSync(int timeoutSeconds, String... command);
CommandResult runChrootSync(String... command);
CommandResult runChrootSync(int timeoutSeconds, String... command);
```

For probe/toggle work inside your own executor (the `KaliServicesExecutor`
pattern). Bounded like the wifi module's probes: busybox `timeout` belt when
busybox is installed, plus a hard Java deadline; separate stdout and stderr.

## ServiceProbe — real state for status rows

```java
ServiceStatus probe(String checkCommand);            // sync, worker thread only
ServiceProbe.monitor("sshd").live()                  // LiveData<ServiceStatus>, starts UNKNOWN
ServiceProbe.monitor("sshd").refresh()               // debounced re-probe on nh-cmd
ServiceProbe.monitor("sshd").override(ServiceStatus.RUNNING)  // during a toggle
ServiceStatus.label(context)                         // "On"/"Off"/"Running"/"Error"/"Unknown"
```

`checkCommand` accepts the kaliservices contract: a bare process name (the
`CommandforCheckServiceStatus` column, e.g. `"sshd"`) uses the
`busybox ps | grep -v grep | grep -w` idiom; anything with shell shape runs as
a root command whose stdout lines `1`/`0` decide (the `assets/scripts/check-*`
contract). Timed-out probes read as `UNKNOWN`, failed ones as `ERROR`.

Toggle flow that cannot race:

```java
monitor.override(ServiceStatus.RUNNING);
RootCommand.runChroot(startCommand).observe(..., state -> {
    if (!(state instanceof CommandState.Running)) monitor.refresh();
});
```

`portOpen(int port)` is optional (parses `/proc/net/tcp` + `tcp6`, no busybox
needed).

## CommandConsoleBuffer — console memory

```java
CommandConsoleBuffer buffer = new CommandConsoleBuffer();
RootCommand.run(buffer, command);            // buffer IS the line listener
buffer.live().observe(getViewLifecycleOwner(), lines -> renderConsole(lines));
buffer.snapshot();                            // List<String>, for save/share
buffer.clear();
```

Ring buffer: 500 lines / 16 KB, per-line cap 1024 chars, notifications
rate-limited to ~2/s (wifi's `WifiSessionState.log()` pattern), flushed
automatically when a command finishes. Feed `TechConsoleView` from
`buffer.live()`.

## OwnedProcess — long sessions (advanced)

Screens that run minute-long interactive tools under a foreground service
should drive `OwnedProcess` directly, exactly like
`wifi/WifiSessionEngine` does. The supervisor machinery (setsid, token dirs,
TERM→2 s→KILL group traps, close() that verifies death) is shared with the
wifi module — `wifi/ChrootRunner.OwnedProcess` now subclasses
`command/OwnedProcess` with a chroot `Environment`. Do not change wifi
behavior; treat it as the reference consumer.

## Threading contract

- `run`/`runChroot`/`monitor(...)`/`Running.cancel()`: any thread, main included.
- `runSync`/`runChrootSync`/`probe`/`portOpen`: worker threads only (they block).
- Everything shell-ish queues on one named single thread (`nh-cmd`); process
  output drains on dedicated reader threads (`nh-cmd-output`/`-error`).

## Known boundaries (deliberate)

- Verified kills need the process to stay in the supervisor's group; tools that
  daemonize into their own session (double-fork + setsid) are outside any
  process-group contract — same boundary the wifi module has.
- Without busybox_nh: no inner timeout belt on host commands (Java deadline and
  supervisor traps still bound the run), and the stop script falls back to
  toybox `tr`/`grep`.
- `su` exit codes on devices where `setsid` forks (no busybox) may fall back to
  the marker exit code; the marker is authoritative whenever it arrives.
- User-facing strings live in `res/values/strings.xml` under
  `AGENT:foundation-command` (`nh_cmd_*`). Reuse them; don't fork new ones for
  the same texts.
