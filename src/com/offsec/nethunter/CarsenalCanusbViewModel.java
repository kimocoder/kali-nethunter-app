package com.offsec.nethunter;

import android.app.Application;

import androidx.annotation.MainThread;
import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.command.RootCommand;
import com.offsec.nethunter.components.TechStatus;

/**
 * State for the CAN-USB tab. canusb runs are dispatched to the (in-app or
 * external) terminal, so the real state is the probed USB device, the last
 * launch or validation failure, and the console history — all of it survives
 * rotation.
 */
public class CarsenalCanusbViewModel extends AndroidViewModel {

    /** What the status card renders: probed device + last action. */
    public static final class State {
        public final TechStatus ifaceStatus;
        public final String ifaceWord;
        public final TechStatus actionStatus;
        public final String actionWord;

        State(TechStatus ifaceStatus, String ifaceWord, TechStatus actionStatus, String actionWord) {
            this.ifaceStatus = ifaceStatus;
            this.ifaceWord = ifaceWord;
            this.actionStatus = actionStatus;
            this.actionWord = actionWord;
        }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>();
    private final CommandConsoleBuffer console = new CommandConsoleBuffer();

    private TechStatus ifaceStatus = TechStatus.UNKNOWN;
    private String ifaceWord;
    private TechStatus actionStatus = TechStatus.UNKNOWN;
    private String actionWord;

    public CarsenalCanusbViewModel(@NonNull Application application) {
        super(application);
        RootCommand.init(application);
        ifaceWord = str(R.string.nh_cancar_word_idle);
        actionWord = str(R.string.nh_cancar_word_none);
        publish();
    }

    public LiveData<State> state() {
        return state;
    }

    public CommandConsoleBuffer console() {
        return console;
    }

    /** Spinner probe result: a real USB device node, or the hint row. */
    @MainThread
    public void noteInterface(@NonNull String iface) {
        boolean real = !iface.trim().isEmpty()
                && !CarsenalShared.SpinnerUtils.USB_HINT.equals(iface);
        ifaceStatus = real ? TechStatus.ON : TechStatus.UNKNOWN;
        ifaceWord = iface;
        publish();
    }

    /** canusb went to the terminal; the run bar reports that honestly. */
    @MainThread
    public void noteLaunched(@NonNull String tool, @NonNull String device, @NonNull String command) {
        actionStatus = TechStatus.ON;
        actionWord = str(R.string.nh_cancar_word_sent);
        publish();
        console.append(str(R.string.nh_cancar_launched_note, tool, device));
        console.append(command);
    }

    /** Validation errors: status row + console detail, never a toast. */
    @MainThread
    public void noteError(@NonNull String message) {
        actionStatus = TechStatus.ERROR;
        actionWord = str(TechStatus.ERROR.labelRes);
        publish();
        console.append(message);
    }

    private void publish() {
        state.setValue(new State(ifaceStatus, ifaceWord, actionStatus, actionWord));
    }

    private String str(int res, Object... args) {
        return args.length == 0 ? getApplication().getString(res) : getApplication().getString(res, args);
    }
}
