package com.offsec.nethunter;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.PineappleBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.viewmodels.PineappleViewModel;

public class PineappleFragment extends Fragment {
    private static final String TAG = "PineappleFragment";
    private static final String ARG_SECTION_NUMBER = "section_number";

    private PineappleBinding binding;
    private PineappleViewModel viewModel;

    public PineappleFragment() {
        // Required empty public constructor
    }

    public static PineappleFragment newInstance(int sectionNumber) {
        PineappleFragment fragment = new PineappleFragment();
        Bundle args = new Bundle();
        args.putInt(ARG_SECTION_NUMBER, sectionNumber);
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = PineappleBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());
        viewModel = new ViewModelProvider(this).get(PineappleViewModel.class);

        // console mirrors the runner's buffer; the empty state stands in
        // until the first line lands
        binding.pineappleEmpty.setDetail(getString(R.string.nh_pine_empty_detail));
        binding.pineappleEmpty.setIcon(R.drawable.ic_action_terminal);
        binding.pineappleConsole.attachTo(viewModel.getConsoleBuffer());
        viewModel.getConsoleBuffer().live().observe(getViewLifecycleOwner(),
                lines -> showEmpty(lines.isEmpty()));

        viewModel.getLinkStatus().observe(getViewLifecycleOwner(), this::renderLink);
        viewModel.getCommandState().observe(getViewLifecycleOwner(), this::renderCommand);

        // start options, not services: restore quietly so recreating the
        // view does not fire the change listeners
        binding.pineappleNoup.setCheckedQuietly(viewModel.isNoUpstream());
        binding.pineappleTransproxy.setCheckedQuietly(viewModel.isTransparentProxy());
        binding.pineappleNoup.setOnCheckedChangeListener(
                (row, checked) -> viewModel.setNoUpstream(checked));
        binding.pineappleTransproxy.setOnCheckedChangeListener(
                (row, checked) -> viewModel.setTransparentProxy(checked));

        binding.pineappleRunbar.setOnRunListener(this::onRunTapped);
        binding.pineappleRunbar.setSecondaryListener(viewModel::clearConsole);

        viewModel.probeLink();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        super.onDestroyView();
    }

    private void onRunTapped() {
        if (binding == null) {
            return;
        }
        CommandState current = viewModel.getCommandState().getValue();
        if (current != null && current.isRunning()) {
            ((CommandState.Running) current).cancel();
            return;
        }
        if (viewModel.getLinkStatus().getValue() == TechStatus.ON) {
            viewModel.stopConnection();
        } else {
            startConnection();
        }
    }

    private void startConnection() {
        if (binding == null) {
            return;
        }
        String clientIp = fieldText(binding.pineappleClientip);
        String cidr = fieldText(binding.pineappleCidr);
        String gateway = fieldText(binding.pineappleGatewayip);
        String port = fieldText(binding.pineappleWebport);
        if (clientIp.isEmpty() || cidr.isEmpty() || gateway.isEmpty() || port.isEmpty()) {
            String message = getString(R.string.nh_pine_error_fields);
            viewModel.getConsoleBuffer().append(message);
            binding.pineappleRunbar.setStatus(TechStatus.ERROR, message);
            return;
        }
        // digit/dot/slash filtered fields, so this stays one argument line
        String script = NhPaths.APP_SCRIPTS_PATH + "/pine-nano "
                + (viewModel.isNoUpstream() ? "start_noup " : "start ")
                + clientIp + " " + cidr + " " + gateway + " " + port;
        if (viewModel.isTransparentProxy()) {
            script += " start_proxy";
        }
        Log.d(TAG, script);
        viewModel.startConnection(script);
    }

    private void renderLink(TechStatus link) {
        if (binding == null) {
            return;
        }
        binding.pineappleStatusRow.setStatus(link);
        if (viewModel.isCommandRunning()) {
            return;   // the run bar speaks for the command while it is busy
        }
        binding.pineappleRunbar.setBusy(false);
        switch (link) {
            case ON:
                binding.pineappleRunbar.setRunLabel(R.string.nh_pine_action_stop);
                binding.pineappleRunbar.setStatus(TechStatus.ON, getString(R.string.nh_pine_link_up));
                break;
            case OFF:
                binding.pineappleRunbar.setRunLabel(R.string.nh_pine_action_start);
                binding.pineappleRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_pine_link_down));
                break;
            case ERROR:
                binding.pineappleRunbar.setRunLabel(R.string.nh_pine_action_start);
                binding.pineappleRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_pine_probe_error));
                break;
            default:
                binding.pineappleRunbar.setRunLabel(R.string.nh_pine_action_start);
                binding.pineappleRunbar.setBusy(true);
                binding.pineappleRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_pine_status_probing));
                break;
        }
    }

    private void renderCommand(CommandState state) {
        if (binding == null || state == null) {
            return;
        }
        if (state.isRunning()) {
            binding.pineappleRunbar.setBusy(true);
            binding.pineappleRunbar.setRunEnabled(true);   // cancel the run in flight
            binding.pineappleRunbar.setRunLabel(R.string.nh_pine_action_cancel);
            binding.pineappleRunbar.setStatus(TechStatus.RUNNING, getString(
                    viewModel.isStopInFlight()
                            ? R.string.nh_pine_status_stopping
                            : R.string.nh_pine_status_starting));
            binding.pineappleStatusRow.setStatus(TechStatus.RUNNING);
            return;
        }
        binding.pineappleRunbar.setBusy(false);
        binding.pineappleRunbar.setRunEnabled(true);
        binding.pineappleRunbar.setRunLabel(viewModel.getLinkStatus().getValue() == TechStatus.ON
                ? R.string.nh_pine_action_stop
                : R.string.nh_pine_action_start);
        if (state instanceof CommandState.Failed || state instanceof CommandState.Cancelled) {
            // no false "started": the exit code decides, and the stderr tail
            // is already in the console via the view model
            CommandResult result = state.result();
            if (result != null) {
                binding.pineappleRunbar.setStatus(TechStatus.ERROR, result.describeFailure());
            }
            binding.pineappleStatusRow.setStatus(TechStatus.ERROR);
        } else {
            binding.pineappleRunbar.setStatus(TechStatus.UNKNOWN, getString(R.string.nh_pine_status_probing));
        }
    }

    private void showEmpty(boolean empty) {
        if (binding == null) {
            return;
        }
        binding.pineappleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.pineappleConsole.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private static String fieldText(EditText field) {
        CharSequence text = field.getText();
        return text == null ? "" : text.toString().trim();
    }
}
