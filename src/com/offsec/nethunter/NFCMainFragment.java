package com.offsec.nethunter;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.NfcMainBinding;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/* ========================================================= */
/* Main Fragment                                             */
/* ========================================================= */
public class NFCMainFragment extends Fragment {

    /** Root probes run here; RootCommand still supervises each process. */
    private static final ExecutorService PROBE = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "nfc-main-probe");
        thread.setDaemon(true);
        return thread;
    });

    /** Per-command deadline for the chipset signal probes. */
    private static final int PROBE_TIMEOUT_SECONDS = 20;

    private NfcMainBinding binding;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean probing;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = NfcMainBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.nfcRefresh.setOnClickListener(x -> refresh(true));
        binding.nfcInstallTools.setOnClickListener(x -> showInstallToolsDialog());
        binding.nfcModuleInfo.setOnClickListener(x -> showInfoDialog());
        renderCredit();

        // Re-probe on every view so a reader plugged in since last time shows up
        // (Read/Write follows via NfcCapabilityEngine.updates()). A probe still
        // running from a previous view will render into this one instead.
        if (probing) {
            showChecking();
        } else {
            // With no cache yet a plain get() already probes, and it reuses a
            // probe another tab might be finishing instead of running a second.
            refresh(NfcCapabilityEngine.hasCached());
        }
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    /* ================= Capability refresh (off the main thread) ================= */

    private void refresh(boolean force) {
        if (binding == null || probing) return;
        probing = true;

        RootCommand.init(requireContext());
        Context appContext = requireContext().getApplicationContext();
        showChecking();

        PROBE.execute(() -> {
            NfcCapabilityEngine.Capability cap = null;
            NfcHwSummary hw = null;
            try {
                cap = NfcCapabilityEngine.get(appContext, force);
                // Chipset signals only make sense with an onboard adapter.
                if (cap.internalAvailable) hw = analyzeNfcHardware(collectNfcSignals());
            } catch (Exception ignored) {
                // Fragment detached mid-probe (getString) or detection failed.
            }
            final NfcCapabilityEngine.Capability result = cap;
            final NfcHwSummary summary = hw;
            // Clear the flag whether or not a view is left to render into; a
            // stuck flag would make every later refresh() a no-op.
            mainHandler.post(() -> {
                probing = false;
                if (binding == null) return;
                binding.nfcRefresh.setEnabled(true);
                if (result != null && (summary != null || !result.internalAvailable)) {
                    renderCapability(result, summary);
                } else {
                    // Don't leave "Checking…" up; Refresh is live again to retry.
                    binding.nfcHardware.setText(R.string.nh_ui_error_title);
                    binding.nfcExtHardware.setText(R.string.nh_ui_error_title);
                }
            });
        });
    }

    private void showChecking() {
        binding.nfcRefresh.setEnabled(false);
        binding.nfcRowOnboard.setStatus(TechStatus.UNKNOWN);
        binding.nfcRowExternal.setStatus(TechStatus.UNKNOWN);
        binding.nfcRowLibnfc.setStatus(TechStatus.UNKNOWN);
        binding.nfcRowMfoc.setStatus(TechStatus.UNKNOWN);
        binding.nfcRowProxmark.setStatus(TechStatus.UNKNOWN);
        binding.nfcHardware.setText(R.string.nh_nfc_checking);
        binding.nfcExtHardware.setText(R.string.nh_nfc_checking);
    }

    private void renderCapability(NfcCapabilityEngine.Capability cap, NfcHwSummary hw) {
        if (binding == null) return;

        if (cap.internalAvailable && cap.internalEnabled) {
            binding.nfcRowOnboard.setStatus(TechStatus.ON);
        } else if (cap.internalAvailable) {
            binding.nfcRowOnboard.setStatus(TechStatus.OFF);
        } else {
            binding.nfcRowOnboard.setStatus(TechStatus.OFF, getString(R.string.nh_nfc_word_absent));
        }
        if (cap.externalAvailable) {
            binding.nfcRowExternal.setStatus(TechStatus.ON, cap.adapterLabel(requireContext()));
        } else {
            binding.nfcRowExternal.setStatus(TechStatus.OFF);
        }
        binding.nfcRowLibnfc.setStatus(cap.libnfcInstalled ? TechStatus.ON : TechStatus.OFF);
        binding.nfcRowMfoc.setStatus(cap.mfocInstalled ? TechStatus.ON : TechStatus.OFF);
        binding.nfcRowProxmark.setStatus(cap.proxmarkInstalled ? TechStatus.ON : TechStatus.OFF);

        binding.nfcHardware.setText(renderChipsetInfo(cap, hw));
        binding.nfcExtHardware.setText(cap.externalAvailable
                ? cap.describeExternal(requireContext())
                : getString(R.string.nh_nfc_ext_none));

        binding.nfcFeatures.setText(R.string.nh_nfc_features);
        binding.nfcLimits.setText(cap.externalAvailable
                ? R.string.nh_nfc_limits_external
                : R.string.nh_nfc_limits_internal);
    }

    /* ================= Hardware signals (RootCommand, worker thread) ================= */

    /** One root read via RootCommand; stdout only, empty on any failure. */
    private String rootOutput(String command) {
        try {
            CommandResult result = RootCommand.runSync(PROBE_TIMEOUT_SECONDS, command);
            return result.stdout == null ? "" : result.stdout;
        } catch (Exception e) {
            return "";
        }
    }

    private String calculateConfidence(NfcHwSignals s) {
        if (s.sysfs != null && !s.sysfs.trim().isEmpty()) {
            return getString(R.string.nh_nfc_conf_high);
        }
        if (s.kernelDriver != null && s.kernelDriver.toLowerCase().contains("nfc")) {
            return getString(R.string.nh_nfc_conf_medium);
        }
        if (s.halBinary != null && !s.halBinary.isEmpty()) {
            return getString(R.string.nh_nfc_conf_low);
        }
        return getString(R.string.nh_nfc_conf_none);
    }

    private String discoverHalBinary() {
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
            String out = rootOutput(cmd);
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
        NfcHwSignals s = new NfcHwSignals();

        // Sysfs exposure
        s.sysfs = rootOutput(
                "ls -d /sys/class/nfc 2>/dev/null || " +
                        "ls -d /sys/bus/i2c/devices/*nfc* 2>/dev/null || " +
                        "ls -d /sys/bus/spi/devices/*nfc* 2>/dev/null"
        );

        // Kernel driver (module or built-in hint)
        s.kernelDriver = rootOutput(
                "grep -i nfc /proc/modules 2>/dev/null | awk '{print $1}'"
        );

        if (s.kernelDriver == null || s.kernelDriver.trim().isEmpty()) {
            s.kernelDriver = rootOutput(
                    "dmesg | grep -i nfc | head -n 1"
            );
        }

        // HAL binary discovery (NO hardcoding)
        s.halBinary = discoverHalBinary();

        // Init services (dynamic)
        s.initServices = rootOutput(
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
                ? getString(R.string.nh_nfc_hw_kernel_exposed)
                : getString(R.string.nh_nfc_hw_kernel_restricted);

        // Confidence
        hw.confidence = calculateConfidence(s);

        return hw;
    }

    /** One aligned readout row: "Label          : value". */
    private String row(String label, String value) {
        return String.format(Locale.US, "%-16s : %s%n", label, value);
    }

    private String renderChipsetInfo(NfcCapabilityEngine.Capability cap, NfcHwSummary hw) {
        StringBuilder sb = new StringBuilder();

        if (!cap.internalAvailable) {
            sb.append(row(getString(R.string.nh_nfc_hw_label_adapter), getString(R.string.nh_nfc_hw_not_present)));
            sb.append(row(getString(R.string.nh_nfc_hw_label_state), getString(R.string.nh_nfc_hw_external_only)));
            sb.append("\n").append(getString(R.string.nh_nfc_hw_not_present_msg)).append("\n");
        } else {
            sb.append(row(getString(R.string.nh_nfc_hw_label_adapter), getString(R.string.nh_nfc_hw_present)));
            sb.append(row(getString(R.string.nh_nfc_hw_label_state), getString(cap.internalEnabled
                    ? R.string.nh_nfc_hw_enabled
                    : R.string.nh_nfc_hw_disabled)));
            sb.append(row(getString(R.string.nh_nfc_hw_label_controller), hw.controller));
            sb.append(row(getString(R.string.nh_nfc_hw_label_hal), hw.hal));
            sb.append(row(getString(R.string.nh_nfc_hw_label_transport), hw.transport));
            sb.append(row(getString(R.string.nh_nfc_hw_label_kernel), hw.kernelAccess));
            sb.append(row(getString(R.string.nh_nfc_hw_label_confidence),
                    getString(R.string.nh_nfc_hw_confidence_fmt, hw.confidence)));
            sb.append("\n").append(getString(R.string.nh_nfc_hw_oem_masked)).append("\n");
        }

        sb.append("\n");
        sb.append(row(getString(R.string.nh_nfc_hw_label_mode), String.valueOf(cap.interfaceType)));
        sb.append(row(getString(R.string.nh_nfc_hw_label_ext), cap.adapterLabel(requireContext())));
        sb.append(row(getString(R.string.nh_nfc_hw_label_capability), String.valueOf(cap.level)));

        return sb.toString();
    }

    /* ================= Module actions ================= */

    private void showInstallToolsDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfc_install_title)
                .setMessage(R.string.nh_nfc_install_message)
                .setPositiveButton(R.string.nh_nfc_install_action, (d, w) ->
                        startActivity(
                                Bridge.createExecuteIntent(
                                        "/data/data/com.offsec.nhterm/files/usr/bin/kali",
                                        "apt update && apt install libnfc-bin mfoc mfcuk libfreefare-bin pcscd pcsc-tools proxmark3 -y"
                                )
                        )
                )
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showInfoDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.nh_nfc_info_title)
                .setMessage(R.string.nh_nfc_info_message)
                .setPositiveButton(R.string.nh_nfc_ok, null)
                .show();
    }

    private void renderCredit() {
        if (binding == null) return;
        binding.nfcDev.setText(fromHtml(getString(R.string.nh_nfc_dev_credit)));
        binding.nfcDev.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        binding.nfcDev.setLinkTextColor(
                ContextCompat.getColor(requireContext(), R.color.system_accent));
    }

    @SuppressWarnings("deprecation")
    private static CharSequence fromHtml(String text) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            return Html.fromHtml(text, Html.FROM_HTML_MODE_LEGACY);
        }
        return Html.fromHtml(text);
    }

    /* ================= System properties (reflection, no root) ================= */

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
