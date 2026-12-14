# Shared Tech components

Custom views for issue #415's screen overhaul. Each view inflates its own
layout, so screens drop them in as plain XML tags and ViewBinding just works.
Design law: docs/design-system.md (tokens, hairlines, the three-rank button
ladder, the accent marks interactive state only); the watch twin rules ride
with it. Java only.

Open `ComponentGalleryFragment` (drawer → "Component gallery") to see every
component live before writing XML.

## Contents

| View | Job |
|---|---|
| `TechCardView` | card surface + optional section header |
| `TechToggleRow` | settings/service row with switch |
| `TechStatusRow` | label + status chip (dot + word) |
| `TechFormSection` | titled group with auto-spaced children |
| `TechConsoleView` | monospace output console |
| `TechRunBar` | sticky bottom action bar |
| `TechEmptyView` | empty + error state |
| `TechSkeletonView` | skeleton-shimmer loading (slow async only) |
| `TechListDialogs` | shared add/edit/delete/move/backup dialogs |
| `TechStatus` | enum behind status colors |

All are in `com.offsec.nethunter.components`.

## TechCardView

```xml
<com.offsec.nethunter.components.TechCardView
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTitle="@string/section"   <!-- optional neutral small-caps group label -->
    app:techAccent="true">             <!-- optional; ONE emphasized card per screen -->
    ...children (vertical)...
</com.offsec.nethunter.components.TechCardView>
```

```java
void setTitle(CharSequence)      // add/replace/remove(null) the header
void setAccent(boolean)          // swap to the 2dp accent-stroke variant
TextView getTitleView()          // null when built without a title
```

Use for any grouped content. Padding defaults to 16dp sides/bottom + 8dp top
(the card law: titles line up at one inset, the header hugs the top);
`android:padding` on
the tag overrides. `app:techAccent` is the ONE emphasized section per screen
(kernel.xml pattern) — plain hairline everywhere else.

## TechToggleRow

```xml
<com.offsec.nethunter.components.TechToggleRow
    android:id="@+id/row_ssh"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:text="@string/ssh_service"              <!-- row label -->
    app:techDescription="@string/ssh_detail" />     <!-- optional second line -->
```

```java
void setOnCheckedChangeListener(TechToggleRow.OnCheckedChangeListener l)
boolean isChecked()
void setChecked(boolean)          // user-style: fires the listener
void setCheckedQuietly(boolean)   // probe-style: silent state sync
void setLabel(CharSequence) / setDescription(CharSequence)
```

The whole row is a 48dp touch target. When a probe/service reports real state,
call `setCheckedQuietly` from your observer so refreshing the UI does not fire
the change listener (and re-toggle the service). The listener fires on user
taps only. Keep labels short and single-line — the 12sp watch clamp and
ellipsize are handled for you.

## TechStatusRow

```xml
<com.offsec.nethunter.components.TechStatusRow
    android:id="@+id/status_ssh"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:text="@string/ssh" />
```

```java
void setStatus(TechStatus status)                   // ON/OFF/RUNNING/ERROR/UNKNOWN
void setStatus(TechStatus status, String word)      // custom word, standard color
void setLabel(CharSequence)
```

Reads REAL state (probe result, service check) — never button text. Dot and
word are folded into one TalkBack focus announced as "SSH: running".

## TechFormSection

```xml
<com.offsec.nethunter.components.TechFormSection
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTitle="@string/target">
    <com.google.android.material.textfield.TextInputLayout ... />
    <com.google.android.material.textfield.TextInputLayout ... />
</com.offsec.nethunter.components.TechFormSection>
```

Children declared in XML or added in code are separated by 8dp automatically —
do not write per-field margins. Style inputs like the gallery's form section:
`system_card_button_bg` fill, 1dp `md_theme_dark_outlineVariant` stroke,
`nh_ui_corner_sharp` corners, `app:hintTextAppearance="@style/Tech.Text.Label"`.

## TechConsoleView

```xml
<com.offsec.nethunter.components.TechConsoleView
    android:id="@+id/console"
    android:layout_width="match_parent"
    android:layout_height="0dp"
    android:layout_weight="1" />
```

```java
void appendLine(String)                    // ring cap: 500 lines / 16KB
void setLines(List<String>)                // replace whole buffer
List<String> getLines()
void clear()
void attachTo(TechConsoleBuffer buffer)    // live mirror of a command buffer
void copyToClipboard(Context)
```

Monospace `Tech.Text.Mono.Large`, `bg_card_tech`, gravity bottom, internal
scrolling, `fadeScrollbars`, selectable text, `accessibilityLiveRegion`
polite. Follows output only while already scrolled to the bottom. On the
round screen it swaps itself to the `watch_log_bg` pattern (10sp, capped
height when `wrap_content`) — put it inside the screen's scroller (nested
scrollers are crown-secondary by design; docs/design-system.md watch rules).

`TechConsoleBuffer` is the minimal listener contract (currentLines +
listener) and Foundation B's `command.CommandConsoleBuffer` implements it:
screens hand the buffer to their runner and mirror it with
`attachTo(buffer)` — MPCFragment is the reference wiring.

## TechRunBar

```xml
<com.offsec.nethunter.components.TechRunBar
    android:id="@+id/runbar"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techRunLabel="@string/start"
    app:techSecondaryLabel="@string/clear" />   <!-- optional; hidden if unset -->
```

```java
void setOnRunListener(Runnable)
void setSecondaryListener(Runnable)
void setRunEnabled(boolean)
void setRunLabel(CharSequence)      // Start⇄Stop from the runner's REAL state
void setBusy(boolean)               // spinner replaces the status dot
void setStatusText(CharSequence)
void setStatus(TechStatus)          // dot color + standard word
void setStatus(TechStatus, CharSequence)
void setSecondaryLabel(CharSequence) // null hides it
```

