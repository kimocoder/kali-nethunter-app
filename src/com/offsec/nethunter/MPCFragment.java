package com.offsec.nethunter;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.offsec.nethunter.bridge.Bridge;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.PayloadMakerBinding;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.regex.Pattern;

public class MPCFragment extends Fragment {

    private static final String ARG_SECTION_NUMBER = "section_number";

    // msfpc destinations, chroot-side; /sdcard is the Android bind mount.
    private static final String DIR_SDCARD = "/sdcard";
    private static final String DIR_HTTP = "/var/www/html";
    private static final int PROBE_SECONDS = 20;

    private static final Pattern IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");
    private static final Pattern PORT = Pattern.compile("^\\d{1,5}$");

    // Selection state as msfpc tokens; defaults mirror the first entry of each
    // picker's array (which are msfpc's own defaults).
    private String typeVar = "asp";
    private String payloadVar = "msf";
    private String callbackVar = "reverse";
    private String stagerVar = "staged";
    private String callbackTypeVar = "tcp";

    @Nullable
    private PayloadMakerBinding binding;
    @Nullable
    private CommandConsoleBuffer console;
    @Nullable
    private ConnectivityManager connectivityManager;
    @Nullable
    private ConnectivityManager.NetworkCallback ipCallback;
    @Nullable
    private String lastAutofilledIp;
    private int probeSeq;

    public MPCFragment() {
        // Required empty public constructor
    }

    public static MPCFragment newInstance(int sectionNumber) {
        MPCFragment fragment = new MPCFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        binding = PayloadMakerBinding.inflate(inflater, container, false);
        RootCommand.init(requireContext());   // idempotent; the probe needs it

        console = new CommandConsoleBuffer();
        binding.mpcConsole.attachTo(console);

        bindPicker(binding.mpcTypeSpinner, R.array.mpc_type_array);
        binding.mpcTypeSpinner.setOnItemClickListener((parent, view, position, id) -> {
            typeVar = typeToken(String.valueOf(parent.getItemAtPosition(position)));
            refreshStatus();
        });

        bindPicker(binding.mpcPayloadSpinner, R.array.mpc_payload_array);
        binding.mpcPayloadSpinner.setOnItemClickListener((parent, view, position, id) -> {
            payloadVar = payloadToken(String.valueOf(parent.getItemAtPosition(position)));
            refreshStatus();
        });

        bindPicker(binding.mpcCallbackSpinner, R.array.mpc_callback_array);
        binding.mpcCallbackSpinner.setOnItemClickListener((parent, view, position, id) -> {
            callbackVar = callbackToken(String.valueOf(parent.getItemAtPosition(position)));
            refreshStatus();
        });

        bindPicker(binding.mpcStageSpinner, R.array.mpc_stage_array);
        binding.mpcStageSpinner.setOnItemClickListener((parent, view, position, id) -> {
            stagerVar = stagerToken(String.valueOf(parent.getItemAtPosition(position)));
            refreshStatus();
        });

        bindPicker(binding.mpcCallbacktypeSpinner, R.array.mpc_callbacktype_array);
        binding.mpcCallbacktypeSpinner.setOnItemClickListener((parent, view, position, id) -> {
            callbackTypeVar = methodToken(String.valueOf(parent.getItemAtPosition(position)));
            refreshStatus();
        });

        binding.mpcPort.setText(R.string.mpc_port_default);
        registerIpAutofill();

        binding.mpcRunbar.setOnRunListener(() -> generate(DIR_SDCARD));
        binding.mpcRunbar.setSecondaryListener(() -> generate(DIR_HTTP));
        binding.mpcCopyPath.setOnClickListener(v -> copyPayloadPath());

        return binding.getRoot();
    }

