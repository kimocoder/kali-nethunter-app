package com.offsec.nethunter;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import com.google.android.material.textfield.TextInputLayout;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.CommandResult;
import com.offsec.nethunter.command.CommandState;
import com.offsec.nethunter.command.OwnedProcess;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.command.ServiceProbe;
import com.offsec.nethunter.command.ServiceStatus;
import com.offsec.nethunter.components.TechStatus;
import com.offsec.nethunter.databinding.BtCarwhispererBinding;
import com.offsec.nethunter.utils.NhPaths;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Carwhisperer tab of the Bluetooth arsenal: listen/inject BT audio, TTS
// generation and raw AudioTrack playback. Launch/inject still route to the
// NetHunter terminal (they are interactive tools); espeak and the kill action
// run as RootCommands, and TTS success is verified against the written file
// instead of being toasted optimistically.
public class BTCarwhispererFragment extends BTShared {

    private static final String TTS_DIRECTORY = NhPaths.SD_PATH + "/nh_files/CarWhisperer/TTS";
    private static final String TTS_TEMP_FILE = "/root/tts_output.wav";
    // Where the listen command below has carwhisperer write (/sdcard/rec.raw); live
    // playback read nh_files/CarWhisperer/rec.raw, which nothing ever wrote.
    private static final String RECORDED_FILE = NhPaths.SD_PATH + "/rec.raw";
    private static final int SAMPLE_RATE = 22000;
    private static final int MODE_LISTEN = 0;
    private static final int MODE_INJECT = 1;