Sticky bottom bar: `system_card_bg`, 1dp top hairline, ladder buttons (run =
`Primary`, secondary = `Tonal` — same fill as its row siblings, hierarchy by
color). Applies
its own bottom inset for edge-to-edge phones; restacks vertically on the
round screen. Never compare button text to infer state — keep a `running`
boolean (or the runner's state object) and relabel from it.

## TechEmptyView

```xml
<com.offsec.nethunter.components.TechEmptyView
    android:id="@+id/empty"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    app:techTone="empty" />          <!-- or "error": title tints system_status_error -->
```

```java
void setIcon(int drawableRes)        // optional; hidden until set
void setTitle(CharSequence) / setDetail(CharSequence)
void setRetryListener(Runnable)      // wiring one also shows the button
void showRetry(boolean)
void setTone(int)                    // TONE_EMPTY / TONE_ERROR
```

Defaults copy comes from `nh_ui_empty_*` / `nh_ui_error_*`. Use for empty AND
error states — every list and console needs both (docs/design-system.md screen pattern).

## TechSkeletonView

```xml
<com.offsec.nethunter.components.TechSkeletonView
    android:id="@+id/skeleton"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:visibility="gone"
    app:techSkeletonRows="4" />         <!-- default 3 -->
```

Placeholder stack for slow async loads: N rows of a 14dp label bar (~40%
wide) plus a right-aligned value bar, rounded `onSurfaceVariant` rects at
~30% alpha, with a subtle light band sweeping left→right over the bars
(~1.2s loop, hand-rolled LinearGradient — no shimmer dependency). With
`ReduceMotion` on, the bars render static and the sweep never starts.

Reach for it ONLY where a load genuinely blocks for a second or more —
a root command (ModulesFragment scan), a local db query
(SearchSploitFragment search), a device scan (BTMainFragment bluelog).
Synchronous or instant data renders directly; a skeleton for it would
just flash. And it is not a spinner: no spinners-in-cards, no per-row
loaders.

Precedence is loading > empty > content: show the skeleton while the
request is in flight (hide the screen's `TechEmptyView` then — detach
the ListView `setEmptyView` hook if one exists), hide it on populate
and let the adapter or the empty/error copy take over. The view never
toggles itself; the fragment owns the dance.

## TechListDialogs

```java
TechListDialogs.DialogField[] fields = {
    DialogField.text(label, hint),            // or .text(label, hint, inputType)
    DialogField.spinner(label, options),
    DialogField.checkbox(label, checked) };

TechListDialogs.add(context, fields, values -> ...);   // values in field order
TechListDialogs.edit(context, fields, currentValues, values -> ...);
TechListDialogs.delete(context, items, selectedIndexes -> ...);
TechListDialogs.move(context, items, (from, to) -> ...); // list.add(to, list.remove(from))
TechListDialogs.backupRestore(context, currentPath, onBackup, onRestore);
```

Checkbox rows report `"true"/"false"` in `values`. All dialogs are
`MaterialAlertDialogBuilder` on the app's `DialogStyleCompat` with control-radius
hairline inputs and `Tech.Text.Label` hints; watch builds get the round-screen
dialog insets automatically. Destructive actions still need their own
hold-to-confirm layer (docs/design-system.md) — these builders are the input/list shells.

## Tool screen recipe

status card leading the scroll → content → console filling the rest →
sticky run bar:

```xml
<LinearLayout orientation="vertical" height="match_parent">
    <ScrollView height="0dp" weight="1">
        <LinearLayout padding="@dimen/system_screen_pad">
            <TechCardView techTitle="Status">
                <TechStatusRow text="SSH" .../>
                <TechStatusRow text="VNC" .../>
            </TechCardView>
            <!-- form/content, or TechEmptyView when empty -->
        </LinearLayout>
    </ScrollView>
    <TechConsoleView height="0dp" weight="1" />
    <TechRunBar techRunLabel="Start" />
</LinearLayout>
```

The status card scrolls with the page; only the console and the run bar
stay fixed. Pinning the card above the scroller looks tidy in a mockup and
leaves the form a sliver of the screen on a real phone (USB Arsenal shipped
that and walked it back). If the card can be hidden with the scroll (an
unsupported/empty pane replacing it), the run bar's status must carry the
state instead.

A `ConstraintLayout` chain works equally well for the sticky bar. Status comes
from the shared command runner / ServiceStatus probes; buttons relabel from
that state. Reveal a `TechEmptyView` (empty or error tone) whenever the
console or list has nothing to show.

## A11y contract (for the audit)

- 48dp minimum touch targets everywhere (`system_touch_target`).
- `TechStatusRow` announces one focus: "label: state".
- Consoles are `accessibilityLiveRegion` polite; icons are decorative.
- Section headers are marked as accessibility headings (API 28+ —
  `setAccessibilityHeading` is API 28, and the components guard `>= 28`).
- Switch rows read label + state; no icon-only controls without descriptions.

## Notes

- `TechConsoleBuffer` is our own minimal interface; the `command/` package
  is on this branch and `CommandConsoleBuffer` implements it, so screens
  call `console.attachTo(buffer)` (MPCFragment does).
- `TechStatus.UNKNOWN` maps to `system_tab_text` — there is no
  `system_status_unknown` token; closest existing token used.
- The gallery has no `layout-watch` variant on purpose: it's a debug
  reference screen, and the components restyle themselves on watch.
