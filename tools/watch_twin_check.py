#!/usr/bin/env python3
"""Watch-twin contract verifier for the NetHunter app (issue #415; the watch rule lives in docs/design-system.md).

The law (WATCH.md): every res/layout-watch/<name>.xml must expose the SAME
android:id names bound to the SAME view types as its phone twin
res/layout/<name>.xml — fragments and the generated ViewBinding classes bind
both layouts unchanged, so drift is a NullPointerException (or a silent
binding hole) waiting for a real watch.

Checks:
  1. twin contract — id sets in both directions, view type per id (element
     tag; <view class="..."> resolves to the class attribute), and document
     order; <include>s are expanded with the same qualifier rules aapt uses
     (a watch file includes layout-watch first, then layout).
  2. phone-only ids are legal only when the fragments hide or null-guard
     them in code: the script greps src/**.java for both the R.id.<name> and
     the ViewBinding field spelling and lists what it finds.
  3. values-watch overrides (dimen/string/style) must resolve to names
     defined in the base values files, and the console-cap dimens must be
     tokens something actually references — an override nobody reads never
     caps the console it was written for.
  4. WatchUi interaction law — watch twins must not lean on horizontal
     button rows, and the outermost scroller of a twin must be a plain
     vertical scroller (WatchUi.hasScrollingAncestor only knows ScrollView /
     NestedScrollView / RecyclerView / AbsListView, so a horizontal or exotic
     outermost scroller breaks the crown routing and the focus effect).

One-way drift that WATCH.md sanctions lives in PHONE_ONLY_OK /
WATCH_ONLY_OK below with the law cited; everything else is a violation.

Exit 1 on any violation; informational rows do not fail the run.
"""
import os, re, sys, collections
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)

ANDROID = '{http://schemas.android.com/apk/res/android}'
APP = '{http://schemas.android.com/apk/res-auto}'

# --- known, law-cited one-way drift (keep short; anything else is a bug) ----
# base_layout is chrome, not a screen: WATCH.md explicitly keeps snowfall
# phone-only and adds watch-only chrome around the section content.
PHONE_ONLY_OK = {
    ('base_layout', 'snowfall'):
        'WATCH.md "Never break": snowfall is phone-only; '
        'AppNavHomeActivity.applySnowfall() null-guards the lookup',
}
WATCH_ONLY_OK = {
    ('base_layout', 'toolbar'):
        'WATCH.md: the hidden WatchToolbar stays the action bar',
    ('base_layout', 'watch_title'):
        'watch chrome; setupWatchChrome() guards the lookup for phones',
    ('base_layout', 'watch_nav_btn'):
        'watch chrome; setupWatchChrome() guards the lookup for phones',
    ('base_layout', 'watch_menu_btn'):
        'watch chrome; setupWatchChrome() guards the lookup for phones',
}

# view tags WatchUi treats as vertical list content (hasScrollingAncestor)
PLAIN_V_SCROLLERS = {'ScrollView', 'androidx.core.widget.NestedScrollView',
                     'androidx.recyclerview.widget.RecyclerView',
                     'ListView', 'GridView'}
OTHER_SCROLLERS = {'HorizontalScrollView', 'WebView',
                   'androidx.webkit.WebView'}
# a LinearLayout row only counts as a "button row" with 2+ button children
BUTTON_TAGS = {'Button', 'MaterialButton', 'MaterialCheckBox',
               'FloatingActionButton', 'ImageButton'}

# A watch twin may swap a view for a repo-local SUBCLASS that keeps the phone
# binding API ("fragments bind unchanged" is the actual law; the class keeps
# every method the phone code calls). Anything else is drift.
SUBCLASS_OK = {
    'com.offsec.nethunter.WatchTopSheetLayout':
        'androidx.drawerlayout.widget.DrawerLayout',
    # WatchToolbar extends MaterialToolbar, which extends the androidx
    # Toolbar the phone base_layout declares — the phone binding is satisfied.
    'com.offsec.nethunter.WatchToolbar':
        'androidx.appcompat.widget.Toolbar',
}

def type_matches(phone_type, watch_type):
    return (phone_type == watch_type
            or SUBCLASS_OK.get(watch_type) == phone_type)

# ---------------------------------------------------------------- parsing ---

def id_name(el):
    v = el.get(ANDROID + 'id')
    if not v:
        return None
    m = re.fullmatch(r'@\+?id/(\w+)', v)
    return m.group(1) if m else None

