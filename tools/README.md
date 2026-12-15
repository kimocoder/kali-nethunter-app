# Repo hygiene scripts

Python 3, no dependencies, run from the repository root. Between them they
keep the resource tree honest and the round-screen layouts shippable; run
them as the last step of any wave that touches `res/`, `src/`, or the
manifest. (`pmkid-helper/` is not a script but the Wi-Fi module's companion
binary — its README and `docs/wifi-module.md` cover it.)

## deadres_scan.py — find dead resources (read-only)

Scans the whole tree for resources nothing references: `R.<type>.<name>`
and ViewBinding class names in `src/**.java`, `@type/name` / `@+id/` /
`?attr/` references in `AndroidManifest.xml` and every `res/**/*.xml`
(except the `values-de` translation mirror). File-based deadness cascades to
a fixpoint — a dead layout stops contributing the references inside it —
and qualifier overrides (`values-night` colors, `values-{sw600dp,w820dp}`
dimens, `values-watch`) keep their base resource alive. A "dead" string is
also kept when a differently-named live string has the identical value.
Prints the report and writes `/tmp/opencode/deadres3.txt` plus a candidates
JSON for the pruner. **Run it** after resource-removal or screen-migration
waves, and read the output before believing it — it is a scanner, not an
executioner. Changes nothing.

## deadres_prune.py — remove verified-dead resources (one-shot)

The pruner that executed the verified-dead wave: a self-contained manifest
of names (182 strings, 13 arrays, 3 dimens, ~50 colors, 9 ids, plus dead
layouts/drawables) replayed against `res/values/` and the `values-de`
mirror, with `git rm` for the dead files. It removes entries by name,
asserts nothing it targeted survives anywhere (idempotent on rerun), and
keeps its documented exceptions: duplicate-value strings, the
`system_tab_selected` / `md_theme_dark_{background,primary,secondary}`
SPEC palette names, and the `snowfall` id. **Run it** only against a fresh
`deadres_scan.py` verdict — never add names by hand without one. Its main
use now is replaying the same removals against new translation mirrors
(e.g. when `values-fr` is reconciled).

## watch_twin_check.py — enforce the round-screen contract (exit 1 on drift)

Verifies `docs/design-system.md watch rules`'s law that every `res/layout-watch/<name>.xml`
exposes the same android:id names on the same view types as its phone twin,
so fragments and ViewBinding bind both unchanged (drift is a
NullPointerException waiting for a real watch). Beyond the twin contract it
checks: phone-only ids that code still references, `values-watch` overrides
that must resolve to base names, console-cap dimens that nothing reads,
fixed-height console tokens against the 48–120dp round-screen budget, no
horizontal button rows (2+ buttons) in watch twins, and that the outermost
scroller of a twin is a plain vertical one (crown routing depends on it).
Sanctioned one-way drift (snowfall phone-only, watch chrome) is cited
in-script from WATCH.md. **Run it** before merging anything that touches
`res/layout-watch/` or `res/values-watch/` — and after adding any watch
twin. Violations fail the run; informational rows do not.
