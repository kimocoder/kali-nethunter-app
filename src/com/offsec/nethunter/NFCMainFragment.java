package com.offsec.nethunter;

import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.Html;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.fragment.app.Fragment;

import com.offsec.nethunter.utils.ShellExecuter;

import java.lang.reflect.Method;

/* ========================================================= */
/* Main Fragment                                             */
/* ========================================================= */
public class NFCMainFragment extends Fragment {

    TextView status, features, limits, hardware, ext_hardware, dev;

    @Override
    public View onCreateView(LayoutInflater i, ViewGroup c, Bundle b) {
        View v = i.inflate(R.layout.nfc_main, c, false);

        status = v.findViewById(R.id.nfcStatus);
        features = v.findViewById(R.id.nfcFeatures);
        limits   = v.findViewById(R.id.nfcLimits);
        hardware = v.findViewById(R.id.nfcHardware);
        ext_hardware =  v.findViewById(R.id.nfcExtHardware);
        dev      = v.findViewById(R.id.nfcDev);

        Button extRefresh = v.findViewById(R.id.nfcExtRefresh);
        extRefresh.setOnClickListener(x -> refreshExternalHardware());

        Button refresh = v.findViewById(R.id.nfcRefresh);
        refresh.setOnClickListener(x -> refreshStatus());

        refreshStatus();
        return v;
    }

    private void refreshExternalHardware() {
        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);

        if (!cap.externalAvailable) {
            ext_hardware.setTextColor(Color.GRAY);
            ext_hardware.setText("No external NFC hardware detected");
            return;
        }