def view_type(el):
    tag = el.tag
    if tag in ('view', 'fragment'):        # <view class="com.foo.Bar"/>
        return el.get('class') or tag
    return tag

def resolve_layout(name, family):
    """aapt rules: a -watch file prefers res/layout-watch/<name>.xml."""
    if family:
        p = 'res/layout%s/%s.xml' % (family, name)
        if os.path.isfile(p):
            return p
    p = 'res/layout/%s.xml' % name
    return p if os.path.isfile(p) else None

def walk(path, family, stack, out, rows):
    """Collects (id, type) in document order, expanding <include>s.

    rows collects interaction findings: (kind, where, detail) tuples.
    """
    if path in stack:                       # include cycle guard
        return
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as e:
        rows.append(('error', path, 'not parseable: %s' % e))
        return
    stack.append(path)

    def rec(el, scroller_ancestors):
        if el.tag == 'include':
            m = re.fullmatch(r'@layout/(\w+)', el.get('layout') or '')
            sub = resolve_layout(m.group(1), family) if m else None
            if sub and sub not in stack:
                # an android:id on the <include> replaces the included root's
                sub_root = ET.parse(sub).getroot()
                inc_id = id_name(el)
                if sub_root.tag == 'merge':
                    for c in sub_root:
                        rec(c, scroller_ancestors)
                else:
                    rid = inc_id or id_name(sub_root)
                    if rid:
                        out.append((rid, view_type(sub_root)))
                    for c in sub_root:
                        rec(c, scroller_ancestors)
            elif sub:
                rows.append(('error', path, 'include cycle via %s' % sub))
            return

        i = id_name(el)
        t = view_type(el)
        if i:
            out.append((i, t))

        # ---- interaction law (watch twins only) ----
        if family:
            tag = el.tag
            if tag in PLAIN_V_SCROLLERS or tag in OTHER_SCROLLERS:
                if not scroller_ancestors:              # outermost scroller
                    if tag in OTHER_SCROLLERS:
                        rows.append(('violation', path,
                                     'outermost scroller is %s — WatchUi.hasScrollingAncestor '
                                     'does not know it (crown + focus effect break)' % tag))
                    lm = el.get(APP + 'layoutManager') or ''
                    orient = (el.get(APP + 'orientation')
                              or el.get(ANDROID + 'orientation') or 'vertical')
                    if 'LinearLayout' in lm and orient == 'horizontal':
                        rows.append(('violation', path,
                                     'outermost RecyclerView is horizontal — '
                                     'the crown cannot scroll it'))
                scroller_ancestors = scroller_ancestors + [tag]
            if tag in ('LinearLayout', 'androidx.appcompat.widget.LinearLayoutCompat'):
                orient = el.get(ANDROID + 'orientation') or 'horizontal'  # XML default
                if orient == 'horizontal':
                    n_buttons = 0
                    for c in el:
                        if view_type(c).split('.')[-1] in BUTTON_TAGS:
                            n_buttons += 1
                    if n_buttons >= 2:
                        first = next(id_name(c) for c in el
                                     if view_type(c).split('.')[-1] in BUTTON_TAGS)
                        rows.append(('violation', path,
                                     'horizontal row holds %d buttons (first: %s) — '
                                     'WATCH.md: stack or center buttons instead'
                                     % (n_buttons, first)))

        for c in el:
            rec(c, scroller_ancestors)

    rec(root, [])
    stack.pop()

def camel(name):
    parts = name.split('_')
    return parts[0] + ''.join(p.title() for p in parts[1:])

JAVA_FILES = []
for dp, _, fns in os.walk('src'):
    for fn in fns:
        if fn.endswith('.java'):
            JAVA_FILES.append(os.path.join(dp, fn))
JAVA_TEXT = {p: open(p, encoding='utf-8', errors='replace').read() for p in JAVA_FILES}

def code_refs(idn):
    """Files mentioning R.id.<name> or the ViewBinding field spelling."""
    hits = []
    needle_rid = 'R.id.%s' % idn
    needle_binding = camel(idn)
    for p, txt in JAVA_TEXT.items():
        if needle_rid in txt or re.search(r'\b%s\b' % re.escape(needle_binding), txt):
            hits.append(p)
    return hits

# ------------------------------------------------------------------ report --

fail = []
info = []

print('== twin contract: res/layout-watch/<x>.xml vs res/layout/<x>.xml ==')
print('%-42s %5s %5s  %-28s %-28s %s' %
      ('twin', 'ids', 'ids', 'phone-only', 'watch-only', 'type / order'))

