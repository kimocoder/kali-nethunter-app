package com.offsec.nethunter;

import android.content.Context;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.nfc.NfcAdapter;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.utils.ShellExecuter;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/* ========================================================= */
/* SMART NFC CAPABILITY ENGINE                               */
/* ========================================================= */
class NfcCapabilityEngine {

    enum InterfaceType {
        NONE,
        INTERNAL,
        EXTERNAL_USB,
        INTERNAL_AND_EXTERNAL
    }

    enum ExternalAdapter {
        NONE,
        PROXMARK3,
        PN532,
        ACR122U,
        LIBNFC,
        UNKNOWN_SERIAL
    }

    enum CapabilityLevel {
        NONE,              // No NFC
        INTERNAL_LIMITED,  // Phone NFC only
        EXTERNAL_READER,   // PN532 / ACR122U / libnfc readers
        EXTERNAL_FULL,     // Proxmark-class tools
        MIXED              // Internal NFC plus external reader
    }

    static class Capability {
        InterfaceType interfaceType = InterfaceType.NONE;
        ExternalAdapter adapter = ExternalAdapter.NONE;
        CapabilityLevel level = CapabilityLevel.NONE;
        boolean internalAvailable;
        boolean internalEnabled;
        boolean externalAvailable;
        boolean libnfcInstalled;
        boolean mfocInstalled;
        boolean proxmarkInstalled;
        String externalDevicePath = "";
        String serialDevices = "";
        String usbDevices = "";
        String externalProduct = "";

        boolean canUseInternalTags() { return internalAvailable && internalEnabled; }
        boolean canUseExternalTools() { return externalAvailable; }
        boolean canSpoofUID() { return adapter == ExternalAdapter.PROXMARK3 && proxmarkInstalled; }
        boolean canReplayRF() { return adapter == ExternalAdapter.PROXMARK3 && proxmarkInstalled; }
        boolean canRelay()    { return externalAvailable; }
        boolean canBlockEdit(){ return internalAvailable || (externalAvailable && mfocInstalled); }

        String adapterLabel(Context ctx) {
            switch (adapter) {
                case PROXMARK3:
                    return ctx.getString(R.string.nh_host_nfc_adapter_proxmark3);
                case PN532:
                    return ctx.getString(R.string.nh_host_nfc_adapter_pn532);
                case ACR122U:
                    return ctx.getString(R.string.nh_host_nfc_adapter_acr122u);
                case LIBNFC:
                    return ctx.getString(R.string.nh_host_nfc_adapter_libnfc);
                case UNKNOWN_SERIAL:
                    return ctx.getString(R.string.nh_host_nfc_adapter_unknown_serial);
                default:
                    return ctx.getString(R.string.nh_host_nfc_adapter_none);
            }
        }

        String proxmarkDeviceArg() {
            return externalDevicePath.startsWith("/dev/") ? " " + externalDevicePath : "";
        }

        String describeExternal(Context ctx) {
            if (!externalAvailable) {
                return ctx.getString(R.string.nh_host_nfc_ext_none);
            }

            StringBuilder sb = new StringBuilder();
            sb.append(ctx.getString(R.string.nh_host_nfc_ext_label_adapter)).append(adapterLabel(ctx)).append("\n");
            if (!externalProduct.isEmpty()) {
                sb.append(ctx.getString(R.string.nh_host_nfc_ext_label_usb_device)).append(externalProduct).append("\n");
            }
            if (!externalDevicePath.isEmpty()) {
                sb.append(ctx.getString(R.string.nh_host_nfc_ext_label_device_path)).append(externalDevicePath).append("\n");
            }
            if (!usbDevices.isEmpty()) {
                sb.append("\n").append(ctx.getString(R.string.nh_host_nfc_ext_usb_inventory)).append("\n").append(usbDevices.trim()).append("\n");
            }
            if (!serialDevices.isEmpty()) {
                sb.append("\n").append(ctx.getString(R.string.nh_host_nfc_ext_serial_nodes)).append("\n").append(serialDevices.trim()).append("\n");
            }
            sb.append("\n").append(ctx.getString(R.string.nh_host_nfc_ext_label_kali_tools));
            List<String> tools = new ArrayList<>();
            if (libnfcInstalled) tools.add("nfc-list");
            if (mfocInstalled) tools.add("mfoc");
            if (proxmarkInstalled) tools.add("proxmark3");
            sb.append(tools.isEmpty() ? ctx.getString(R.string.nh_host_nfc_ext_tools_not_installed) : joinLines(tools, ", "));
            return sb.toString();
        }
    }

    private static Capability cached;

    /* Every fresh detection lands here, so a probe forced by one tab updates
       the others that are already showing. */
    private static final MutableLiveData<Capability> UPDATES = new MutableLiveData<>();

    static LiveData<Capability> updates() {
        return UPDATES;
    }

    static synchronized boolean hasCached() {
        return cached != null;
    }

    static synchronized Capability get(Context ctx) {
        return get(ctx, false);
    }

    static synchronized Capability get(Context ctx, boolean forceRefresh) {
        if (!forceRefresh && cached != null) return cached;
        cached = detect(ctx.getApplicationContext());
        UPDATES.postValue(cached);
        return cached;
    }

    static synchronized void invalidate() {
        cached = null;
    }

