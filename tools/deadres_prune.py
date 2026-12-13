#!/usr/bin/env python3
"""One-shot pruner for verified-dead resources (see deadres_scan.py for the
analysis). Every name below was verified zero-reference by name across src/,
res/ (minus values-de mirrors), and AndroidManifest.xml, with ViewBinding
class names counted as layout references and cascade re-checks.

Kept despite zero direct refs (documented in the wave report):
  - strings whose VALUE duplicates a live string (rule: not dead)
  - colors system_tab_selected, md_theme_dark_{background,primary,secondary}
    (values-night overrides + docs/design-system.md palette names)
  - bool db_compatibility_wal_supported (config.xml, outside this wave's scope)
  - id snowfall (ids.xml comment: kept for optional watch lookup)
"""
import json, os, re, subprocess, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
os.chdir(ROOT)

# Names actually pruned in this wave (kept self-contained so the same list can
# be replayed against new translation mirrors, e.g. values-fr at reconcile).
MANIFEST = {
 "string": [
  "AdvancedOptions",
  "BasicTools",
  "CanUSB",
  "CaringCaribou",
  "Configuration",
  "Data",
  "DataValue",
  "Dump",
  "InstallAndUpdateButtonText",
  "Listener",
  "LongPress",
  "MTU",
  "MainMenu",
  "Max",
  "Min",
  "SequenceValue",
  "SleepMS",
  "advancedOptionsSwitchText",
  "attack_launched",
  "audio_audio_control",
  "audio_description",
  "autorunningscripts",
  "badusb_label",
  "bdfproxy_cfg",
  "boot_notification_channel_description",
  "bt_service",
  "bt_spoof",
  "bt_tools",
  "btn_buffering",
  "btn_exit",
  "btn_starting",
  "buffer_infinite",
  "buffer_none",
  "can_advanced_options",
  "can_app_name",
  "can_configuration",
  "can_description",
  "can_elm327_relay_configuration",
  "can_hide_advanced_options",
  "can_hide_configuration",
  "can_hide_services",
  "can_tools_desc",
  "change_path",
  "checkingforchroot",
  "chickenoutbutton",
  "chroot_manager_add_metapackage",
  "customMAC",
  "deletingforroom",
  "download_latest_kali_chroot_from_official_image",
  "download_latest_kali_chroot_from_official_image2",
  "downloadfailscheck",
  "drawertitlecheckupdate",
  "elmrelay",
  "enable_karma",
  "error_title_empty",
  "existingchrootfound",
  "expand_collapse",
  "extract_chroot",
  "extractinganddeploying",
  "full_path_of_the_db_file_from_where_you_want_to_restore2",
  "full_path_to_where_you_want_to_save_the_database",
  "get_external_ip",
  "good",
  "gps_button_launch_app",
  "gps_permissions",
  "hometitle",
  "inject_characteristics",
  "inject_settings",
  "installing_notice",
  "kali_arm64",
  "kaliservices_full_path_restore_db",
  "kaliservices_full_path_save_db",
  "karma_loud",
  "kernel_flash_warning",
  "launch_kali_menu",
  "launch_kali_shell",
  "launch_kismet_nhterm",
  "launch_wifite",
  "legacychrootmessage",
  "legacychrootnegbutton",
  "legacychrootposbutton",
  "legacychroottitle",
  "loading_service",
  "loading_wait",
  "macchanger_current_hostname",
  "mana_bettercap_description",
  "mana_nat_full",
  "mana_nat_simple",
  "mana_nat_simple_bdf",
  "module_name",
  "msfautomotive",
  "nethunter_busybox_detect",
  "nethunter_current_interfaces",
  "nethunter_external_ip",
  "nethunter_full_path_db_restore",
  "nethunter_full_path_restoredb",
  "nethunter_full_path_save_db",
  "nethunter_full_path_savedb",
  "nethunter_kernelver_detect",
  "nethunter_terminal_detect",
  "nfc_tools_desc",
  "nh_canmain_err_iface_io",
  "nh_canmain_err_io",
  "nh_chroot_bar_installing",
  "nh_chroot_download_failed",
  "nh_chroot_remove_failed",
  "nh_chroot_restore_failed",
  "nh_hid_script_name_hint",
  "nh_kex_add_hdmi_res_title",
  "nh_kex_add_vnc_res_title",
  "nh_kex_backup_location",
  "nh_kex_console_empty_detail",
  "nh_kex_sessions_empty_detail",
  "nh_usb_hint_image",
  "nmap_all",
  "nmap_dontrandomize",
  "nogoingback",
  "nokalichrootfound",
  "objects_to_inject",
  "play_error",
  "problemdeletingoldfile",
  "randomMAC",
  "readonly",
  "reallyremovechroot",
  "rebootbutton",
  "rebootingdialogbody",
  "rebootingdialogtitle",
  "removekalichrootbutton",
  "rootdialogmessage",
  "rootdialognegbutton",
  "rootdialogposbutton",
  "rootdialogtitle",
  "service_servicename",
  "service_servicename_start",
  "service_servicename_stop",
  "settings_enforcing",
  "settings_permissive",
  "settings_string_enforcing",
  "settings_string_permissive",
  "setup_done_key",
  "shellshock_command",
  "sim",
  "space",
  "startingdownload",
  "switch_nexmon",
  "terminal_button_arrow_left",
  "terminal_button_arrow_right",
  "terminal_theme_picker_title",
  "toastForNoBusybox",
  "toast_error_permissions",
  "toast_input_error_launcher",
  "toastchrootmountedwarning",
  "toastdeletedchroot",
  "toastdeletingchroot",
  "toastmigratedchroot",
  "toastmigratingchroot",
  "turn_off_external_wifi",
  "txqueuelen",
  "type_the_full_path_of_your_kali_chroot_tarball_file",
  "unwritablestorageerror",
  "unzippinganduntarring",
  "unzippinguntarringdone",
  "update_kali_chroot",
  "usb_full_path_db_restore",
  "usb_full_path_db_save",
  "usb_no_image_mounted",
  "usbarsenal_current_usb_state",
  "usbarsenal_enabledfunctions",
  "usbarsenal_full_db_path_restore",
  "usbarsenal_full_db_path_save",
  "usbarsenal_no_image_mounted",
  "vnc_active_sessions",
  "vnc_content_description_none",
  "vnc_delay_time",
  "vnc_display_text",
  "vnc_kex_server_resolution_optional",
  "vnc_kex_server_status",
  "vnc_manage_kali_users",
  "vnc_user_text",
  "vnc_watch_sessions",
  "vnc_watch_status",
  "wpe_description"
 ],
 "array": [
  "array_insert_position",
  "array_move_position",
  "custom_commands_execmode_array",
  "custom_commands_sendto_array",
  "duckhunter_preset_array",
  "interface_opts",
  "tts_phrases",
  "tts_speeds",
  "tts_voices",
  "usb_adb",
  "usb_states",
  "usb_targets",
  "usbarsenal_usb_adb"
 ],
 "dimen": [
  "base_listItem_LR",
  "base_listItem_TB",
  "system_screen_pad_wide"
 ],
 "color": [
  "amber",
  "aqua",
  "black",
  "blue_grey",
  "bronze",
  "brown",
  "clearText",
  "clearTitle",
  "colorAccent",
  "cyan_200",
  "cyan_400",
  "dark_blue",
  "dark_green",
  "dark_grey",
  "dark_orange2",
  "dark_purple",
  "dark_red",
  "dark_yellow",
  "darkorange",
  "deep_orange",
  "deep_purple",
  "fuchsia",
  "gold",
  "green",
  "grey",
  "hightech_accent",
  "hightech_bg",
  "indigo",
  "light_blue",
  "light_blue2",
  "light_green",
  "light_green2",
  "light_grey",
  "light_orange",
  "light_pink",
  "light_purple",
  "light_yellow",
  "lime",
  "maroon",
  "md_theme_light_primary",
  "md_theme_light_surface",
  "md_theme_light_surfaceVariant",
  "medium_grey",
  "navy",
  "olive",
  "pink",
  "purple",
  "red",
  "settings_accent_color",
  "settings_font_color",
  "silver",
  "teal",
  "translucent_white",
  "transparent",
  "white",
  "yellow"
 ],
 "id": [
  "btn_custom_command",
  "dialog_kernel_description",
  "kernel_description",
  "mousejack_checkbox",
  "nav_host_fragment",
  "rtladsb_checkbox",
  "rtlamr_checkbox",
  "rtlsdr_checkbox",
  "terminal_copy_selected"
 ]
}
c = MANIFEST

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
    item_re = re.compile(r'^\s*<item\b[^>]*\bname="([^"]+)"[^>]*\btype="(\w+)"')
    item_re2 = re.compile(r'^\s*<item\b[^>]*\btype="(\w+)"[^>]*\bname="([^"]+)"')
    for line in lines:
        if skip_close:
            if skip_close in line:
                skip_close = None
            continue
        m = open_re.match(line)
        if m:
            tag, name = m.group(1), m.group(2)
        else:
            m = item_re.match(line) or item_re2.match(line)
            if m:
                name, tag = m.group(1), 'item'
            else:
                name, tag = None, None
        if name and name in names:
            removed.append(name)
            if tag == 'item':
                closing = '</item>'
            else:
                closing = f'</{tag}>'
            if closing not in line and not line.rstrip().endswith('/>'):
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
# idempotency guard: nothing may remain anywhere
for f in VALUE_FILES + ['res/values-de/strings.xml']:
    txt = open(f, encoding='utf-8').read()
    left = {n for n in targets if f'name="{n}"' in txt}
    assert not left, f"{f} still holds: {sorted(left)}"