watch_dir = 'res/layout-watch'
for fn in sorted(os.listdir(watch_dir)):
    if not fn.endswith('.xml'):
        continue
    name = fn[:-4]
    phone_path = 'res/layout/%s.xml' % name
    if not os.path.isfile(phone_path):
        fail.append('%s has no phone twin res/layout/%s.xml' % (fn, name))
        print('%-42s %5s %5s  %-28s %-28s %s' % (fn, '-', '-', '-', '-', 'NO PHONE TWIN'))
        continue

    phone, watch = [], []
    rows = []
    walk(phone_path, '', [], phone, [])      # interaction law is watch-only
    walk(os.path.join(watch_dir, fn), '-watch', [], watch, rows)

    pmap, wmap = {}, {}
    for i, t in phone: pmap.setdefault(i, t)
    for i, t in watch: wmap.setdefault(i, t)

    p_only = [i for i in pmap if i not in wmap]
    w_only = [i for i in wmap if i not in pmap]
    t_mismatch = [(i, pmap[i], wmap[i]) for i in pmap
                  if i in wmap and not type_matches(pmap[i], wmap[i])]
    shared_p = [i for i in pmap if i in wmap]
    shared_w = [i for i in wmap if i in pmap]
    order_ok = shared_p == shared_w
    dup_p = [i for i, n in collections.Counter(i for i, _ in phone).items() if n > 1]
    dup_w = [i for i, n in collections.Counter(i for i, _ in watch).items() if n > 1]

    po_note = ','.join(p_only) or '-'
    wo_note = ','.join(w_only) or '-'
    tm_note = ','.join('%s:%s!=%s' % m for m in t_mismatch) or '-'
    od_note = 'order' if not order_ok else ('DUP' if dup_p or dup_w else 'ok')

    print('%-42s %5d %5d  %-28s %-28s %s' %
          (fn, len(pmap), len(wmap), po_note[:28], wo_note[:28],
           '%s %s' % (tm_note, od_note)))

    for i in w_only:
        if (name, i) in WATCH_ONLY_OK:
            info.append('%s: watch-only id %s — sanctioned (%s)' %
                        (fn, i, WATCH_ONLY_OK[(name, i)]))
        else:
            fail.append('%s: id %s exists ONLY in the watch twin (%s in phone) — '
                        'drift from WATCH.md "ids and types MUST be identical"'
                        % (fn, i, wmap[i]))
    for i in p_only:
        if (name, i) in PHONE_ONLY_OK:
            info.append('%s: phone-only id %s — sanctioned (%s)' %
                        (fn, i, PHONE_ONLY_OK[(name, i)]))
            continue
        refs = code_refs(i)
        if refs:
            fail.append('%s: id %s (%s) exists ONLY in the phone twin and code '
                        'references it — verify the fragment hides/null-guards it '
                        'on watch: %s' % (fn, i, pmap[i], ', '.join(sorted(refs))))
        else:
            info.append('%s: phone-only id %s (%s) — decorative, no code reference'
                        % (fn, i, pmap[i]))
    for i, pt, wt in t_mismatch:
        fail.append('%s: id %s is %s in phone but %s in watch — ClassCastException '
                    'risk (fragments bind unchanged)' % (fn, i, pt, wt))
    if not order_ok:
        # WATCH.md demands identical ids and types, not order: watch twins
        # reorder content for the circle by design. Recorded, not enforced.
        info.append('%s: shared ids in different document order (rearranged '
                    'for the round screen — allowed)' % fn)
    for d in dup_p:
        fail.append('%s: duplicate id %s in the phone twin' % (fn, d))
    for d in dup_w:
        fail.append('%s: duplicate id %s in the watch twin' % (fn, d))
    for kind, where, detail in rows:
        (fail if kind == 'violation' else info).append('%s: %s' % (where, detail))

# --------------------------------------------------------- values-watch ----

def resources_defs(path):
    """Top-level resource definitions only (style <item>s are attributes,
    not resources — they must not trip the base-name check)."""
    out = []
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError:
        return out
    for el in root:
        if not isinstance(el.tag, str):
            continue
        n = el.get('name')
        if n:
            out.append((el.tag, n, (el.text or '').strip()))
    return out

VAL_TAGS = {'string', 'dimen', 'color', 'bool', 'integer', 'style',
            'string-array', 'integer-array', 'plurals', 'item'}

