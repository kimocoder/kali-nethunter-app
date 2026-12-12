#!/usr/bin/env python3
"""One-shot pruner for verified-dead resources (see deadres_scan.py for the
analysis). Every name below was verified zero-reference by name across src/,
res/ (minus values-de mirrors), and AndroidManifest.xml, with ViewBinding
class names counted as layout references and cascade re-checks.

Kept despite zero direct refs (documented in the wave report):
  - strings whose VALUE duplicates a live string (rule: not dead)
  - colors system_tab_selected, md_theme_dark_{background,primary,secondary}
    (values-night overrides + SPEC/STYLE.md palette names)
  - bool db_compatibility_wal_supported (config.xml, outside this wave's scope)
  - id snowfall (ids.xml comment: kept for optional watch lookup)
"""
import json, os, re, subprocess, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)

c = json.load(open('/tmp/opencode/deadres3_candidates.json'))

KEEP_COLORS = {'system_tab_selected', 'md_theme_dark_background',
               'md_theme_dark_primary', 'md_theme_dark_secondary'}

strings = list(c['string'])      # 182 verified-dead strings
arrays  = list(c['array'])       # 13 verified-dead string-arrays
dimens  = list(c['dimen'])       # 3
colors  = [n for n in c['color'] if n not in KEEP_COLORS]  # minus spec keeps
ids     = list(c['id'])          # 9

FILES = [ 'res/layout/gps_info_dialog.xml' ] + \
    [p for n in c['drawable'] for p in
     subprocess.run(['git','ls-files',f'res/drawable*/{n}.*'],capture_output=True,text=True).stdout.split()] + \
    [f'res/color/{n}.xml' for n in ('box_stroke_color','ifc_box_stroke','ifc_hint_text',
        'ifc_text','nh_box_stroke_iface','nh_box_stroke_spinner',
        'switch_extensive_logging_thumb','switch_extensive_logging_track')]

VALUE_FILES = ['res/values/strings.xml','res/values/strings_wifi.xml',
               'res/values/strings_terminal.xml','res/values/strings_dialog_terminal_theme.xml']

def prune_values(path, names):
    """Remove <string>/<string-array>/<color>/<dimen>/id <item> elements whose
    name is in `names`. Handles multi-line elements; keeps comments/sections."""
    with open(path, encoding='utf-8') as f:
        lines = f.readlines()
    out, removed, skip_close = [], [], None
    open_re = re.compile(r'^\s*<(string-array|integer-array|string|plurals|color|dimen)\b[^>]*\bname="([^"]+)"')
    item_re = re.compile(r'^\s*<item\b[^>]*\bname="([^"]+)"[^>]*\btype="id"')
    item_re2 = re.compile(r'^\s*<item\b[^>]*\btype="id"[^>]*\bname="([^"]+)"')
    for line in lines:
        if skip_close:
            if skip_close in line:
                skip_close = None
            continue
        m = open_re.match(line) or item_re.match(line) or item_re2.match(line)
        if m:
            tag, name = m.group(1), m.group(2)
            if name in names:
                removed.append(name)
                closing = f'</{tag}>'
                if tag in ('string','string-array','integer-array','plurals','color','dimen') \
                        and closing not in line:
                    skip_close = closing
                continue
        out.append(line)
    with open(path, 'w', encoding='utf-8') as f:
        f.writelines(out)
    return removed

total = {}
# 1) strings + arrays in values/ and their values-de mirrors
targets = set(strings) | set(arrays)
found = set()
for f in VALUE_FILES:
    r = prune_values(f, targets)
    if r:
        print(f"{f}: removed {len(r)} entries")
        found |= set(r)
r = prune_values('res/values-de/strings.xml', targets)
print(f"res/values-de/strings.xml: removed {len(r)} mirrors")
assert found == targets, f"string/array mismatch: missing {sorted(targets - found)}, extra {sorted(found - targets)}"
# 2) dimens / colors / ids
r = prune_values('res/values/dimens.xml', set(dimens)); print(f"res/values/dimens.xml: removed {len(r)}")
assert sorted(r) == sorted(dimens), f"dimen mismatch: {r}"
r = prune_values('res/values/colors.xml', set(colors)); print(f"res/values/colors.xml: removed {len(r)}")
assert sorted(r) == sorted(colors), f"color mismatch: {r}"
r = prune_values('res/values/ids.xml', set(ids)); print(f"res/values/ids.xml: removed {len(r)}")
assert sorted(r) == sorted(ids), f"id mismatch: {r}"

# 3) files
for p in FILES:
    if os.path.exists(p):
        subprocess.run(['git','rm','-q',p], check=True)
        print(f"git rm {p}")
    else:
        print(f"MISSING FILE: {p}", file=sys.stderr)

print(f"\nTOTALS: strings+arrays targets={len(targets)}, dimens={len(dimens)}, colors={len(colors)}, ids={len(ids)}, files={len(FILES)}")
