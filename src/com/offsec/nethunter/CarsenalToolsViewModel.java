package com.offsec.nethunter;

import android.app.Application;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.components.TechStatus;

/**
 * State for the CARsenal Tools tab. Tool launches are fire-and-forget into the
 * external terminal, so there is no observable run to mirror — the real state
 * is which interface the probe selected, what was launched or rejected, and
 * the console history. All of it survives rotation.
 */
public class CarsenalToolsViewModel extends AndroidViewModel {

    /** What the status card renders: probed interface + last action. */
    public static final class State {
        public final TechStatus ifaceStatus;
        public final String ifaceWord;
        public final TechStatus cmdStatus;
        public final String cmdWord;

        State(TechStatus ifaceStatus, String ifaceWord, TechStatus cmdStatus, String cmdWord) {
            this.ifaceStatus = ifaceStatus;
            this.ifaceWord = ifaceWord;
            this.cmdStatus = cmdStatus;
            this.cmdWord = cmdWord;
        }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final CommandConsoleBuffer console = new CommandConsoleBuffer();

    private TechStatus ifaceStatus = TechStatus.UNKNOWN;
    private String ifaceWord;
    private TechStatus cmdStatus = TechStatus.UNKNOWN;
    private String cmdWord;

    public CarsenalToolsViewModel(@NonNull Application application) {
        super(application);
        ifaceWord = "";
        cmdWord = str(R.string.nh_canmain_word_none);
        publish();
    }

    public LiveData<State> state() {
        return state;
    }

    public CommandConsoleBuffer console() {
        return console;
    }

    /** Spinner probe result: a real CAN/serial interface, or the hint row. */
    @MainThread
    public void noteInterface(@NonNull String iface) {
        boolean real = !iface.trim().isEmpty()
                && !"Interfaces".equals(iface) && !"None".equals(iface);
        ifaceStatus = real ? TechStatus.ON : TechStatus.UNKNOWN;
        ifaceWord = iface;
        publish();
    }

    @MainThread
    public void noteLaunched(@NonNull String toolName) {
        cmdStatus = TechStatus.ON;
        cmdWord = toolName;
        publish();
        console.append(str(R.string.nh_canmain_launched_note, toolName));
    }

    @MainThread
    public void noteSaved(@NonNull String toolName) {
        cmdStatus = TechStatus.ON;
        cmdWord = toolName;
        publish();
        console.append(str(R.string.nh_canmain_cmd_saved, toolName));
    }

    @MainThread
    public void noteSettingsSaved() {
        cmdStatus = TechStatus.ON;
        cmdWord = str(R.string.nh_canmain_word_saved);
        publish();
        console.append(str(R.string.nh_canmain_settings_saved));
    }

    /** Validation errors: status row + console detail, never a toast. */
    @MainThread
    public void noteError(@NonNull String message) {
        cmdStatus = TechStatus.ERROR;
        cmdWord = str(TechStatus.ERROR.labelRes);
        publish();
        console.append(message);
    }

    private void publish() {
        state.setValue(new State(ifaceStatus, ifaceWord, cmdStatus, cmdWord));
    }

    private String str(int res, Object... args) {
        return args.length == 0 ? getApplication().getString(res) : getApplication().getString(res, args);
    }
}
