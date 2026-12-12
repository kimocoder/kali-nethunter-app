# Design system (Hi-Tech)

The contributor guide to the app's design system: tokens, text, components,
and the command layer that feeds them. The full law is `SPEC/STYLE.md`
(phone) and `SPEC/WATCH.md` (round screens); this file is the working digest.
When the two disagree, the spec wins — file an issue, don't fork a third
system. Everything described here is verified against the sources it names;
the component gallery (drawer → **Component gallery**) shows all of it live.

Three sentences of law before anything else:

- **One accent.** `system_accent` (Kali cyan). Interactive things, selection,
  emphasis. Status colors are not accents; accents are not status colors.
- **Hairlines, not elevation.** 1dp strokes on flat surfaces. Cards 12dp
  corners; buttons 0dp (sharp). Sharp buttons are a signature, not an
  oversight.
- **State comes from probes.** Buttons, toggles and status rows render state
  that was measured (root command, service probe, file check). Nothing
  infers state from its own label. A button that says "Stop" is a display,
  not a source of truth.

## Tokens

All color tokens live twice: `res/values/colors.xml` (light values) and
`res/values-night/colors.xml` (dark values), under the **same names**.
`Theme.Nethunter` parents off Material3 DayNight, so the mode flip resolves
itself — you never hardcode a hex value in a layout to "fix" a theme.

| Token | Dark | Light | Job |
| --- | --- | --- | --- |
| `system_bg` | #10131A | #F4F6F8 | window background (canvas) |
| `hightech_card` | #1E1E1E | #FFFFFF | card surface (via `bg_card_tech`) |
| `system_card_bg` | #181C24 | #EAEEF2 | nested surface, run bar |
| `system_card_button_bg` | #1A2233 | #FFFFFF | buttons, chips, input fills |
| `md_theme_dark_surfaceVariant` | #23272F | #EAEEF2 | tertiary surface, unchecked switch track |
| `md_theme_dark_outlineVariant` | #3A3F4B | #E1E6EA | the 1dp hairline |
| `md_theme_dark_onSurface` | #E0E0E0 | #1B1F24 | primary text |
| `md_theme_dark_onSurfaceVariant` | #C6C6D0 | #47505A | tertiary text |
| `system_tab_text` | #B0BEC5 | #47505A | secondary/label text |
| `system_accent` | #00FFF6 | #00838F | **the** accent (interactive, selection, emphasis) |
| `system_accent_tint` | 20% cyan | 20% teal | checked-chip fill (see `res/color/tech_chip_bg`) |
| `system_status_on` / `_off` / `_running` / `_error` | #53B96A / #6B7A85 / #FFB74D / #E57373 | same | status rows and nothing else |

Dark is the default look; light uses the same names with light values. The
canvas gradient is `bg_tech_gradient` (`system_bg` → `system_bg_gradient_center`
→ `md_theme_dark_surfaceVariant`); screens may use `system_bg` flat instead.

Naming is law: `system_*`, `Tech.*`, `hightech_card`, `md_theme_dark_*`.
No parallel `nh_color_` universe, no new per-screen accents. The legacy
`settings_accent_color` and the per-screen oranges/purples/greens are gone
(`tools/deadres_prune.py` removed them); if you meet one in an old branch,
migrate it to `system_accent`.

**Adding a token correctly:**

1. Define it in `res/values/colors.xml` with the **light** value.
2. Define the same name in `res/values-night/colors.xml` with the dark value
   (unless it is genuinely mode-blind, like the status colors — then no
   night entry, and say so in a comment).
3. Reference it as `@color/<name>`; never paste the hex.
4. If it is a status color, it starts with `system_status_` and it will never
   be used as an accent. If it is anything interactive, it's `system_accent`
   or a tint of it — you probably don't need a new token at all.

Dimens follow the same discipline (`res/values/dimens.xml`):
`system_space_xs/sm/md/lg/xl` (4/8/12/16/24dp), `system_radius_card` 12dp,
`system_stroke` 1dp, `system_touch_target` 48dp, `system_screen_pad` 12dp
(24dp on sw600dp+, via `res/values-sw600dp/`). No new hardcoded dp in
layouts. State colors, notably, are identical in both modes — status means
the same thing day and night.

## Text

