#!/usr/bin/env python3
"""Dead-resource scanner v3 for the NetHunter app.

Reference sources:
  - src/**.java: R.<type>.<name>  AND  <PascalCase>Binding (ViewBinding classes
    reference layouts without R.layout.*)
  - AndroidManifest.xml + every res/**/*.xml except translation mirrors
    (values-de): @type/name, @+id/name, @id/name, ?attr/name
Cascade: file-based resources deemed dead (layouts/menus/drawables/color files)
stop contributing references; iterate to fixpoint.
Qualifier overrides (values-night colors, values-{sw600dp,w820dp,watch} dimens,
values-watch strings) keep the same-named base resource alive.
Duplicate-value rule: a dead string is kept when a DIFFERENT-NAMED string with
the identical value is still alive.
"""
import os, re, sys, collections

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)

def read(p):
    with open(p, encoding='utf-8', errors='replace') as f:
        return f.read()

defs = collections.defaultdict(set)
override_defs = collections.defaultdict(set)
de_mirror = set()
refs = collections.defaultdict(set)

def add_ref(rtype, name):
    if name and re.fullmatch(r'[A-Za-z0-9_.]+', name):
        refs[rtype].add(name)

VAL_FILES = ['res/values/attrs.xml','res/values/colors.xml','res/values/config.xml',
             'res/values/dimens.xml','res/values/ic_launcher_background.xml',
             'res/values/ids.xml','res/values/strings_dialog_terminal_theme.xml',
             'res/values/strings_terminal.xml','res/values/strings_wifi.xml',
             'res/values/strings.xml','res/values/styles_wifi.xml','res/values/styles.xml']
TAG2TYPE = {'string':'string','string-array':'array','integer-array':'array',
            'plurals':'plurals','color':'color','dimen':'dimen',
            'bool':'bool','integer':'integer'}

# string values for duplicate analysis: name -> value
string_values = {}

for p in VAL_FILES:
    txt = read(p)
    for m in re.finditer(r'<(string-array|integer-array|string|plurals|color|dimen|bool|integer|item)\b[^>]*name="([^"]+)"[^>]*>', txt):
        tag, name = m.group(1), m.group(2)
        if tag in TAG2TYPE:
            defs[TAG2TYPE[tag]].add(name)
        elif tag == 'item':
            t = re.search(r'type="(\w+)"', m.group(0))
            if t: defs[t.group(1)].add(name)
    for m in re.finditer(r'<string(?=[\s>])[^>]*name="([^"]+)"[^>]*>(.*?)</string>', txt, re.S):
        string_values[m.group(1)] = re.sub(r'\s+',' ',m.group(2)).strip()

for m in re.finditer(r'<string[^>]*name="([^"]+)"', read('res/values-de/strings.xml')):
    de_mirror.add(m.group(1))

KEEP_OVERRIDE = {'res/values-night':{'color'}, 'res/values-sw600dp':{'dimen'},
                 'res/values-w820dp':{'dimen'}, 'res/values-watch':{'dimen','string'}}
for d, types in KEEP_OVERRIDE.items():
    if not os.path.isdir(d): continue
    for fn in os.listdir(d):
        if not fn.endswith('.xml'): continue
        txt = read(os.path.join(d, fn))
        for m in re.finditer(r'<(\w+)[^>]*name="([^"]+)"', txt):
            t = TAG2TYPE.get(m.group(1))
            if t in types: override_defs[t].add(m.group(2))

FILE_TYPES = {'drawable','color','layout','menu','xml','mipmap','font','anim','raw'}
file_map = collections.defaultdict(lambda: collections.defaultdict(list))  # type -> name -> [paths]
for dp, _, fns in os.walk('res'):
    rtype = os.path.basename(dp).split('-')[0]
    if rtype in FILE_TYPES:
        for fn in fns:
            name = os.path.splitext(fn)[0]
            defs[rtype].add(name)
            file_map[rtype][name].append(os.path.join(dp, fn))

REF_RE = re.compile(r'@(string|drawable|layout|menu|dimen|color|array|anim|font|mipmap|xml|raw|integer|bool|style)/([A-Za-z0-9_.]+)')
ID_RE = re.compile(r'@\+?id/([A-Za-z0-9_]+)')

java_files = [os.path.join(dp, fn) for dp, _, fns in os.walk('src') for fn in fns if fn.endswith('.java')]
java_txt = {p: read(p) for p in java_files}
all_java = '\n'.join(java_txt.values())

res_xmls = [os.path.join(dp, fn) for dp, _, fns in os.walk('res')
            for fn in fns if fn.endswith('.xml') and not os.path.join(dp, fn).startswith('res/values-de')]
manifest_txt = read('AndroidManifest.xml')

# ViewBinding class names used in src -> live layouts
binding_used = set()
for name in defs['layout']:
    cls = ''.join(s.capitalize() for s in name.split('_')) + 'Binding'
    if re.search(r'\b' + cls + r'\b', all_java):
        binding_used.add(name)