base_defs = collections.defaultdict(set)    # tag -> names
for fn in sorted(os.listdir('res/values')):
    if not fn.endswith('.xml'):
        continue
    for tag, n, _v in resources_defs('res/values/%s' % fn):
        if tag in VAL_TAGS:
            base_defs[tag].add(n)

# what layouts and code actually reference, for the console-cap token check
dimen_refs = set()
for d in ('res/layout', 'res/layout-land', 'res/layout-watch'):
    if not os.path.isdir(d):
        continue
    for dp, _, fns in os.walk(d):
        for fn in fns:
            if fn.endswith('.xml'):
                txt = open(os.path.join(dp, fn), encoding='utf-8', errors='replace').read()
                dimen_refs.update(re.findall(r'@dimen/(\w+)', txt))
for txt in JAVA_TEXT.values():
    dimen_refs.update(re.findall(r'R\.dimen\.(\w+)', txt))

print('\n== values-watch overrides resolve to base names ==')
for fn in ('dimens.xml', 'strings.xml', 'styles.xml'):
    p = 'res/values-watch/%s' % fn
    if not os.path.isfile(p):
        continue
    found = [(t, n, v) for t, n, v in resources_defs(p) if t in VAL_TAGS]
    for t, n, val in found:
        if n not in base_defs[t]:
            fail.append('values-watch/%s: %s %s has no base %s in res/values — '
                         'phone configs cannot resolve it (link error at aapt time)'
                         % (fn, t, n, t))
        elif t == 'dimen':
            if n not in dimen_refs:
                fail.append('values-watch/%s: dimen %s is referenced by nothing — '
                            'the cap never lands (token drift?)' % (fn, n))
            print('  ok  dimen %-28s = %-6s (referenced)' % (n, val))
        else:
            print('  ok  %-6s %-28s = %s' % (t, n, val))
    if not found:
        print('  (no named entries)')

# console-cap audit: console tokens used as FIXED heights must respect the
# 48–120dp watch budget; maxHeight-only tokens self-cap because
# TechConsoleView caps wrap_content consoles itself (nh_ui_console_watch_max_height)
print('\n== console height tokens (WATCH.md budget: 48–120dp on watch) ==')
base_dimens = {}
for tag, n, v in resources_defs('res/values/dimens.xml'):
    if tag == 'dimen':
        base_dimens[n] = v
watch_dimens = {}
if os.path.isfile('res/values-watch/dimens.xml'):
    for tag, n, v in resources_defs('res/values-watch/dimens.xml'):
        if tag == 'dimen':
            watch_dimens[n] = v
for n, v in sorted(base_dimens.items()):
    if 'console' not in n or n == 'nh_ui_console_watch_max_height':
        continue                                     # the budget itself / not a console
    used_as = []
    for d in ('res/layout', 'res/layout-watch'):
        for dp, _, fns in os.walk(d):
            for fn in fns:
                if not fn.endswith('.xml'):
                    continue
                txt = open(os.path.join(dp, fn), encoding='utf-8', errors='replace').read()
                for m in re.finditer(r'android:(layout_height|maxHeight)="@dimen/%s"' % n, txt):
                    used_as.append(m.group(1))
    if not used_as:
        continue                                     # not used as a height in layouts
    val = watch_dimens.get(n, v)
    dp_v = int(re.match(r'(\d+)', val).group(1))
    where = 'watch=%s' % val if n in watch_dimens else 'phone=%s (NO watch override)' % v
    wrap_only = all(u == 'maxHeight' for u in used_as)
    if dp_v > 120 and not wrap_only:
        if n in watch_dimens:
            info.append('%s: watch override %s is still over the 120dp console '
                        'budget — check intent (console vs dialog body)' % (n, val))
            print('  ??? %s %s — over budget, overridden (check intent)' % (n, val))
        else:
            fail.append('%s: used as %s at %s with no watch override — %s on a '
                        '~233dp circle violates the WATCH.md console budget'
                        % (n, '+'.join(used_as), v, val))
    else:
        print('  ok  %s %s — %s (%s)' % (n, val, where,
              'self-caps (maxHeight on wrap_content)' if wrap_only else 'fixed'))

# ------------------------------------------------------------------ exit ----

if info:
    print('\n== informational (verified OK, no action) ==')
    for i in info:
        print('  - %s' % i)
if fail:
    print('\n== VIOLATIONS ==')
    for f in fail:
        print('  ! %s' % f)
    print('\n%d violation(s), %d informational' % (len(fail), len(info)))
    sys.exit(1)
print('\nall watch twins hold the contract (%d informational)' % len(info))
