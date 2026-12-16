package com.local.tvserver;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;

import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * A "keyboard" that has no screen. Select it once in the TV's
 * Settings > Language & input. Text sent from the phone is typed into
 * whatever text field is focused on the TV. No root needed.
 */
public class TVIme extends InputMethodService {

    public static final int OK = 0;
    public static final int NO_IME = 1;    // keyboard not enabled / selected
    public static final int NO_FIELD = 2;  // no text box focused on the TV
    public static final int ERROR = 3;

    private static volatile TVIme instance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public View onCreateInputView() {
        return null;
    }

    @Override
    public boolean onEvaluateInputViewShown() {
        return false; // no on-screen keyboard, the phone is the keyboard
    }

    /** Called from the HTTP threads; runs on the main thread and waits for the result. */
    public static int perform(final String action, final String text) {
        final TVIme ime = instance;
        if (ime == null) return NO_IME;
        FutureTask<Integer> task = new FutureTask<Integer>(new Callable<Integer>() {
            @Override
            public Integer call() {
                return ime.doAction(action, text);
            }
        });
        MAIN.post(task);
        try {
            return task.get(2, TimeUnit.SECONDS);
        } catch (Exception e) {
            return ERROR;
        }
    }

    private int doAction(String action, String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return NO_FIELD;
        if ("ready".equals(action)) {
            return OK;
        } else if ("text".equals(action)) {
            ic.commitText(text, 1);
        } else if ("backspace".equals(action)) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        } else if ("enter".equals(action)) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        } else if ("clear".equals(action)) {
            ic.deleteSurroundingText(100000, 100000);
        } else {
            return ERROR;
        }
        return OK;
    }
}