# 2) dimens / colors / ids (idempotent on rerun: only names still present count)
def present(path, names):
    txt = open(path, encoding='utf-8').read()
    return {n for n in names if re.search(r'\bname="' + re.escape(n) + r'"', txt)}
r = prune_values('res/values/dimens.xml', set(dimens)); print(f"res/values/dimens.xml: removed {len(r)}")
assert set(r) == present('res/values/dimens.xml', dimens) or not r and not present('res/values/dimens.xml', dimens)
r = prune_values('res/values/colors.xml', set(colors)); print(f"res/values/colors.xml: removed {len(r)}")
left = present('res/values/colors.xml', colors)
assert not left, f"colors left: {sorted(left)}"
r = prune_values('res/values/ids.xml', set(ids)); print(f"res/values/ids.xml: removed {len(r)}")
left = present('res/values/ids.xml', ids)
assert not left, f"ids left: {sorted(left)}"

# 3) files
for p in FILES:
    if os.path.exists(p):
        subprocess.run(['git','rm','-q',p], check=True)
        print(f"git rm {p}")
    else:
        print(f"MISSING FILE: {p}", file=sys.stderr)

print(f"\nTOTALS: strings+arrays targets={len(targets)}, dimens={len(dimens)}, colors={len(colors)}, ids={len(ids)}, files={len(FILES)}")