# static refs from java + manifest
for txt in java_txt.values():
    for m in re.finditer(r'\bR\.([A-Za-z]+)\.([A-Za-z0-9_]+)', txt):
        add_ref(m.group(1), m.group(2))
def scan_txt(txt):
    for m in REF_RE.finditer(txt): add_ref(m.group(1), m.group(2))
    for m in ID_RE.finditer(txt): add_ref('id', m.group(1))
scan_txt(manifest_txt)

# cascade: iteratively decide dead file-based resources
FILE_KINDS = ('layout','menu','drawable','color','xml')
dead_files = set()  # (rtype, name)

def collect_refs(dead_set):
    """refs from java + manifest + live res xml files only"""
    r = collections.defaultdict(set)
    for k, v in refs.items(): r[k] |= v
    for n in binding_used: r['layout'].add(n)
    for path in res_xmls:
        rtype = os.path.basename(os.path.dirname(path)).split('-')[0]
        if rtype in FILE_KINDS:
            nm = os.path.splitext(os.path.basename(path))[0]
            if (rtype, nm) in dead_set: continue
        txt = read(path)
        for m in REF_RE.finditer(txt): r[m.group(1)].add(m.group(2))
        for m in ID_RE.finditer(txt): r['id'].add(m.group(1))
    return r

while True:
    r_local = collect_refs(dead_files)
    newly = set()
    for rtype in ('layout','menu','drawable','color'):
        for name in defs[rtype]:
            if name in r_local[rtype]: continue
            if name in override_defs.get(rtype, ()): continue
            if (rtype, name) not in dead_files:
                newly.add((rtype, name))
    if not newly: break
    dead_files |= newly

final_refs = collect_refs(dead_files)

TYPES = ['string','array','plurals','dimen','color','drawable','layout','menu','id','bool','font','anim','raw']
dead_values = collections.defaultdict(list)
for t in ('string','array','plurals','dimen','color','id','bool'):
    for name in sorted(defs.get(t, ())):
        if name in final_refs.get(t, ()): continue
        if name in override_defs.get(t, ()): continue
        dead_values[t].append(name)

# duplicate-value keep rule: dead string kept if same-value partner (diff name) alive
alive_strings = set(defs['string']) - set(dead_values['string'])
value_to_names = collections.defaultdict(list)
for n, v in string_values.items(): value_to_names[v].append(n)
kept_dup, dead_strings_final = [], []
for n in dead_values['string']:
    partners = [x for x in value_to_names[string_values.get(n,'')] if x != n]
    if any(x in alive_strings for x in partners):
        kept_dup.append((n, [x for x in partners if x in alive_strings][:3]))
    else:
        dead_strings_final.append(n)

out = []
out.append("== DEAD FILE-BASED ==")
for rtype in ('layout','menu','drawable','color'):
    names = sorted(n for (t, n) in dead_files if t == rtype)
    out.append(f"\n[{rtype}] {len(names)}")
    for n in names:
        paths = file_map[rtype].get(n, [])
        out.append(f"  {n}  -> {' '.join(paths)}")

out.append("\n== DEAD STRINGS/ARRAYS/DIMENS/COLORS/IDS ==")
for t in ('string','array','plurals','dimen','color','id','bool'):
    lst = dead_strings_final if t == 'string' else dead_values[t]
    if not lst: continue
    out.append(f"\n[{t}] {len(lst)}")
    for n in lst:
        tag = ' [de-mirror]' if t == 'string' and n in de_mirror else ''
        out.append(f"  {n}{tag}")

out.append(f"\n== dead strings KEPT by duplicate-value rule == {len(kept_dup)}")
for n, partners in kept_dup:
    out.append(f"  {n}  (alive same-value: {', '.join(partners)})")

out.append("\n== qualifier overrides keeping base alive ==")
for t in TYPES:
    both = sorted(defs.get(t,set()) & override_defs.get(t,set()))
    if both: out.append(f"[{t}] {len(both)}: {' '.join(both)}")

print('\n'.join(out))
with open('/tmp/opencode/deadres3.txt','w') as f: f.write('\n'.join(out))

candidates = {
    'layout':  sorted(n for (t, n) in dead_files if t == 'layout'),
    'menu':    sorted(n for (t, n) in dead_files if t == 'menu'),
    'drawable':sorted(n for (t, n) in dead_files if t == 'drawable'),
    'colorfile':sorted(n for (t, n) in dead_files if t == 'color'),
    'string': dead_strings_final,
    'array': dead_values['array'],
    'plurals': dead_values['plurals'],
    'dimen': dead_values['dimen'],
    'color': dead_values['color'],
    'id': dead_values['id'],
    'bool': dead_values['bool'],
}
import json
with open('/tmp/opencode/deadres3_candidates.json','w') as f:
    json.dump(candidates, f, indent=1)