| Style | Size | Color | Use |
| --- | --- | --- | --- |
| `Tech.Text.Mono` | 12sp | onSurface | machine text: logs, macs, IPs, paths, status words |
| `Tech.Text.Mono.Large` | 15sp | onSurface | primary consoles (`TechConsoleView` sets it itself) |
| `Tech.Text.Caption` | 12sp med | tab_text | captions, dense labels |
| `Tech.Text.Label` | 13sp med | tab_text | input hints, checkbox rows |
| `Tech.Text.Body` | 15sp | onSurfaceVariant | body copy, row labels |
| `Tech.Text.Title` | 17sp med | onSurface | titles |
| `Tech.Text.Headline` / `.Display` | 22 / 28sp | onSurface | big text, rarely |

Section headers are their own layout (`view_tech_section_header`): 18sp bold
`system_accent` on `Tech.Text.Title`, marked as an accessibility heading —
`TechCardView`/`TechFormSection` add them via `app:techTitle`, so you rarely
touch the layout directly.

**When monospace:** if the string would survive being pasted into a shell —
output, paths, addresses, interface names, the word in a status chip — it's
`Tech.Text.Mono`. Human sentences are not machine text; give them `Body`.
Picker values that map to command tokens (see Localization) are machine text
even though humans read them.

Buttons: `Tech.Button.Primary` (card-button fill, accent text/icons, sharp
corners, 1dp hairline stroke), `Tech.Button.Outlined` (accent stroke + text),
`Tech.Button.Danger` (error red text + stroke, same shape), each with a
`.Compact` variant for dense rows. Pickers use `Tech.Chip.Filter` chips in
single-selection groups; switch and checkbox chrome comes from the
`res/color/tech_switch_*` and `tech_chip_*` selectors (accent when checked,
hairline gray when not).

## Components

Sources in `src/com/offsec/nethunter/components/` (README there has the
long form). Each view inflates its own layout, so XML + ViewBinding just
works. Java only — no new dependencies.

### TechCardView

```xml
<com.offsec.nethunter.components.TechCardView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTitle="@string/section"    <!-- optional 18sp accent header -->
    app:techAccent="true">             <!-- optional; ONE per screen -->
    ...children (vertical)...
</com.offsec.nethunter.components.TechCardView>
```

```java
setTitle(CharSequence)   // null removes the header
setAccent(boolean)       // 2dp accent-stroke variant
getTitleView()           // null when built without techTitle
```

Use for grouped content on every screen. Padding defaults to 12dp; the
drawable's baked 8dp is overridden at the use site (an explicit
`android:padding` on the tag still wins). `app:techAccent` marks the ONE
emphasized section per screen — everywhere else is the plain hairline.

### TechToggleRow

```xml
<com.offsec.nethunter.components.TechToggleRow
    android:id="@+id/row_ssh"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:text="@string/ssh_service"
    app:techDescription="@string/ssh_detail" />   <!-- optional second line -->
```

```java
setOnCheckedChangeListener(TechToggleRow.OnCheckedChangeListener)
setChecked(boolean)          // user-style: fires the listener
setCheckedQuietly(boolean)   // probe-style: silent state sync
isChecked()  setLabel(...)  setDescription(...)
```

Use for service and settings rows. The whole row is a 48dp target (label taps
toggle too). When a probe reports real state, call `setCheckedQuietly` so
refreshing the UI does not re-fire the toggle and restart the service. Don't
use it as a checkbox in a form — that's `TechListDialogs`' checkbox field.

### TechStatusRow

```xml
<com.offsec.nethunter.components.TechStatusRow
    android:id="@+id/status_ssh"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:text="@string/ssh" />
```

```java
setStatus(TechStatus)                  // ON/OFF/RUNNING/ERROR/UNKNOWN
setStatus(TechStatus, String word)     // custom word, standard color
setLabel(CharSequence)
```

Use to display measured state: dot + monospace word tinted by
`system_status_*`, one TalkBack focus ("SSH: running"), polite live region so
background probes announce themselves. Never use it for actions, and never
feed it anything but a probe result or command outcome. `TechStatus.UNKNOWN`
renders in `system_tab_text` (there is no unknown-status token by design).
The command layer's `ServiceStatus` enum is the source you usually map from.

### TechFormSection

```xml
<com.offsec.nethunter.components.TechFormSection
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTitle="@string/target">
    <com.google.android.material.textfield.TextInputLayout ... />
    ...
</com.offsec.nethunter.components.TechFormSection>
```

