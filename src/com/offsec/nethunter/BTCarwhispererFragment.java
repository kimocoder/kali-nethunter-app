package com.offsec.nethunter;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;

import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;

// Carwhisperer tab of the Bluetooth arsenal: listen/inject BT audio and TTS
// generation.
public class BTCarwhispererFragment extends BTShared {
    private Context context;
    private String selected_mode;
    final ShellExecuter exe = new ShellExecuter();
    private static final String TTS_DIRECTORY = NhPaths.SD_PATH + "/nh_files/CarWhisperer/TTS";
    private static final String TTS_TEMP_FILE = "/root/tts_output.wav";

    // Register activity result launcher for picking audio files
    private final ActivityResultLauncher<Intent> audioPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && getView() != null) {
                    Intent data = result.getData();
                    Uri uri = data.getData();
                    if (uri != null) {
                        String filePath = uri.getPath();
                        if (filePath != null) {
                            filePath = filePath.replace("/document/primary:", NhPaths.SD_PATH);
                            EditText injectfilename = getView().findViewById(R.id.injectfilename);
                            if (injectfilename != null) injectfilename.setText(filePath);
                        }
                    }
                }
            });

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        context = getContext();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View rootView = inflater.inflate(R.layout.bt_carwhisperer, container, false);
        // TTS Fields
        final Spinner ttsDropdown = rootView.findViewById(R.id.tts_message_dropdown);
        Spinner ttsVoiceSpinner = rootView.findViewById(R.id.tts_voice_spinner);
        Spinner ttsSpeedSpinner = rootView.findViewById(R.id.tts_speed_spinner);
        final EditText ttsInput = rootView.findViewById(R.id.tts_input);
        final Button ttsGenerate = rootView.findViewById(R.id.generate_tts);

        // Hide the TTS input field by default
        ttsInput.setVisibility(View.GONE);

        // Create TTS output directory
        new File(TTS_DIRECTORY).mkdirs();

        // Selected iface
        final EditText cw_interface = rootView.findViewById(R.id.hci_interface);

        // Target address
        final EditText cw_address = rootView.findViewById(R.id.hci_address);

        // Set target
        Button SetTarget = rootView.findViewById(R.id.set_target);
        SetTarget.setOnClickListener( v -> {
            String selected_address = PreferencesData.getString(context, "selected_address", "");
            cw_address.setText(selected_address);
        });

        // Channel
        final EditText hci_channel = rootView.findViewById(R.id.hci_channel);

        // CW Mode
        Spinner cwmode = rootView.findViewById(R.id.cwmode);
        final ArrayList<String> modes = new ArrayList<>();
        modes.add("Listen");
        modes.add("Inject");
        cwmode.setAdapter(new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, modes));
        cwmode.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parentView, View selectedItemView, int pos, long id) {
                selected_mode = parentView.getItemAtPosition(pos).toString();
            }
            @Override
            public void onNothingSelected(AdapterView<?> parentView) {
            }
        });

        // Listening
        final EditText listenfilename = rootView.findViewById(R.id.listenfilename);

        // Injecting
        final EditText injectfilename = rootView.findViewById(R.id.injectfilename);
        final Button injectfilebrowse = rootView.findViewById(R.id.injectfilebrowse);
        injectfilebrowse.setOnClickListener( v -> {
            Intent intent = new Intent();
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            intent.setAction(Intent.ACTION_GET_CONTENT);
            audioPickerLauncher.launch(Intent.createChooser(intent, "Select audio file"));
        });

        // Populate TTS dropdown
        String[] ttsOptions = getResources().getStringArray(R.array.tts_phrases);
        ArrayAdapter<String> ttsAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, ttsOptions);
        ttsAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        ttsDropdown.setAdapter(ttsAdapter);

        // Handle TTS selection
        ttsDropdown.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                String selected = ttsOptions[position];
                if ("Custom TTS message".equals(selected)) {
                    ttsInput.setVisibility(View.VISIBLE);
                } else {
                    ttsInput.setVisibility(View.GONE);
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                ttsInput.setVisibility(View.GONE);
            }
        });

        // Text-to-Speech Generation
        ttsGenerate.setOnClickListener(v -> {
            String selectedPhrase = ttsDropdown.getSelectedItem().toString();
            String finalInput;

            if (selectedPhrase != null && selectedPhrase.toLowerCase(Locale.ROOT).startsWith("custom")) {
                finalInput = ttsInput.getText().toString().trim();
                if (finalInput.isEmpty()) {
                    Toast.makeText(requireActivity().getApplicationContext(), "Enter text to convert", Toast.LENGTH_SHORT).show();
                    return;
                }
            } else {
                finalInput = selectedPhrase;
            }

            if (selectedPhrase.equals("Choose Message")){
                Toast.makeText(requireContext(), "Please select a TTS Message", Toast.LENGTH_SHORT).show();
                return;
            }

            // Get selected voice and speed
            String selectedVoice = ttsVoiceSpinner.getSelectedItem().toString();
            String selectedSpeed = ttsSpeedSpinner.getSelectedItem().toString();

            if (selectedVoice.equals("Voice model") || selectedSpeed.equals("Voice speed")) {
                Toast.makeText(requireContext(), "Please select both voice model and speed", Toast.LENGTH_SHORT).show();
                return;
            }

            String outTmp = "/root/tts_output.wav";
            String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
            String outFinal = TTS_DIRECTORY + "/tts_" + timestamp + ".wav";

            String escapedInput = finalInput.replace("\"", "\\\"");

            String ttsCmd = "espeak -v " + selectedVoice + " -s " + selectedSpeed + " \"" + escapedInput + "\" -w " + outTmp + " && " +
                    "cp " + outTmp + " " + outFinal + " && chmod 777 " + outFinal + " && sleep 1 && exit";

            run_cmd(ttsCmd);
            Toast.makeText(requireActivity().getApplicationContext(), "TTS audio generated at: " + outFinal, Toast.LENGTH_LONG).show();
            injectfilename.setText(outFinal);
        });

        // Launch
        Button StartCWButton = rootView.findViewById(R.id.start_cw);
        StartCWButton.setOnClickListener( v -> {
            String cw_iface = cw_interface.getText().toString();
            String cw_target = cw_address.getText().toString();
            if (!cw_target.isEmpty()) {
                String cw_channel = hci_channel.getText().toString();
                String cw_listenfile = listenfilename.getText().toString();
                String cw_injectfile = injectfilename.getText().toString();

                if (selected_mode.equals("Listen")) {
                    run_cmd("echo -ne \"\\033]0;Listening BT audio\\007\" && clear;echo 'Carwhisperer starting..\nReturn to NetHunter to kill, or to listen live!'$'\n';carwhisperer " + cw_iface + " /root/carwhisperer/in.raw /sdcard/rec.raw " + cw_target + " " + cw_channel +
                            " && echo 'Converting to wav to target directory..';sox -t raw -r 8000 -e signed -b 16 /sdcard/rec.raw -r 8000 -b 16 /sdcard/" + cw_listenfile + ";echo Done! || echo 'No convert file!';sleep 3 && exit");
                } else if (selected_mode.equals("Inject")) {
                    run_cmd("echo -ne \"\\033]0;Injecting BT audio\\007\" && clear;echo 'Carwhisperer starting..';length=$(($(soxi -D '" + cw_injectfile + "' | cut -d. -f1)+8));sox '" + cw_injectfile + "' -r 8000 -b 16 -c 1 tempi.raw && timeout $length " +
                            "carwhisperer " + cw_iface + " tempi.raw tempo.raw " + cw_target + " " + cw_channel + "; rm tempi.raw && rm tempo.raw;echo '\nInjection done.");
                }
            } else
                Toast.makeText(requireActivity().getApplicationContext(), "No target address!", Toast.LENGTH_SHORT).show();
        });

        // Stream or play audio
        ImageButton PlayAudioButton = rootView.findViewById(R.id.play_audio);
        ImageButton StopAudioButton = rootView.findViewById(R.id.stop_audio);
        int sampleRate = 22000;
        int minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        AudioFormat af = new AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build();
        AudioTrack audioTrack;
        audioTrack = new AudioTrack(
                attrs,
                af,
                Math.max(minBuffer, 20000),
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
        );
        PlayAudioButton.setOnClickListener(v -> {
            String selectedPath = injectfilename.getText().toString().trim();
            File cw_listenfile;
            if (!selectedPath.isEmpty() && new File(selectedPath).exists()) {
                cw_listenfile = new File(selectedPath);
            } else {
                cw_listenfile = new File(NhPaths.SD_PATH + "/nh_files/CarWhisperer/rec.raw");
            }

            if (!cw_listenfile.exists() || cw_listenfile.length() == 0) {
                Toast.makeText(getContext(), "File not found!", Toast.LENGTH_SHORT).show();
            } else {
                Executors.newSingleThreadExecutor().execute(() -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        try (InputStream s = Files.newInputStream(cw_listenfile.toPath())) {
                            audioTrack.play();
                            byte[] data = new byte[200];
                            int n;
                            while ((n = s.read(data)) != -1) {
                                synchronized (audioTrack) {
                                    audioTrack.write(data, 0, n);
                                }
                            }
                        } catch (IOException e) {
                            e.printStackTrace();
                        } finally {
                            audioTrack.release();
                        }
                    } else {
                        try (InputStream s = new FileInputStream(cw_listenfile)) {
                            assert audioTrack != null;
                            audioTrack.play();
                            byte[] data = new byte[200];
                            int n;
                            while ((n = s.read(data)) != -1) {
                                synchronized (audioTrack) {
                                    audioTrack.write(data, 0, n);
                                }
                            }
                        } catch (IOException e) {
                            e.printStackTrace();
                        } finally {
                            assert audioTrack != null;
                            audioTrack.release();
                        }
                    }
                });
            }
        });
        StopAudioButton.setOnClickListener(v -> {
            assert audioTrack != null;
            audioTrack.pause();
                    audioTrack.flush();
        });

        return rootView;
    }
}