    // Screen-scoped singletons: the console, the current TTS run and playback
    // outlive view recreation (rotation, tab revisits), like ServiceProbe's
    // shared monitors.
    private static final CommandConsoleBuffer CONSOLE = new CommandConsoleBuffer();
    private static final ExecutorService PLAYBACK = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "btcw-playback");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile AudioTrack playbackTrack;      // guarded by the track itself
    private static volatile boolean playbackRunning;
    private static LiveData<CommandState> ttsRun;
    private static volatile boolean ttsReported;           // one-shot completion guard
    private static volatile String ttsOutputFile;          // file the last run claims to have written

    private BtCarwhispererBinding binding;
    private int cwMode = MODE_LISTEN;

    // Register activity result launcher for picking audio files
    private final ActivityResultLauncher<Intent> audioPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) return;
                Uri uri = result.getData().getData();
                String filePath = uri == null ? null : uri.getPath();
                BtCarwhispererBinding b = binding;
                if (filePath == null || b == null) return;
                filePath = filePath.replace("/document/primary:", NhPaths.SD_PATH);
                b.cwInjectFile.setText(filePath);
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = BtCarwhispererBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        RootCommand.init(requireContext());

        binding.cwConsoleEmpty.setDetail(getString(R.string.nh_btcw_console_empty_detail));
        binding.cwConsole.attachTo(CONSOLE);
        CONSOLE.live().observe(getViewLifecycleOwner(), lines -> {
            boolean empty = lines == null || lines.isEmpty();
            binding.cwConsole.setVisibility(empty ? View.GONE : View.VISIBLE);
            binding.cwConsoleEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
            refreshPlaybackUi();   // playback-end lines also re-sync the buttons
        });

        bindSpinners();
        clearErrorOnEdit(binding.cwInterface, binding.cwInterfaceLayout);
        clearErrorOnEdit(binding.cwAddress, binding.cwAddressLayout);
        clearErrorOnEdit(binding.cwChannel, binding.cwChannelLayout);
        clearErrorOnEdit(binding.cwListenFile, binding.cwListenLayout);
        clearErrorOnEdit(binding.cwInjectFile, binding.cwInjectLayout);
        clearErrorOnEdit(binding.cwTtsInput, binding.cwTtsInputLayout);

        binding.cwUseTarget.setOnClickListener(v -> binding.cwAddress.setText(
                PreferencesData.getString(requireContext(), "selected_address", "")));

        binding.cwInjectBrowse.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            audioPickerLauncher.launch(Intent.createChooser(intent,
                    getString(R.string.nh_btcw_cw_pick_audio)));
        });

        binding.cwPlay.setOnClickListener(v -> startPlayback());
        binding.cwStop.setOnClickListener(v -> stopPlayback());
        binding.cwGenerate.setOnClickListener(v -> generateTts());

        binding.cwRunbar.setOnRunListener(this::launchCarwhisperer);
        binding.cwRunbar.setSecondaryListener(this::killCarwhisperer);
        binding.cwRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_btcw_cw_word_idle));

        // Re-attach to a run that survived a view recreation.
        LiveData<CommandState> run = ttsRun;
        if (run != null) run.observe(getViewLifecycleOwner(), this::onTtsState);
        refreshPlaybackUi();
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshPlaybackUi();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }

    private void bindSpinners() {
        binding.cwMode.setAdapter(adapter(R.array.nh_btcw_cw_modes));
        binding.cwMode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                cwMode = pos;
                binding.cwListenSection.setVisibility(pos == MODE_LISTEN ? View.VISIBLE : View.GONE);
                binding.cwInjectSection.setVisibility(pos == MODE_INJECT ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        binding.cwTtsVoice.setAdapter(adapter(R.array.nh_btcw_tts_voices));
        binding.cwTtsSpeed.setAdapter(adapter(R.array.nh_btcw_tts_speeds));
        binding.cwTtsMessage.setAdapter(adapter(R.array.nh_btcw_tts_phrases));
        binding.cwTtsMessage.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                binding.cwTtsInputLayout.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                binding.cwTtsInputLayout.setVisibility(View.GONE);
            }
        });
    }

    private ArrayAdapter<CharSequence> adapter(int arrayRes) {
        ArrayAdapter<CharSequence> created = ArrayAdapter.createFromResource(
                requireContext(), arrayRes, R.layout.nh_btcw_spinner_item);
        created.setDropDownViewResource(R.layout.nh_btcw_spinner_dropdown_item);
        return created;
    }

    ////
    // Launch / kill: terminal routing with inline validation
    ////

    private void launchCarwhisperer() {
        String iface = textOf(binding.cwInterface);
        String target = textOf(binding.cwAddress);
        String channel = textOf(binding.cwChannel);
        boolean valid = requireField(binding.cwInterfaceLayout, iface, R.string.nh_btcw_err_iface);
        valid &= requireField(binding.cwAddressLayout, target, R.string.nh_btcw_cw_err_address);
        valid &= requireField(binding.cwChannelLayout, channel, R.string.nh_btcw_cw_err_channel);
        if (cwMode == MODE_LISTEN) {
            String listenFile = textOf(binding.cwListenFile);
            valid &= requireField(binding.cwListenLayout, listenFile, R.string.nh_btcw_cw_err_listen_file);
            if (!valid) return;
            run_cmd_inapp("echo -ne \"\\033]0;Listening BT audio\\007\" && clear;echo 'Carwhisperer starting..\nReturn to NetHunter to kill, or to listen live!'$'\n';carwhisperer " + iface
                    + " /root/carwhisperer/in.raw /sdcard/rec.raw " + target + " " + channel
                    + " && echo 'Converting to wav to target directory..';sox -t raw -r 8000 -e signed -b 16 /sdcard/rec.raw -r 8000 -b 16 /sdcard/"
                    + OwnedProcess.quote(listenFile)
                    + ";echo Done! || echo 'No convert file!';sleep 3 && exit");
        } else {
            String injectFile = textOf(binding.cwInjectFile);
            valid &= requireField(binding.cwInjectLayout, injectFile, R.string.nh_btcw_cw_err_inject_file);
            if (!valid) return;
            run_cmd_inapp("echo -ne \"\\033]0;Injecting BT audio\\007\" && clear;echo 'Carwhisperer starting..';length=$(($(soxi -D "
                    + OwnedProcess.quote(injectFile) + " | cut -d. -f1)+8));sox " + OwnedProcess.quote(injectFile)
                    + " -r 8000 -b 16 -c 1 tempi.raw && timeout $length carwhisperer " + iface
                    + " tempi.raw tempo.raw " + target + " " + channel
                    + "; rm tempi.raw && rm tempo.raw;echo '\nInjection done.'");
        }
    }

    private void killCarwhisperer() {
        binding.cwRunbar.setBusy(true);
        binding.cwRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_btcw_cw_stopping));
        String command = "pids=$(pgrep carwhisperer 2>/dev/null); if [ -z \"$pids\" ]; then "
                + "echo " + OwnedProcess.quote(getString(R.string.nh_btcw_cw_no_process))
                + "; else kill $pids && echo " + OwnedProcess.quote(getString(R.string.nh_btcw_cw_stopped))
                + "; fi";
        RootCommand.run(CONSOLE, command).observe(getViewLifecycleOwner(), state -> {
            BtCarwhispererBinding b = binding;
            if (b == null) return;
            b.cwRunbar.setBusy(state.isRunning());
            if (state.isRunning() || state.result() == null) return;
            if (state.result().isSuccess()) {
                b.cwRunbar.setStatus(TechStatus.OFF, getString(R.string.nh_btcw_cw_word_idle));
            } else {
                b.cwRunbar.setStatus(TechStatus.ERROR, state.result().describeFailure());
                CONSOLE.append(state.result().describeFailure());
            }
        });
    }

    ////
    // TTS generation: RootCommand + honest completion
    ////

    private void generateTts() {
        int phrasePos = binding.cwTtsMessage.getSelectedItemPosition();
        if (phrasePos <= 0 || binding.cwTtsMessage.getSelectedItem() == null) {
            binding.cwRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_err_tts_select));
            return;
        }
        String text;
        if (phrasePos == 1) {
            text = textOf(binding.cwTtsInput);
            if (text.isEmpty()) {
                binding.cwTtsInputLayout.setError(getString(R.string.nh_btcw_cw_err_tts_text));
                return;
            }
        } else {
            text = binding.cwTtsMessage.getSelectedItem().toString();
        }
        if (binding.cwTtsVoice.getSelectedItemPosition() <= 0
                || binding.cwTtsSpeed.getSelectedItemPosition() <= 0) {
            binding.cwRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_err_voice_speed));
            return;
        }
        String voice = binding.cwTtsVoice.getSelectedItem().toString();
        String speed = binding.cwTtsSpeed.getSelectedItem().toString();
        //noinspection ResultOfMethodCallIgnored
        new File(TTS_DIRECTORY).mkdirs();
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        String outFinal = TTS_DIRECTORY + "/tts_" + timestamp + ".wav";
        String command = "espeak -v " + OwnedProcess.quote(voice) + " -s " + OwnedProcess.quote(speed)
                + " " + OwnedProcess.quote(text) + " -w " + OwnedProcess.quote(TTS_TEMP_FILE)
                + " && cp " + OwnedProcess.quote(TTS_TEMP_FILE) + " " + OwnedProcess.quote(outFinal)
                + " && chmod 777 " + OwnedProcess.quote(outFinal);
        ttsReported = false;
        ttsOutputFile = outFinal;
        ttsRun = RootCommand.runChroot(CONSOLE, command);
        ttsRun.observe(getViewLifecycleOwner(), this::onTtsState);
    }

    private void onTtsState(CommandState state) {
        BtCarwhispererBinding b = binding;
        if (b == null) return;
        boolean running = state.isRunning();
        b.cwGenerate.setEnabled(!running);
        b.cwRunbar.setBusy(running);
        if (running) {
            b.cwTtsStatus.setStatus(TechStatus.RUNNING);
            b.cwRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_btcw_cw_generating));
            return;
        }
        CommandResult result = state.result();
        if (state instanceof CommandState.Succeeded) {
            b.cwTtsStatus.setStatus(TechStatus.ON, getString(R.string.nh_btcw_cw_word_verifying));
            b.cwRunbar.setStatus(TechStatus.RUNNING, getString(R.string.nh_btcw_cw_word_verifying));
            verifyTtsOutput();
        } else if (result != null) {
            b.cwTtsStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_word_failed));
            b.cwRunbar.setStatus(TechStatus.ERROR, result.describeFailure());
            if (!ttsReported) {
                ttsReported = true;
                CONSOLE.append(result.describeFailure());
            }
        }
    }

    // Success is claimed only once the output file is really on disk.
    private void verifyTtsOutput() {
        String outFinal = ttsOutputFile;
        if (outFinal == null) return;
        ServiceProbe.Monitor verify = ServiceProbe.monitor(
                "[ -f " + OwnedProcess.quote(outFinal) + " ] && echo 1 || echo 0");
        verify.live().observe(getViewLifecycleOwner(), status -> {
            if (status == ServiceStatus.UNKNOWN) return;   // probe in flight
            BtCarwhispererBinding b = binding;
            if (b == null || ttsReported) return;
            ttsReported = true;
            if (status == ServiceStatus.ON) {
                CONSOLE.append(getString(R.string.nh_btcw_cw_generated, outFinal));
                b.cwTtsStatus.setStatus(TechStatus.ON, getString(R.string.nh_btcw_cw_word_done));
                b.cwRunbar.setStatus(TechStatus.ON, getString(R.string.nh_btcw_cw_word_done));
                b.cwInjectFile.setText(outFinal);
            } else {
                CONSOLE.append(getString(R.string.nh_btcw_cw_tts_missing));
                b.cwTtsStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_word_failed));
                b.cwRunbar.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_word_failed));
            }
        });
        verify.refresh();
    }

    ////
    // Playback: raw AudioTrack streaming with real play/stop state
    ////

    private void startPlayback() {
        if (playbackRunning) return;
        String path = textOf(binding.cwInjectFile);
        File file = (!path.isEmpty() && new File(path).exists()) ? new File(path) : new File(RECORDED_FILE);
        if (!file.exists() || file.length() == 0) {
            binding.cwPlaybackStatus.setStatus(TechStatus.ERROR, getString(R.string.nh_btcw_cw_word_failed));
            CONSOLE.append(getString(R.string.nh_btcw_cw_playback_missing, file.getPath()));
            return;
        }
        AudioTrack track = buildTrack();
        playbackTrack = track;
        playbackRunning = true;
        refreshPlaybackUi();
        PLAYBACK.execute(() -> streamPlayback(track, file));
    }

    private void streamPlayback(AudioTrack track, File file) {
        try (InputStream in = new FileInputStream(file)) {
            track.play();
            byte[] chunk = new byte[200];
            int read;
            while ((read = in.read(chunk)) != -1) {
                synchronized (track) {
                    if (playbackTrack != track) break;   // stopped from the UI side
                    track.write(chunk, 0, read);
                }
            }
        } catch (IOException | IllegalStateException e) {
            if (isAdded()) CONSOLE.append(getString(R.string.nh_btcw_cw_playback_error, String.valueOf(e)));
        } finally {
            synchronized (track) {
                track.release();
            }
            if (playbackTrack == track) {
                playbackTrack = null;
                playbackRunning = false;
            }
            if (isAdded()) {
                // also nudges the console observer, which re-syncs playback UI
                CONSOLE.append(getString(R.string.nh_btcw_cw_playback_finished));
            }
        }
    }

    private void stopPlayback() {
        AudioTrack track = playbackTrack;
        if (track == null) {
            refreshPlaybackUi();
            return;
        }
        playbackTrack = null;   // the worker sees this and stops writing
        playbackRunning = false;
        synchronized (track) {
            track.pause();
            track.flush();
        }
        refreshPlaybackUi();
    }

    private void refreshPlaybackUi() {
        BtCarwhispererBinding b = binding;
        if (b == null) return;
        b.cwPlaybackStatus.setStatus(playbackRunning ? TechStatus.RUNNING : TechStatus.OFF,
                getString(playbackRunning ? R.string.nh_btcw_cw_word_playing : R.string.nh_btcw_cw_word_idle));
        b.cwPlay.setEnabled(!playbackRunning);
        b.cwStop.setEnabled(playbackRunning);
    }

    private static AudioTrack buildTrack() {
        int minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build();
        return new AudioTrack(attributes, format, Math.max(minBuffer, 20000),
                AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
    }

    ////
    // Small helpers
    ////

    private boolean requireField(TextInputLayout layout, String value, int errorRes) {
        if (value == null || value.isEmpty()) {
            layout.setError(getString(errorRes));
            return false;
        }
        return true;
    }

    private static void clearErrorOnEdit(EditText field, TextInputLayout layout) {
        field.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                layout.setError(null);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private static String textOf(EditText field) {
        return field.getText().toString().trim();
    }
}