Children (XML or added in code) are gap-spaced 8dp automatically — don't
write per-field margins. Style inputs like the gallery's form section:
`system_card_button_bg` fill, 1dp `md_theme_dark_outlineVariant` stroke,
`nh_ui_corner_sharp` corners, `app:hintTextAppearance="@style/Tech.Text.Label"`
(`payload_maker.xml` is a full-size example). Don't hand-roll a titled
LinearLayout; this is that.

### TechConsoleView

```xml
<com.offsec.nethunter.components.TechConsoleView
    android:id="@+id/console"
    android:layout_width="match_parent"
    android:layout_height="0dp"
    android:layout_weight="1" />       <!-- or a fixed/embedded height -->
```

```java
appendLine(String)                 // ring cap: 500 lines / 16 KB
setLines(List<String>)  getLines()  clear()
attachTo(TechConsoleBuffer)        // live mirror of a command buffer
copyToClipboard(Context)
```

Monospace `Tech.Text.Mono.Large` on `bg_card_tech`, gravity bottom, internal
scrolling, selectable text, polite live region. Follows output only while
already scrolled to the bottom — reading backwards is never yanked. On round
screens it restyles itself to the `watch_log_bg` pattern (10sp, capped
height when `wrap_content`); put embedded consoles inside the screen's
scroller, not as the outermost scroller (WATCH.md crown rules). Don't use a
plain `TextView` for output; the follow/trim/a11y behavior is the point.

### TechRunBar

```xml
<com.offsec.nethunter.components.TechRunBar
    android:id="@+id/runbar"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techRunLabel="@string/start"
    app:techSecondaryLabel="@string/clear" />   <!-- optional; hidden if unset -->
```

```java
setOnRunListener(Runnable)  setSecondaryListener(Runnable)
setRunEnabled(boolean)  setRunLabel(CharSequence)   // Start⇄Stop from REAL state
setBusy(boolean)         // spinner replaces the status dot
setStatus(TechStatus)  setStatus(TechStatus, CharSequence)  setStatusText(...)
setSecondaryLabel(CharSequence)   // null hides it
```

Sticky bottom bar: `system_card_bg`, 1dp top hairline, sharp buttons, own
bottom inset for edge-to-edge phones; restacks vertically on round screens.
Never compare button text to infer state — keep the runner's state object and
relabel from it. Actions live here so they never scroll away.

### TechEmptyView

```xml
<com.offsec.nethunter.components.TechEmptyView
    android:id="@+id/empty"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTone="empty" />          <!-- or "error": title tints system_status_error -->
```

```java
setIcon(int drawableRes)   // optional, hidden until set
setTitle(...)  setDetail(...)
setRetryListener(Runnable) // wiring one also shows the button
showRetry(boolean)  setTone(TONE_EMPTY / TONE_ERROR)
```

Every list and console needs an empty **and** an error state (screen-pattern
law). Default copy comes from `nh_ui_empty_*` / `nh_ui_error_*`; override the
title/detail when you know something more specific. Centered content is what
survives the round screen, which is why it's centered.

### TechListDialogs

```java
TechListDialogs.DialogField[] fields = {
    DialogField.text(label, hint),              // or .text(label, hint, inputType)
    DialogField.spinner(label, options),
    DialogField.checkbox(label, checked) };

TechListDialogs.add(context, fields, values -> ...);          // values in field order
TechListDialogs.edit(context, fields, currentValues, values -> ...);
TechListDialogs.delete(context, items, selectedIndexes -> ...);
TechListDialogs.move(context, items, (from, to) -> ...);      // list.add(to, list.remove(from))
TechListDialogs.backupRestore(context, currentPath, onBackup, onRestore);
```

The shared CRUD shells (~15 screens had cloned versions). MaterialAlertDialog
on the app theme, hairline sharp inputs, watch gets round-screen insets
automatically. Checkbox rows report `"true"/"false"` in `values`. Don't build
your own add/edit dialog; and note these are input shells — a destructive
confirm still needs the hold-to-confirm layer (below).

## Tool screen anatomy

Status at top, content in the middle, actions pinned at the bottom, output
filling what's left:

```xml
<LinearLayout orientation="vertical" height="match_parent">
    <ScrollView height="0dp" weight="1" clipToPadding="false">
        <LinearLayout padding="@dimen/system_screen_pad">
            <TechCardView techTitle="Status">
                <TechStatusRow text="Tool" ... />
            </TechCardView>
            <TechFormSection techTitle="..."> ...inputs... </TechFormSection>
            <!-- or a TechEmptyView when there is nothing to show -->
        </LinearLayout>
    </ScrollView>
    <TechConsoleView height="0dp" weight="1" />   <!-- primary console -->
    <TechRunBar techRunLabel="Start" />
</LinearLayout>
```