    private static Capability detect(Context ctx) {
        Capability cap = new Capability();
        NfcAdapter internal = NfcAdapter.getDefaultAdapter(ctx);
        cap.internalAvailable = internal != null;
        cap.internalEnabled = internal != null && internal.isEnabled();

        detectUsbManager(ctx, cap);

        ShellExecuter exe = new ShellExecuter();
        detectRootUsb(exe, cap);
        detectTooling(exe, cap);

        if (cap.externalAvailable && cap.internalAvailable) {
            cap.interfaceType = InterfaceType.INTERNAL_AND_EXTERNAL;
            cap.level = CapabilityLevel.MIXED;
        } else if (cap.externalAvailable) {
            cap.interfaceType = InterfaceType.EXTERNAL_USB;
            cap.level = cap.adapter == ExternalAdapter.PROXMARK3
                    ? CapabilityLevel.EXTERNAL_FULL
                    : CapabilityLevel.EXTERNAL_READER;
        } else if (cap.internalAvailable) {
            cap.interfaceType = InterfaceType.INTERNAL;
            cap.level = CapabilityLevel.INTERNAL_LIMITED;
        }

        return cap;
    }

    private static void detectUsbManager(Context ctx, Capability cap) {
        UsbManager manager = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        if (manager == null) return;

        StringBuilder devices = new StringBuilder();
        for (Map.Entry<String, UsbDevice> entry : manager.getDeviceList().entrySet()) {
            UsbDevice device = entry.getValue();
            String line = String.format(
                    Locale.US,
                    "%04x:%04x %s %s",
                    device.getVendorId(),
                    device.getProductId(),
                    nullSafe(device.getManufacturerName()),
                    nullSafe(device.getProductName())
            ).trim();
            devices.append(line).append("\n");
        }
        cap.usbDevices = appendLines(cap.usbDevices, devices.toString());
        classifyExternal(cap, cap.usbDevices);
    }

    private static void detectRootUsb(ShellExecuter exe, Capability cap) {
        String serial = safeRoot(exe,
                "for d in /dev/ttyACM* /dev/ttyUSB*; do [ -e \"$d\" ] && echo \"$d\"; done"
        );
        cap.serialDevices = appendLines(cap.serialDevices, serial);
        cap.externalDevicePath = firstNonEmpty(cap.externalDevicePath, firstLine(serial));

        String usb = safeRoot(exe,
                "for d in /sys/bus/usb/devices/*; do " +
                        "[ -r \"$d/idVendor\" ] || continue; " +
                        "vid=$(cat \"$d/idVendor\" 2>/dev/null); " +
                        "pid=$(cat \"$d/idProduct\" 2>/dev/null); " +
                        "manufacturer=$(cat \"$d/manufacturer\" 2>/dev/null); " +
                        "product=$(cat \"$d/product\" 2>/dev/null); " +
                        "echo \"$vid:$pid $manufacturer $product\"; " +
                        "done"
        );
        cap.usbDevices = appendLines(cap.usbDevices, usb);

        classifyExternal(cap, cap.serialDevices + "\n" + cap.usbDevices);

        if (!cap.serialDevices.trim().isEmpty() && cap.adapter == ExternalAdapter.NONE) {
            cap.adapter = ExternalAdapter.UNKNOWN_SERIAL;
            cap.externalAvailable = true;
        }
    }

    private static void detectTooling(ShellExecuter exe, Capability cap) {
        String tools = safeChroot(exe,
                "for t in nfc-list mfoc proxmark3; do command -v $t >/dev/null 2>&1 && echo $t; done"
        );
        cap.libnfcInstalled = hasLine(tools, "nfc-list");
        cap.mfocInstalled = hasLine(tools, "mfoc");
        cap.proxmarkInstalled = hasLine(tools, "proxmark3");
    }

    private static void classifyExternal(Capability cap, String raw) {
        String data = lower(raw);
        if (data.isEmpty()) return;

        if (containsAny(data, "proxmark", "9ac4:4b8f")) {
            cap.adapter = ExternalAdapter.PROXMARK3;
        } else if (containsAny(data, "acr122", "acr 122", "072f:2200", "advanced card", "acs")) {
            cap.adapter = ExternalAdapter.ACR122U;
        } else if (containsAny(data, "pn532", "pn533", "pn531", "pn53")) {
            cap.adapter = ExternalAdapter.PN532;
        } else if (containsAny(data, "nfc", "contactless", "smart card", "ccid")) {
            cap.adapter = ExternalAdapter.LIBNFC;
        } else if (containsAny(data, "ttyacm", "ttyusb")) {
            cap.adapter = ExternalAdapter.UNKNOWN_SERIAL;
        } else {
            return;
        }

        cap.externalAvailable = cap.adapter != ExternalAdapter.NONE;
        cap.externalProduct = firstNonEmpty(cap.externalProduct, firstDescriptiveLine(raw));
    }

    private static boolean containsAny(String value, String... needles) {
        for (String needle : needles) {
            if (value.contains(needle)) return true;
        }
        return false;
    }

    private static String safeRoot(ShellExecuter exe, String command) {
        try {
            String out = exe.RunAsRootOutput(command);
            return out == null ? "" : out.trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String safeChroot(ShellExecuter exe, String command) {
        try {
            String out = exe.RunAsChrootOutput(command);
            return out == null ? "" : out.trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean hasLine(String lines, String wanted) {
        for (String line : nullSafe(lines).split("\n")) {
            if (line.trim().equals(wanted)) return true;
        }
        return false;
    }

    private static String firstLine(String value) {
        for (String line : nullSafe(value).split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    private static String firstDescriptiveLine(String value) {
        for (String line : nullSafe(value).split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("/dev/")) return trimmed;
        }
        return "";
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            String trimmed = nullSafe(value).trim();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    private static String appendLines(String first, String second) {
        first = nullSafe(first).trim();
        second = nullSafe(second).trim();
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        return first + "\n" + second;
    }

    private static String joinLines(List<String> values, String separator) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) sb.append(separator);
            sb.append(value);
        }
        return sb.toString();
    }

    private static String lower(String value) {
        return nullSafe(value).toLowerCase(Locale.US);
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }
}
