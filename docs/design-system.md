# Design system (Instrument)

The contributor digest of the app's design law: tokens, text, components,
and the command layer that feeds them. This file is the law — when code and
this file disagree, fix the code and file an issue; don't fork a third
system. The component gallery
(drawer → **Component gallery**) shows everything live.

The law in three sentences:

- **The accent marks interactive state and nothing else.** `system_accent`
  (NetHunter cyan #18FFFF night / #00838F day) appears on ONE primary action per view, on selections,
  and on focus. It never decorates chrome: not headers, not secondary
  outlines, not empty checkboxes, not icons inside neutral buttons. Status
  colors are not accents; accents are not status colors.
- **Chrome whispers, content speaks.** Group labels are neutral small-caps
  (`Tech.Text.SectionLabel`); titles and values carry size and hue.
  Hairlines, not elevation; one radius ladder — cards 12dp, every control
  8dp.
- **State comes from probes.** Buttons, toggles and status rows render state
  that was measured (root command, service probe, file check). Nothing
  infers state from its own label.

## Tokens

Every color token lives twice: `res/values/colors.xml` (light values) and
`res/values-night/colors.xml` (dark values), under the **same names**.
`Theme.Nethunter` parents off Material3 DayNight, so the mode flip resolves
itself — you never hardcode a hex in a layout to "fix" a theme.

| Token | Dark | Light | Job |
| --- | --- | --- | --- |
| `system_bg` | #0B0E14 | #F4F6F8 | window background (canvas) |
| `hightech_card` | #161C26 | #FFFFFF | card surface (via `bg_card_tech`) |
| `system_card_bg` | #161C26 | #EAEEF2 | nested surface, run bar |
| `system_card_button_bg` | #2E405E | #D7DFE9 | tonal buttons, chips, input fills |
| `md_theme_dark_surfaceVariant` | #1E2530 | #EAEEF2 | tertiary surface, unchecked switch track |
| `md_theme_dark_outlineVariant` | #262E3D | #E1E6EA | the 1dp hairline |
| `md_theme_dark_onSurface` | #E6EAF0 | #1B1F24 | primary text |
| `md_theme_dark_onSurfaceVariant` | #AEB8C4 | #47505A | tertiary text |
| `system_tab_text` | #9FB0C0 | #47505A | secondary/label text, section labels |
| `system_accent` | #18FFFF | #00838F | **the** accent — interactive only |
| `system_accent_foreground` | #0B0E14 | #FFFFFF | ink ON the accent fill (contrast law) |
| `system_accent_tint` | #3318FFFF | #1F00838F | checked-chip fill (`res/color/tech_chip_bg`), drawer active indicator |
| `system_status_on/off/running/error` | #53B96A / #6B7A85 / #FFB74D / #E57373 | same | status rows, nothing else |

Dark is the default look; the canvas gradient is `bg_tech_gradient`
(`system_bg` → `system_bg_gradient_center` → `md_theme_dark_surfaceVariant`),
or `system_bg` flat. The navy ladder (ground → card → raised → hairline) is
one hue stepped; the accent was chosen so no status color collides with
"interactive" in either mode. Naming is law: `system_*`, `Tech.*`,
`hightech_card`, `md_theme_dark_*` — no parallel `nh_color_` universe. The
legacy `settings_accent_color`, the per-screen oranges/purples/greens and the
neon-cyan era are gone; meet one in an old branch, migrate it to
`system_accent`.

**Adding a token correctly:**

1. Define it in `res/values/colors.xml` with the **light** value.
2. Define the same name in `res/values-night/colors.xml` with the dark value
   — unless it is genuinely mode-blind like the status colors (same meaning
   day and night), in which case no night entry, and a comment saying so.
3. Reference it as `@color/<name>`; never paste the hex.
4. Status colors start with `system_status_` and are never accents;
   interactive things are `system_accent` — you probably don't need a new
   token at all.

Dimens follow the same discipline (`res/values/dimens.xml`):
`system_space_xs/sm/md/lg/xl` (4/8/16/20/32dp), the radius ladder —
`system_radius_card` 12dp for cards, `system_radius_control` 8dp for every
interactive surface (buttons, inputs, filled boxes; `nh_ui_corner_sharp` is
the same value under its historical name) — `system_stroke` 1dp,
`system_touch_target` 48dp, `system_screen_pad` 16dp (24dp on sw600dp+ via
`res/values-sw600dp/`). No new hardcoded dp in layouts.

The spacing rungs have jobs: `sm` between fields and rows (and on a card's
top edge), `md` inside cards and screen gutters, `lg` above a section label
that opens a new group (a label leading its container takes no margin),
`xl` rarely, for a genuine break. A section label at `sm` reads glued to the
card above it; at `xl` it reads like a new screen.

## Text

| Style | Size | Color | Use |
| --- | --- | --- | --- |
| `Tech.Text.SectionLabel` | 12sp med, 0.08 tracking, ALL CAPS | tab_text | group labels (card/section headers) |
| `Tech.Text.Mono` | 12sp | onSurface | machine text: logs, macs, IPs, paths, status words |
| `Tech.Text.Mono.Large` | 15sp | onSurface | primary consoles (`TechConsoleView` sets it) |
| `Tech.Text.Caption` | 12sp med | tab_text | captions, dense labels |
| `Tech.Text.Label` | 13sp med | tab_text | input hints, checkbox rows |
| `Tech.Text.Body` | 15sp | onSurfaceVariant | body copy, row labels |
| `Tech.Text.Title` | 17sp med | onSurface | titles, toolbar title (`Tech.Text.ToolbarTitle`) |
| `Tech.Text.Base` | 16sp | textColorPrimary | legacy body (wifi, terminal sheets); new body copy takes `Body` |

There is no headline/display rank: the 22/28sp styles were retired with the
one-metric pass. A screen that seems to need big text usually needs a `Title`
and more air.

Section headers are `view_tech_section_header` (the neutral small-caps group
label, accessibility heading), added by `TechCardView`/`TechFormSection` via
`app:techTitle` — you rarely touch that layout directly. Chrome never wears
the accent: the hue and the size rank belong to content. `textAllCaps` is a
TextView attribute — set it on the view (the shared layouts already do).

**When monospace:** if the string would survive being pasted into a shell —
output, paths, addresses, interface names, the word in a status chip — it's
`Tech.Text.Mono`. Human sentences get `Body`; picker values that map to
command tokens (see Localization) are machine text even though humans read
them.

**Buttons are a three-rank ladder — pick a rank, never a color:**

| Rank | Style | Look | Use |
| --- | --- | --- | --- |
| 1 | `Tech.Button.Primary` | filled accent, `system_accent_foreground` ink | the ONE action per view (run bar's run button) |
| 2 | `Tech.Button.Outlined` | neutral hairline, onSurface ink | standalone secondary actions, retry (a row sharing fill goes Tonal — a transparent sibling reads smaller) |
| 2f | `Tech.Button.Tonal` | neutral filled (card-button surface), hairline | utility groups (terminal keys, key rows) where outlines would stack |
| — | `Tech.Button.Danger` | error stroke + ink on card-button fill | destructive ONLY |

`Primary`/`Outlined`/`Tonal`/`Danger` have `.Compact` variants for dense
rows. Every rank shares the same 14/8dp box padding, the 48dp floor and a
one-line label (`maxLines` 1, ellipsize end) — a label that wraps is a label
that's too long, not a button that should grow. A screen with two filled
accents is a bug: demote the second. Pickers use
`Tech.Chip.Filter` chips in single-selection groups; switch/checkbox chrome
comes from the `res/color/tech_switch_*`, `tech_chip_*` and
`tech_checkbox_tint` selectors (accent when checked, hairline gray when not —
an unchecked box outlined in the accent reads pre-selected).

## Components

Sources in `src/com/offsec/nethunter/components/` (README there has the
long form). Each view inflates its own layout, so XML + ViewBinding just
works. Java only. Snippets omit the usual `match_parent`/`wrap_content`.

### TechCardView

```xml
<TechCardView
    app:techTitle="@string/section"    <!-- optional small-caps group label -->
    app:techAccent="true">             <!-- optional; ONE per screen -->
    ...children (vertical)...
</TechCardView>
```

API: `setTitle(CharSequence)` (null removes) · `setAccent(boolean)` (2dp
accent-stroke variant) · `getTitleView()` (null without `techTitle`).

Use for grouped content on every screen; padding defaults to
`system_space_md` 16dp sides/bottom + `system_space_sm` 8dp top — the card
law: every card title lines up at the md inset (rows carry no horizontal
self-padding, so they sit flush with their header), and the header sits
tight to the card's top edge (explicit
`android:padding` on the tag wins). `app:techAccent` marks the ONE
emphasized section per screen; everywhere else stays plain hairline. Not a
form — that's `TechFormSection`.

### TechToggleRow

```xml
<TechToggleRow
    android:text="@string/ssh_service"
    app:techDescription="@string/ssh_detail" />   <!-- optional second line -->
```

API: `setOnCheckedChangeListener(...)` · `setChecked(boolean)` (user-style,
fires the listener) · `setCheckedQuietly(boolean)` (probe-style, silent) ·
`isChecked()` · `setLabel(...)` / `setDescription(...)`.

Use for service and settings rows; the whole row is a 48dp target (label
taps toggle too). When a probe reports real state call `setCheckedQuietly`,
so refreshing the UI does not re-fire the toggle and restart the service.
Not a form checkbox — that's `TechListDialogs`' checkbox field.

### TechStatusRow

```xml
<TechStatusRow android:text="@string/ssh" />
```

API: `setStatus(TechStatus)` (ON/OFF/RUNNING/ERROR/UNKNOWN) ·
`setStatus(TechStatus, customWord)` · `setLabel(...)`.

Use to display measured state: dot + monospace word tinted by
`system_status_*`, one TalkBack focus ("SSH: running"), polite live region
so background probes announce themselves. Never feed it anything but a probe
result or command outcome, and never use it as an action. `UNKNOWN` renders
in `system_tab_text` (no unknown token, by design); map from the command
layer's `ServiceStatus`.

### TechFormSection

```xml
<TechFormSection app:techTitle="@string/target">
    <TextInputLayout ... />
    ...
</TechFormSection>
```

Children (XML or code) are gap-spaced 8dp automatically — don't write
per-field margins. Style inputs like the gallery's form section:
`system_card_button_bg` fill, 1dp `md_theme_dark_outlineVariant` stroke,
`nh_ui_corner_sharp` corners, `app:hintTextAppearance="@style/Tech.Text.Label"`
(`payload_maker.xml` is a full-size example). Don't hand-roll a titled
LinearLayout; this is that.

### TechConsoleView

```xml
<TechConsoleView
    android:layout_height="0dp"
    android:layout_weight="1" />       <!-- or a fixed/embedded height -->
```

API: `appendLine(String)` (ring cap 500 lines / 16 KB) · `setLines(...)` /
`getLines()` / `clear()` · `attachTo(TechConsoleBuffer)` ·
`copyToClipboard(Context)`.

Monospace `Tech.Text.Mono.Large` on `bg_card_tech`, gravity bottom, internal
scrolling, selectable text, polite live region. Follows output only while
already scrolled to the bottom — reading backwards is never yanked. On round
screens it restyles itself to the `watch_log_bg` pattern (10sp, capped height
when `wrap_content`); embedded consoles live inside the screen's scroller,
never as the outermost one (see Watch rules below). A plain `TextView` for
output loses the follow/trim/a11y behavior — that behavior is the point.

### TechRunBar

```xml
<TechRunBar
    app:techRunLabel="@string/start"
    app:techSecondaryLabel="@string/clear" />   <!-- optional; hidden if unset -->
```

API: `setOnRunListener(...)` / `setSecondaryListener(...)` ·
`setRunEnabled(boolean)` · `setRunLabel(...)` (Start⇄Stop from REAL state) ·
`setBusy(boolean)` (spinner replaces the status dot) · `setStatus(...)` /
`setStatusText(...)` · `setSecondaryLabel(...)` (null hides it).

Sticky bottom bar, 56dp minimum (`nh_ui_runbar_min_height` — hand-built
bars like home's and the wifi session's use the same dimen): `system_card_bg`,
1dp top hairline, ladder buttons (run =
Primary, secondary = Tonal — same fill as the run button, hierarchy by
color), own
bottom inset for edge-to-edge phones; restacks vertically on round screens.
Never compare button text to infer state — keep the runner's state object
and relabel from it. Actions live here so they never scroll away.

### TechEmptyView

```xml
<TechEmptyView app:techTone="empty" />   <!-- or "error": title tints system_status_error -->
```

API: `setIcon(int)` (optional, hidden until set) · `setTitle(...)` /
`setDetail(...)` · `setRetryListener(Runnable)` (wiring one also shows the
button) · `showRetry(boolean)` · `setTone(TONE_EMPTY / TONE_ERROR)`.

Every list and console needs an empty **and** an error state (screen-pattern
law). Default copy comes from `nh_ui_empty_*` / `nh_ui_error_*`; override
title/detail when you know something more specific. Centered content is
what survives the round screen, which is why it's centered.

### TechSkeletonView

```xml
<TechSkeletonView
    android:visibility="gone"
    app:techSkeletonRows="4" />        <!-- default 3 -->
```

Placeholder bars with a sweeping highlight (static under ReduceMotion) for
loads that genuinely block a second or more — a root scan (Modules), a db
query (SearchSploit), a device scan (Bluetooth). Instant data renders
directly; a skeleton for it only flashes. Not a spinner, and never per row.

**State precedence is loading > empty > content, and exactly one shows.**
The view never toggles itself; the fragment owns the dance — skeleton up
hides the empty view and the list, populate hides the skeleton and lets the
list or the empty/error copy take over. Trap: `ListView.setEmptyView(null)`
re-shows the list from its stale adapter count, so detach the empty view
*before* assigning visibilities, and re-attach after the scan to re-sync
(`ModulesFragment.setScanning` is the reference). Run bar status is a state
too: a "Checking…" bar next to an error pane is two states at once.

### TechToast (messages)

```java
TechToast.show(context, message);          // or (context, message, true) for long
TechToast.show(context, R.string.x, args);
```

The one message channel (`utils/TechToast`): a card-styled snackbar (card
fill, hairline, card radius, screen-gutter margins) on the current screen,
callable from any thread. Stock `Toast.makeText` appears in exactly one
place — TechToast's own fallback when there is no window to show in. Errors
that belong to a run go to its console, not a message.

### Scrollers

Every visible scrollbar wears the quiet thumb:
`android:scrollbarThumbVertical="@drawable/scrollbar_thumb_tech"` +
`android:scrollbarSize="4dp"` (outline gray, accent while dragged). Lists
that draw no scrollbar (`scrollbars` unset on a RecyclerView, or `none` on
watch) don't need it. Don't pin big blocks above a scroller: status cards
lead the scroll and slide away, and only the console and run bar stay fixed
(see the anatomy below).

### TechListDialogs

```java
TechListDialogs.DialogField[] fields = {
    DialogField.text(label, hint),              // or .text(label, hint, inputType)
    DialogField.spinner(label, options),
    DialogField.checkbox(label, checked) };

TechListDialogs.add(context, fields, values -> ...);       // values in field order
TechListDialogs.edit(context, fields, currentValues, values -> ...);
TechListDialogs.delete(context, items, selectedIndexes -> ...);
TechListDialogs.move(context, items, (from, to) -> ...);   // list.add(to, list.remove(from))
TechListDialogs.backupRestore(context, currentPath, onBackup, onRestore);
```

The shared CRUD shells (~15 screens had cloned versions). MaterialAlertDialog
on the app theme, hairline control-radius inputs, watch gets round-screen insets
automatically. Checkbox rows report `"true"/"false"` in `values`. Don't
build your own add/edit dialog — and note these are input shells; a
destructive confirm still needs the hold-to-confirm layer (below).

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

The status card leads the scroll rather than pinning above it — USB Arsenal
shipped a pinned card and lost three quarters of its form viewport. If the
card can disappear with the scroll (an unsupported pane replacing the
content), the run bar's status has to carry the state.
A `ConstraintLayout` chain works equally well for the sticky bar. Consoles
embedded in scrollable content get fixed/capped heights from a
`nh_<screen>_console_*` dimen (phone value in `values/`, watch + sw600dp
overrides in their qualifier dirs). `payload_maker.xml` is the reference
implementation. Screens that run minute-long interactive tools use
`OwnedProcess` under a foreground service instead (Wi-Fi module is the
reference consumer; `command/README.md` has the details).

## The command layer

`src/com/offsec/nethunter/command/` (README there is the API reference).
Java only, androidx LiveData only.

**`RootCommand`** — one-shot root commands. `RootCommand.init(context)` once
per app (idempotent) or everything throws `IllegalStateException`.

- `run(String... cmd)` / `runChroot(...)` → `LiveData<CommandState>`, safe
  to start from `onClick`. Each vararg is one shell line, run in order in a
  single root shell; `runChroot*` wraps in the bootkali chroot. Default
  deadline 600 s. Runs execute under a `setsid` supervisor (group-isolated,
  verified cancellation); devices without setsid degrade to legacy
  destroy-only mode rather than refusing.
- `runSync(...)` / `runChrootSync(...)` → `CommandResult`, **worker threads
  only** — they block. This is the probe/toggle path inside your own
  executor. No root I/O on the main thread; not "rarely", not "just once".

`CommandState` is sealed-style: `Running` (carries `cancel()`, main-thread
safe), then exactly one of `Succeeded` / `Failed` / `Cancelled`, each with
the `CommandResult`. `result.describeFailure()` is the only failure text you
should need (one line + stderr tail, already redacted). Screens flip
controls from state, never from button text:

```java
RootCommand.runChroot(buffer, "service sshd start")
    .observe(getViewLifecycleOwner(), state -> {
        binding.runbar.setRunEnabled(!state.isRunning());
        if (state instanceof CommandState.Succeeded) monitor.refresh();
        else if (state instanceof CommandState.Failed)
            console.appendLine(state.result().describeFailure());
    });
```

**`ServiceProbe`** — real state for status rows. `probe(cmd)` is sync
(worker thread only): a bare process name (`"sshd"`) runs the
`ps | grep -w` idiom; anything shell-shaped runs as a root command whose
stdout `1`/`0` decides. Timeouts read `UNKNOWN`, failures `ERROR`.
`monitor(cmd)` shares one debounced `LiveData<ServiceStatus>` per check;
`portOpen(int)` optionally reads `/proc/net/tcp{,6}` without busybox. The
toggle flow that cannot race:

```java
monitor.override(ServiceStatus.RUNNING);          // during the toggle
RootCommand.runChroot(startCmd).observe(..., st -> {
    if (!(st instanceof CommandState.Running)) monitor.refresh();
});
```

**`CommandConsoleBuffer`** — console memory. Ring buffer (500 lines / 16 KB,
1024 chars per line), thread-safe appends from reader threads, LiveData
notifications rate-limited to ~2/s and flushed when a command finishes. It
implements `TechConsoleBuffer`, so the console just mirrors it:

```java
CommandConsoleBuffer buffer = new CommandConsoleBuffer();
RootCommand.run(buffer, command);        // the buffer IS the line listener
binding.console.attachTo(buffer);        // seeds from snapshot, then live
```

**Threading contract:** `run`/`runChroot`/`monitor(...)`/`Running.cancel()`
from any thread; `runSync`/`runChrootSync`/`probe`/`portOpen` from worker
threads only. Everything shell-ish queues on the single `nh-cmd` thread;
output drains on `nh-cmd-output`/`-error` readers.

### Adding a tool screen, end to end

1. **Layout** `res/layout/<screen>.xml` — the anatomy skeleton above:
   scrollable content (`system_screen_pad`), status card + `TechStatusRow`s,
   `TechFormSection` inputs, `TechConsoleView`, `TechRunBar` last.
2. **Strings** in `res/values/strings.xml` inside your `AGENT:<screen>`
   section (see Localization). Reuse `nh_cmd_*` for command-failure text.
3. **Fragment** — `RootCommand.init()` in `onCreateView`; `attachTo` the
   console; observe the probe's `live()` and render with
   `setStatus`/`setCheckedQuietly`; wire the run bar to
   `RootCommand.run/runChroot(buffer, ...)` and relabel from `CommandState`.
4. **Watch twin** `res/layout-watch/<same-name>.xml` if the screen ships on
   watch — same ids, same view types (Watch rules below). Run
   `python3 tools/watch_twin_check.py`; it exits 1 on drift.
5. **Empty/error states** for every list and console (`TechEmptyView`).
6. Destructive action? Confirm dialog + hold-to-confirm (below).
7. `./gradlew assembleDebug --console=plain`, then hold the screen against
   the **Component gallery**.

## The component gallery

Drawer → **Component gallery** (`ComponentGalleryFragment`, wired in
`AppNavHomeActivity` via `component_gallery_item`). Every component with its
variants, wired to real state changes — the run bar relabels from a live
demo runner, status rows cycle, dialogs open. It is the living reference:
before writing XML, open the gallery and check what you're about to build
against what exists. No `layout-watch` variant on purpose (debug screen; the
components restyle themselves on watch).

## Watch (round screen) rules

The parts that bite most often (full contract enforced by
`tools/watch_twin_check.py`):

- **Twin layouts**: `res/layout-watch/<name>.xml` must expose the **same
  android:id names on the same view types** as `res/layout/<name>.xml` —
  fragments and ViewBinding bind both unchanged, so drift is a
  NullPointerException waiting for a real watch. `tools/watch_twin_check.py`
  enforces it. **Geometry**: usable circle ~233dp; bezel insets
  `watch_content_top` 42dp / side 14dp / bottom 10dp; centered content
  survives, edge-aligned content doesn't, bottom corners get clipped.
- **No horizontal button rows** in watch variants — stack or center
  (`TechRunBar` restacks itself; `WatchUi.adaptForm` pills the buttons).
  **Consoles** follow the `watch_log_bg` pattern (10sp mono, 48–120dp) —
  `TechConsoleView` handles the swap itself.
- Interactive row titles carry `android:tag="watch_focus_title"` (built into
  the tech rows). Options menus stay real `Menu` items, not in-layout
  buttons. Snowfall is phone-only by design.

## Destructive actions

Two confirmations for anything destructive (removing a chroot, flashing a
kernel, resetting state): a confirm dialog, then a second dialog whose
positive button is armed with **hold-to-confirm** — the label counts down
from 3 s while held ("Delete (hold 3 s)"); a plain tap only shows a hint.
TalkBack users (touch exploration enabled) confirm with a single tap, since
a hold is not expressible there. See
`ChrootManagerFragment.armHoldToConfirm` for the reference implementation
(Kernel, USB Arsenal and Settings carry the same pattern; copy it until it
becomes a component).

## Localization

- Every user-visible string goes through `res/values/strings.xml`, inside
  the `AGENT:<owner>` section markers, so waves of work don't overwrite each
  other. Command-layer strings live under `AGENT:foundation-command`
  (`nh_cmd_*`) — reuse them, don't fork new text for the same failure.
- **Machine-value arrays must never be translated.** Arrays like `payloads`,
  `mpc_type_array`, `mpc_callback_array`, `usbarsenal_usb_states_win_lin`
  are UI contracts, not prose: `MPCFragment.typeToken()` compares the item
  **by value** (`"Bash [.sh]"` → `bash`), and platform arrays are
  **position-keyed** against their function lists. A translator "improving"
  `hid,mass_storage` silently breaks the tool. The locale mirrors already
  keep these verbatim; new machine-value arrays get `translatable="false"`
  (the convention `strings_wifi.xml` documents at the top of the file).
- Translations live in `res/values-de/`, `values-es/`, `values-fr/`,
  `values-ru/` (mirrors of the base strings; the dead-resource scanner
  treats them as translation mirrors, and the pruner replays its removals
  against them). `values-watch/strings.xml` **shortens** labels for the
  round screen — same language, less of it.
- Error messages state what failed and the stderr tail when available
  (`CommandResult.describeFailure()` already does). Sentence case, no ALL
  CAPS headings, no "Whoopsy daisy".