A `ConstraintLayout` chain works equally well for the sticky bar. Consoles
embedded in the scrollable content get fixed/capped heights from a
`nh_<screen>_console_*` dimen (phone value in `values/`, watch + sw600dp
overrides in their qualifier dirs — see `dimens.xml` for the convention).
`payload_maker.xml` is the reference implementation. Screens that run
minute-long interactive tools use `OwnedProcess` under a foreground service
instead (the Wi-Fi module is the reference consumer; see
`src/com/offsec/nethunter/command/README.md`).

## The command layer

`src/com/offsec/nethunter/command/` (README there is the API reference).
Java only, androidx LiveData only.

**`RootCommand`** — one-shot root commands. `RootCommand.init(context)` once
per app (idempotent) or everything throws `IllegalStateException`.

- `run(String... cmd)` / `runChroot(...)` → `LiveData<CommandState>`, safe to
  start from `onClick`. Each vararg is one shell line, run in order in a
  single root shell; `runChroot*` wraps in the bootkali chroot. Default
  deadline 600 s. Runs execute under a `setsid` supervisor (group-isolated,
  verified cancellation); devices without setsid degrade to legacy
  destroy-only mode rather than refusing.
- `runSync(...)` / `runChrootSync(...)` → `CommandResult`, **worker threads
  only** — they block. This is the probe/toggle path inside your own
  executor.

`CommandState` is sealed-style: `Running` (carries `cancel()`, main-thread
safe), then exactly one of `Succeeded` / `Failed` / `Cancelled`, each with
the `CommandResult`. `result.describeFailure()` is the only failure text you
should need (one line + stderr tail, already redacted). Screens flip
controls from state:

```java
RootCommand.runChroot(buffer, "service sshd start")
    .observe(getViewLifecycleOwner(), state -> {
        binding.runbar.setRunEnabled(!state.isRunning());
        if (state instanceof CommandState.Running) {
            // optional: state.cancelRequested() shows a stopping hint
        } else if (state instanceof CommandState.Succeeded) {
            monitor.refresh();                     // re-probe the real state
        } else if (state instanceof CommandState.Failed) {
            console.appendLine(state.result().describeFailure());
        }
    });
```

**`ServiceProbe`** — real state for status rows. `probe(cmd)` is sync
(worker thread only): a bare process name (`"sshd"`) runs the
`ps | grep -w` idiom; anything shell-shaped runs as a root command whose
stdout `1`/`0` decides. Timeouts read `UNKNOWN`, failures `ERROR`.
`monitor(cmd)` shares one debounced `LiveData<ServiceStatus>` per check:

```java
ServiceProbe.monitor("sshd").live()
    .observe(getViewLifecycleOwner(), s -> binding.statusSsh.setStatus(toTech(s)));
monitor.override(ServiceStatus.RUNNING);          // during a toggle
RootCommand.runChroot(startCmd).observe(..., st -> {
    if (!(st instanceof CommandState.Running)) monitor.refresh();
});
```

The `override` → run → `refresh` dance is the toggle flow that cannot race.
`portOpen(int)` is optional and reads `/proc/net/tcp{,6}` without busybox.

**`CommandConsoleBuffer`** — console memory. Ring buffer (500 lines /
16 KB, 1024 chars per line), thread-safe appends from reader threads,
LiveData notifications rate-limited to ~2/s and flushed when a command
finishes. It implements `TechConsoleBuffer`, so the console just mirrors it:

```java
CommandConsoleBuffer buffer = new CommandConsoleBuffer();
RootCommand.run(buffer, command);        // the buffer IS the line listener
binding.console.attachTo(buffer);        // seeds from snapshot, then live
```

**Threading contract:** `run`/`runChroot`/`monitor(...)`/`Running.cancel()`
from any thread; `runSync`/`runChrootSync`/`probe`/`portOpen` from worker
threads only. Everything shell-ish queues on the single `nh-cmd` thread;
output drains on `nh-cmd-output`/`-error` readers. No root I/O on the main
thread — not "rarely", not "just this once".

### Adding a tool screen, end to end

1. **Layout** `res/layout/<screen>.xml` — the anatomy skeleton above:
   scrollable content (`system_screen_pad`), status card + `TechStatusRow`s,
   `TechFormSection` inputs, `TechConsoleView`, `TechRunBar` last.