        ext_hardware.setTextColor(Color.parseColor("#2E7D32"));
        ext_hardware.setText(cap.describeExternal());
    }

    private String calculateConfidence(NfcHwSignals s) {
        if (s.sysfs != null && !s.sysfs.trim().isEmpty()) {
            return "High";
        }
        if (s.kernelDriver != null && s.kernelDriver.toLowerCase().contains("nfc")) {
            return "Medium";
        }
        if (s.halBinary != null && !s.halBinary.isEmpty()) {
            return "Low";
        }
        return "None";
    }

    private String discoverHalBinary(ShellExecuter exe) {
        String[] cmds = {
                // Standard HAL locations
                "ls /vendor/bin/hw 2>/dev/null | grep -i nfc",
                "ls /system/bin/hw 2>/dev/null | grep -i nfc",
                "ls /odm/bin/hw 2>/dev/null | grep -i nfc",

                // Flat vendor/system bins
                "ls /vendor/bin 2>/dev/null | grep -i nfc",
                "ls /system/bin 2>/dev/null | grep -i nfc",

                // Init services (most reliable)
                "getprop | grep -E 'init\\.svc.*nfc'"
        };

        for (String cmd : cmds) {
            String out = exe.RunAsRootOutput(cmd);
            if (out != null && !out.trim().isEmpty()) {
                return out.split("\n")[0].trim();
            }
        }
        return "";
    }

    private String normalizeController(NfcHwSignals s) {
        String data = (
                nullSafe(s.kernelDriver) +
                        nullSafe(s.halBinary) +
                        nullSafe(s.initServices)
        ).toLowerCase();

        if (data.contains("nxp") || data.contains("pn5") || data.contains("sn100")) {
            return "NXP NFC Controller";
        }

        if (data.contains("bcm") || data.contains("broadcom")) {
            return "Broadcom NFC Controller";
        }

        if (data.contains("st21") || data.contains("st54")) {
            return "STMicroelectronics NFC Controller";
        }

        if (data.contains("qti") || data.contains("qualcomm")) {
            return "Qualcomm NFC Interface";
        }

        return "Unknown NFC controller (OEM masked)";
    }

    private String nullSafe(String s) {
        return s == null ? "" : s;
    }

    static class NfcHwSignals {
        String sysfs;
        String kernelDriver;
        String halBinary;
        String initServices;
        String transport;
    }

    private NfcHwSignals collectNfcSignals() {
        ShellExecuter exe = new ShellExecuter();
        NfcHwSignals s = new NfcHwSignals();

        // Sysfs exposure
        s.sysfs = exe.RunAsRootOutput(
                "ls -d /sys/class/nfc 2>/dev/null || " +
                        "ls -d /sys/bus/i2c/devices/*nfc* 2>/dev/null || " +
                        "ls -d /sys/bus/spi/devices/*nfc* 2>/dev/null"
        );

        // Kernel driver (module or built-in hint)
        s.kernelDriver = exe.RunAsRootOutput(
                "grep -i nfc /proc/modules 2>/dev/null | awk '{print $1}'"
        );

        if (s.kernelDriver == null || s.kernelDriver.trim().isEmpty()) {
            s.kernelDriver = exe.RunAsRootOutput(
                    "dmesg | grep -i nfc | head -n 1"
            );
        }

        // HAL binary discovery (NO hardcoding)
        s.halBinary = discoverHalBinary(exe);

        // Init services (dynamic)
        s.initServices = exe.RunAsRootOutput(
                "getprop | grep -E '\\.svc.*nfc' | awk '{print $1}'"
        );

        // Transport
        s.transport = firstNonEmpty(
                getSystemProperty("ro.nfc.port"),
                getSystemProperty("persist.nfc.port"),
                getSystemProperty("vendor.nfc.port")
        );

        return s;
    }

    private String extractHalInterface(String bin) {
        if (bin == null || bin.trim().isEmpty()) {
            return "Unknown";
        }

        // Strip init property prefix
        if (bin.startsWith("init.svc.")) {
            bin = bin.substring("init.svc.".length());
        }

        // Remove "=running" or similar
        int eq = bin.indexOf('=');
        if (eq != -1) {
            bin = bin.substring(0, eq);
        }

        // Remove -service suffix
        if (bin.endsWith("-service")) {
            bin = bin.substring(0, bin.length() - "-service".length());
        }

        return bin.trim();
    }

    static class NfcHwSummary {
        String controller;
        String hal;
        String transport;
        String kernelAccess;
        String confidence;
    }

    private NfcHwSummary analyzeNfcHardware(NfcHwSignals s) {
        NfcHwSummary hw = new NfcHwSummary();

        // Controller
        hw.controller = normalizeController(s);
        if (hw.controller == null) {
            hw.controller = "Unknown NFC controller (OEM masked)";
        }

        // HAL
        hw.hal = extractHalInterface(s.halBinary);

        // Transport
        hw.transport = (s.transport == null || s.transport.isEmpty())
                ? "Unknown"
                : s.transport;

        // Kernel exposure
        hw.kernelAccess = (s.sysfs != null && !s.sysfs.trim().isEmpty())
                ? "Exposed"
                : "Restricted (OEM masked)";

        // Confidence
        hw.confidence = calculateConfidence(s);

        return hw;
    }

    private String renderChipsetInfo(NfcCapabilityEngine.Capability cap) {
        if (!cap.internalAvailable) {
            return "Android Adapter : Not present\n" +
                    "Adapter State   : External-only mode\n\n" +
                    "Onboard NFC is not exposed through the Android NFC stack on this device.\n";
        }

        NfcHwSignals signals = collectNfcSignals();
        NfcHwSummary hw = analyzeNfcHardware(signals);

        StringBuilder sb = new StringBuilder();

        sb.append("Android Adapter : Present\n");
        sb.append("Adapter State   : ").append(cap.internalEnabled ? "Enabled" : "Disabled").append("\n");
        sb.append("Controller      : ").append(hw.controller).append("\n");
        sb.append("HAL Interface   : ").append(hw.hal).append("\n");
        sb.append("Transport       : ").append(hw.transport).append("\n");
        sb.append("Kernel Access   : ").append(hw.kernelAccess).append("\n");
        sb.append("Detection Level : ").append(hw.confidence).append(" confidence\n\n");

        sb.append("ℹ Vendor, model or RF capabilities may be masked by OEM firmware.\n");

        return sb.toString();
    }

    private void setStatus(String symbol, int symbolColor, String text) {
        SpannableString ss = new SpannableString(symbol + " " + text);
        // Color ONLY the symbol
        ss.setSpan(
                new ForegroundColorSpan(symbolColor),
                0,
                symbol.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        );
        status.setText(ss);
    }

    private void refreshStatus() {
        if (!isAdded()) return;

        NfcCapabilityEngine.Capability cap =
                NfcCapabilityEngine.get(requireContext(), true);

        if (cap.internalAvailable && cap.internalEnabled && cap.externalAvailable) {
            setStatus("OK", Color.parseColor("#2E7D32"), "Onboard NFC enabled + external adapter detected");
        } else if (cap.internalAvailable && cap.internalEnabled) {
            setStatus("OK", Color.parseColor("#2E7D32"), "Onboard NFC enabled");
        } else if (cap.internalAvailable) {
            setStatus("!", Color.parseColor("#FFA000"), "Onboard NFC disabled");
        } else if (cap.externalAvailable) {
            setStatus("OK", Color.parseColor("#2E7D32"), "External NFC adapter detected");
        } else {
            setStatus("X", Color.RED, "No NFC hardware detected");
        }

        features.setText(
                "- Onboard tag discovery, NDEF read/write, and Android tag-tech enumeration\n" +
                        "- MIFARE Classic sector/block editor for Android-supported tags\n" +
                        "- External reader discovery through USB, sysfs, and Kali tooling\n" +
                        "- libnfc/mfoc workflows for PN532, ACR122U, and compatible readers\n" +
                        "- Proxmark3 command routing for full external attack workflows\n" +
                        "- Tag metadata export to nh_files/NFC"
        );

        if (cap.externalAvailable) {
            limits.setText(
                    "- Onboard NFC uses Android's public tag APIs.\n" +
                            "- External reader actions run inside the Kali chroot.\n" +
                            "- UID spoofing and raw RF replay require Proxmark3 support.\n" +
                            "- PN532/ACR122U/libnfc readers support scan and dump workflows."
            );
        } else {
            limits.setText(
                    "- UID spoofing is not available with onboard NFC.\n" +
                            "- Raw RF replay is not available with onboard NFC.\n" +
                            "- Relay/MITM workflows require external readers.\n\n" +
                            "Connect a Proxmark3, PN532, ACR122U, or libnfc-compatible reader for external mode."
            );
        }

        hardware.setText(renderChipsetInfo(cap));

        hardware.append("\n\nInterface Mode : " + cap.interfaceType);
        hardware.append("\nExternal       : " + cap.adapterLabel());
        hardware.append("\nCapability     : " + cap.level);

        if (cap.externalAvailable) {
            ext_hardware.setTextColor(Color.parseColor("#2E7D32"));
            ext_hardware.setText(cap.describeExternal());
        } else {
            ext_hardware.setTextColor(Color.GRAY);
            ext_hardware.setText("No external NFC hardware detected");
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            dev.setText(
                    Html.fromHtml(
                            "Developed By: <a href=\"https://iamcod3x.dev/\">IamCOD3X</a><br/><br/>" +
                                    "“Tools don’t break systems — people do.”",
                            Html.FROM_HTML_MODE_LEGACY
                    )
            );
        }
        dev.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        dev.setLinkTextColor(Color.RED);
    }

    static String getSystemProperty(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            Method get = sp.getMethod("get", String.class);
            return (String) get.invoke(null, key);
        } catch (Exception e) {
            return "";
        }
    }

    static String firstNonEmpty(String... values) {
        for (String v : values) {
            if (v != null && !v.isEmpty()) return v;
        }
        return "Unknown";
    }
}
