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
 * State for the Caring Caribou tab. Module runs are dispatched to the
 * (in-app or external) terminal, so there is no observable process here —
 * the real state is the probed interface, the last launch or validation
 * failure, and the console history. All of it survives rotation.
 */
public class CarsenalCaribouViewModel extends AndroidViewModel {

    /** What the status card renders: probed interface + last action. */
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

    public CarsenalCaribouViewModel(@NonNull Application application) {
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

    /** Spinner probe result: a real CAN/serial interface, or the hint row. */
    @MainThread
    public void noteInterface(@NonNull String iface) {
        boolean real = !iface.trim().isEmpty()
                && !CarsenalShared.SpinnerUtils.IFACE_HINT.equals(iface) && !"None".equals(iface);
        ifaceStatus = real ? TechStatus.ON : TechStatus.UNKNOWN;
        ifaceWord = iface;
        publish();
    }

    /** The module went to the terminal; the run bar reports that honestly. */
    @MainThread
    public void noteLaunched(@NonNull String module, @NonNull String iface, @NonNull String command) {
        actionStatus = TechStatus.ON;
        actionWord = str(R.string.nh_cancar_word_sent);
        publish();
        console.append(str(R.string.nh_cancar_launched_note, module, iface));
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