2. **Strings** in `res/values/strings.xml` inside your `AGENT:<screen>`
   section (see Localization). Reuse `nh_cmd_*` for command-failure text.
3. **Fragment** — `RootCommand.init()` in `onCreateView`; create the
   `CommandConsoleBuffer` and `attachTo` the console; observe the probe's
   `live()` and render with `setStatus`/`setCheckedQuietly`; wire the run
   bar's listener to `RootCommand.run/runChroot(buffer, ...)` and relabel
   from `CommandState`.
4. **Watch twin** `res/layout-watch/<same-name>.xml` if the screen ships on
   watch — same ids, same view types (WATCH.md). Run
   `python3 tools/watch_twin_check.py`; it exits 1 on drift.
5. **Empty/error states** for every list and console (`TechEmptyView`).
6. Destructive action? Confirm dialog + hold-to-confirm (below).
7. `./gradlew assembleDebug --console=plain`, then open the **Component
   gallery** and hold your screen next to it.

## The component gallery

Drawer → **Component gallery** (`ComponentGalleryFragment`, reachable in
`AppNavHomeActivity` via `component_gallery_item`). Every component with its
variants, wired to real state changes — the run bar relabels from a live
demo runner, status rows cycle, dialogs open. It is the living reference:
before writing XML, open the gallery and check what you're about to build
against what exists. It has no `layout-watch` variant on purpose (debug
screen; the components restyle themselves on watch).

## Watch (round screen) rules

Full law in `SPEC/WATCH.md`; the parts that bite most often:

- **Twin layouts**: `res/layout-watch/<name>.xml` must expose the **same
  android:id names on the same view types** as `res/layout/<name>.xml` —
  fragments and ViewBinding bind both unchanged. Drift is a
  NullPointerException waiting for a watch. `tools/watch_twin_check.py`
  enforces it.
- **Geometry**: usable circle ~233dp; bezel insets `watch_content_top` 42dp,
  side 14dp, bottom 10dp. Centered content survives, edge-aligned content
  doesn't, and full-bleed bottom corners are where run bars get clipped —
  never assume them.
- **No horizontal button rows** in watch variants — stack or center
  (`TechRunBar` restacks itself; `WatchUi.adaptForm` pills the buttons).
- **Consoles** on watch follow the `watch_log_bg` pattern (10sp mono,
  48–120dp) — `TechConsoleView` handles the swap itself.
- Interactive row titles carry `android:tag="watch_focus_title"` (built into
  the tech rows). Options menus must stay real `Menu` items, not in-layout
  buttons. Snowfall is phone-only by design.

## Destructive actions

Two confirmations for anything destructive (removing a chroot, flashing a
kernel, resetting state): a confirm dialog, then a second dialog whose
positive button is armed with **hold-to-confirm** — the label counts down
from 3 s while held ("Delete (hold 3 s)"); a plain tap only shows a hint.
TalkBack users (touch exploration enabled) confirm with a single tap, since
a hold is not expressible there. See `ChrootManagerFragment.armHoldToConfirm`
for the reference implementation (Kernel, USB Arsenal and Settings carry the
same pattern; copy it until it becomes a component).

## Localization

- Every user-visible string goes through `res/values/strings.xml`, inside
  the `AGENT:<owner>` section markers, so waves of work don't overwrite each
  other. Command-layer strings live under `AGENT:foundation-command`
  (`nh_cmd_*`) — reuse them, don't fork new text for the same failure.
- **Machine-value arrays must never be translated.** Arrays like
  `payloads`, `mpc_type_array`, `mpc_callback_array` or
  `usbarsenal_usb_states_win_lin` are UI contracts, not prose:
  `MPCFragment.typeToken()` compares the item **by value** (`"Bash [.sh]"` →
  `bash`), and platform arrays are **position-keyed** against their
  function lists. A translator "improving" `hid,mass_storage` silently
  breaks the tool. The locale mirrors already keep these verbatim — new
  arrays of machine values get `translatable="false"` (the convention
  `strings_wifi.xml` documents at the top of the file).
- Translations live in `res/values-de/`, `values-es/`, `values-fr/`,
  `values-ru/` (mirrors of the base strings; the dead-resource scanner
  treats them as translation mirrors, and the pruner replays its removals
  against them). `values-watch/strings.xml` **shortens** labels for the
  round screen — same language, less of it.
- Error messages state what failed and the stderr tail when available
  (`CommandResult.describeFailure()` already does). Sentence case, no ALL
  CAPS headings, no "Whoopsy daisy".