    @Override
    public void onResume() {
        super.onResume();
        // Covers the first show and every return from the terminal the
        // generation ran in; the probe is what makes "generated" real.
        refreshStatus();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (connectivityManager != null && ipCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(ipCallback);
            } catch (RuntimeException ignored) {
                // The callback was already gone; nothing to clean up.
            }
        }
        ipCallback = null;
        connectivityManager = null;
        console = null;
        binding = null;   // listeners and the network callback capture views, not us
    }

    ////
    // Pickers
    ////

    private void bindPicker(MaterialAutoCompleteTextView picker, int optionsRes) {
        String[] options = getResources().getStringArray(optionsRes);
        picker.setAdapter(new ArrayAdapter<>(requireContext(), R.layout.payload_maker_item, options));
        picker.setText(options[0], false);
    }

    private static String typeToken(String label) {
        switch (label) {
            case "ASPX": return "aspx";
            case "Bash [.sh]": return "bash";
            case "Java [.jsp]": return "java";
            case "Linux [.elf]": return "linux";
            case "OSX [.macho]": return "osx";
            case "Perl [.pl]": return "perl";
            case "PHP": return "php";
            case "Powershell [.ps1]": return "powershell";
            case "Python [.py]": return "python";
            case "Tomcat [.war]": return "tomcat";
            case "Windows [.exe/.dll]": return "windows";
            case "Android [.apk]": return "apk";
            default: return "asp";   // "ASP"
        }
    }

    private static String payloadToken(String label) {
        return "CMD".equals(label) ? "cmd" : "msf";
    }

    private static String callbackToken(String label) {
        return "Bind".equals(label) ? "bind" : "reverse";
    }

    private static String stagerToken(String label) {
        return "Stageless".equals(label) ? "stageless" : "staged";
    }

    private static String methodToken(String label) {
        switch (label) {
            case "HTTP": return "http";
            case "HTTPS": return "https";
            case "Find port": return "find_port";
            default: return "tcp";
        }
    }

    ////
    // Status: probed, never assumed
    ////

    /**
     * msfpc's output file is deterministic (v1.4.5):
     * PLATFORM-SHELL-STAGE-DIRECTION-METHOD-PORT.EXT in its working directory.
     * Some types resolve to a different platform name, and find_port becomes
     * allports for the windows-family formats.
     */
    static String msfpcFileName(String type, String payload, String stage, String direction,
                                String method, String port) {
        final String platform;
        final String extension;
        final boolean allports;
        switch (type) {
            case "apk":        platform = "android"; extension = "apk";   allports = true;  break;
            case "asp":        platform = "windows"; extension = "asp";   allports = true;  break;
            case "aspx":       platform = "windows"; extension = "aspx";  allports = true;  break;
            case "bash":       platform = "bash";    extension = "sh";    allports = false; break;
            case "java":       platform = "java";    extension = "jsp";   allports = false; break;
            case "linux":      platform = "linux";   extension = "elf";   allports = false; break;
            case "osx":        platform = "osx";     extension = "macho"; allports = false; break;
            case "perl":       platform = "linux";   extension = "pl";    allports = false; break;
            case "php":        platform = "php";     extension = "php";   allports = false; break;
            case "powershell": platform = "windows"; extension = "ps1";   allports = true;  break;
            case "python":     platform = "python";  extension = "py";    allports = false; break;
            case "tomcat":     platform = "tomcat";  extension = "war";   allports = false; break;
            default:           platform = "windows"; extension = "exe";   allports = true;  break;
        }
        String shell = "cmd".equals(payload) ? "shell" : "meterpreter";
        String transport = "find_port".equals(method) && allports ? "allports" : method;
        return platform + "-" + shell + "-" + stage + "-" + direction + "-" + transport
                + "-" + port + "." + extension;
    }

    private String expectedFileName() {
        PayloadMakerBinding b = binding;
        String port = b != null ? portText() : "";
        return msfpcFileName(typeVar, payloadVar, stagerVar, callbackVar, callbackTypeVar, port);
    }

    /** Probes the chroot for msfpc and the payload file these options produce. */
    private void refreshStatus() {
        PayloadMakerBinding b = binding;
        CommandConsoleBuffer buffer = console;
        if (b == null || buffer == null) return;

        String file = expectedFileName();
        b.mpcRunbar.setBusy(true);
        b.mpcStatusTool.setStatus(TechStatus.UNKNOWN);
        b.mpcStatusPayload.setStatus(TechStatus.UNKNOWN);
        log(getString(R.string.nh_mpc_expected, DIR_SDCARD + "/" + file));

        String script = "echo msfpc: $(command -v msfpc 2>/dev/null || echo missing);"
                + " for f in '" + DIR_SDCARD + "/" + file + "' '" + DIR_HTTP + "/" + file + "'; do"
                + " if [ -s \"$f\" ]; then echo payload: present $f; ls -l \"$f\";"
                + " else echo payload: absent $f; fi; done";
        final int seq = ++probeSeq;
        RootCommand.runChroot(PROBE_SECONDS, buffer, script)
                .observe(getViewLifecycleOwner(), state -> {
                    if (seq == probeSeq) renderProbe(state);
                });
    }

    private void renderProbe(CommandState state) {
        PayloadMakerBinding b = binding;
        if (b == null || state.isRunning()) return;
        b.mpcRunbar.setBusy(false);

        CommandResult result = state.result();
        if (!(state instanceof CommandState.Succeeded) || result == null) {
            b.mpcStatusTool.setStatus(TechStatus.ERROR);
            b.mpcStatusPayload.setStatus(TechStatus.ERROR);
            b.mpcRunbar.setStatus(TechStatus.ERROR);
            b.mpcStatusPath.setText(R.string.nh_mpc_path_none);
            b.mpcCopyPath.setVisibility(View.GONE);
            if (result != null) log(result.describeFailure());
            return;
        }

        boolean toolFound = false;
        String presentPath = null;
        for (String line : result.stdout.split("\n")) {
            line = line.trim();
            if (line.startsWith("msfpc:")) {
                String where = line.substring("msfpc:".length()).trim();
                toolFound = !where.isEmpty() && !"missing".equals(where);
            } else if (line.startsWith("payload: present ") && presentPath == null) {
                presentPath = line.substring("payload: present ".length()).trim();
            }
        }

        b.mpcStatusTool.setStatus(toolFound ? TechStatus.ON : TechStatus.OFF);
        if (!toolFound) log(getString(R.string.nh_mpc_tool_missing));
        if (presentPath != null) {
            b.mpcStatusPayload.setStatus(TechStatus.ON, getString(R.string.nh_mpc_status_present));
            b.mpcRunbar.setStatus(TechStatus.ON);
            b.mpcStatusPath.setText(presentPath);
            b.mpcCopyPath.setVisibility(View.VISIBLE);
        } else {
            b.mpcStatusPayload.setStatus(TechStatus.OFF, getString(R.string.nh_mpc_status_absent));
            b.mpcRunbar.setStatus(TechStatus.OFF);
            b.mpcStatusPath.setText(R.string.nh_mpc_path_none);
            b.mpcCopyPath.setVisibility(View.GONE);
        }
    }

    private void copyPayloadPath() {
        PayloadMakerBinding b = binding;
        if (b == null) return;
        String path = b.mpcStatusPath.getText().toString();
        ClipboardManager clipboard =
                (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText(
                    getString(R.string.nh_mpc_status_payload), path));
        }
        log(getString(R.string.nh_mpc_path_copied));
    }

    ////
    // Generation
    ////

    private void generate(String destination) {
        PayloadMakerBinding b = binding;
        if (b == null || !validateForm()) return;
        String cmd = "cd " + destination + "; msfpc " + typeVar + " " + ipText() + " " + portText()
                + " " + payloadVar + " " + callbackVar + " " + stagerVar + " " + callbackTypeVar;
        log(getString(R.string.nh_mpc_expected, destination + "/" + expectedFileName()));
        if (useInAppTerminal()) {
            run_cmd_inapp(cmd);
            log(getString(R.string.nh_mpc_handed_inapp));
        } else {
            run_cmd(cmd);
            log(getString(R.string.nh_mpc_handed_bridge));
        }
        // No "started" claim here: the terminal owns the run, and only the
        // probe on return can say the payload exists.
    }

    private boolean validateForm() {
        PayloadMakerBinding b = binding;
        if (b == null) return false;
        boolean ok = true;

        String ip = ipText();
        if (ip.isEmpty()) {
            b.mpcIpLayout.setError(getString(R.string.nh_mpc_ip_required));
            ok = false;
        } else if (!IPV4.matcher(ip).matches()) {
            b.mpcIpLayout.setError(getString(R.string.nh_mpc_ip_invalid));
            ok = false;
        } else {
            b.mpcIpLayout.setError(null);
        }

        String port = portText();
        if (PORT.matcher(port).matches()) {
            int value = Integer.parseInt(port);
            if (value < 1 || value > 65535) {
                b.mpcPortLayout.setError(getString(R.string.nh_mpc_port_invalid));
                ok = false;
            } else {
                b.mpcPortLayout.setError(null);
            }
        } else {
            b.mpcPortLayout.setError(getString(R.string.nh_mpc_port_invalid));
            ok = false;
        }

        if ("bind".equals(callbackVar) && !"tcp".equals(callbackTypeVar)) {
            b.mpcCallbacktypeLayout.setError(getString(R.string.nh_mpc_bind_tcp_only));
            ok = false;
        } else {
            b.mpcCallbacktypeLayout.setError(null);
        }
        return ok;
    }

    private String ipText() {
        PayloadMakerBinding b = binding;
        if (b == null || b.mpcIpAddress.getText() == null) return "";
        return b.mpcIpAddress.getText().toString().trim();
    }

    private String portText() {
        PayloadMakerBinding b = binding;
        if (b == null || b.mpcPort.getText() == null) return "";
        return b.mpcPort.getText().toString().trim();
    }

    ////
    // IP autofill (ConnectivityManager)
    ////

    private void registerIpAutofill() {
        PayloadMakerBinding b = binding;
        if (b == null) return;
        connectivityManager =
                (ConnectivityManager) requireContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) return;
        final TextInputEditText ipField = b.mpcIpAddress;
        ipCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
                LinkProperties linkProperties = connectivityManager.getLinkProperties(network);
                if (capabilities == null || linkProperties == null) return;
                for (LinkAddress linkAddress : linkProperties.getLinkAddresses()) {
                    InetAddress address = linkAddress.getAddress();
                    if (address instanceof Inet4Address) {
                        autofillIp(ipField, address.getHostAddress());
                    }
                }
            }
        };
        connectivityManager.registerNetworkCallback(
                new NetworkRequest.Builder().build(), ipCallback);
    }

    /** Same autofill as before, but it never fights a manual edit or a dead view. */
    private void autofillIp(final TextInputEditText field, final String ip) {
        field.post(() -> {
            if (!field.isAttachedToWindow() || ip == null) return;
            String current = field.getText() != null ? field.getText().toString() : "";
            if (!current.isEmpty() && !current.equals(lastAutofilledIp)) return;
            lastAutofilledIp = ip;
            field.setText(ip);
            PayloadMakerBinding b = binding;
            if (b != null) b.mpcIpLayout.setError(null);
        });
    }

    ////
    // Bridge side functions
    ////

    private boolean useInAppTerminal() {
        SharedPreferences prefs = requireContext()
                .getSharedPreferences(BuildConfig.APPLICATION_ID, Context.MODE_PRIVATE);
        return prefs.getBoolean("inapp_terminal_enabled", false);
    }

    public void run_cmd(String cmd) {
        Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
        requireContext().startActivity(intent);
    }

    public void run_cmd_inapp(String cmd) {
        // Prefer in-app TerminalFragment to save memory
        if (getActivity() instanceof AppCompatActivity) {
            AppCompatActivity app = (AppCompatActivity) getActivity();
            TerminalFragment tf = TerminalFragment.newInstanceWithCommand(R.id.terminal_item, cmd);
            app.getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.container, tf)
                    .addToBackStack(null)
                    .commitAllowingStateLoss();
        } else {
            // Fallback to legacy bridge if fragment manager is unavailable
            @SuppressLint("SdCardPath") Intent intent = Bridge.createExecuteIntent("/data/data/com.offsec.nhterm/files/usr/bin/kali", cmd);
            requireContext().startActivity(intent);
        }
    }

    /** Console lines also reveal the console itself (empty state stays hidden). */
    private void log(String line) {
        CommandConsoleBuffer buffer = console;
        PayloadMakerBinding b = binding;
        if (buffer == null || b == null) return;
        buffer.append(line);
        if (b.mpcConsole.getVisibility() != View.VISIBLE) b.mpcConsole.setVisibility(View.VISIBLE);
    }
}
