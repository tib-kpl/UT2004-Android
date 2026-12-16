package com.ut2004.android;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.Arrays;

/**
 * Follows the audio outputs while the game runs: a Bluetooth headset connected (or taken off) in the middle of a match.
 * Android moves a playing stream to the new output by itself, but the OpenSL stream of the engine's OpenAL can stay on the
 * old route or stall, so when the set of outputs changes the engine is asked to reset its output ({@code AUDIO REOPEN}):
 * it makes a new stream, which plays to wherever Android now sends the media.
 */
final class AudioRouteWatcher extends AudioDeviceCallback {
    private static final String TAG = "UT2004";
    /** A headset reports itself before its audio link is up: let the route settle, then reset once. */
    private static final long SETTLE_MS = 800L;

    private final AudioManager audio;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String known = "";
    private boolean watching;

    private final Runnable restart = new Runnable() {
        @Override public void run() {
            Log.i(TAG, "audio outputs now: " + known + " -> the engine resets its output");
            try { GameActivity.nativeExec("AUDIO REOPEN"); } catch (Throwable t) { Log.w(TAG, "audio reset not sent", t); }
        }
    };

    AudioRouteWatcher(Context context) {
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
    }

    void start() {
        if (audio == null || watching) return;
        known = outputs();
        audio.registerAudioDeviceCallback(this, ui);
        watching = true;
        Log.i(TAG, "audio outputs at start: " + known);
    }

    void stop() {
        if (!watching) return;
        watching = false;
        audio.unregisterAudioDeviceCallback(this);
        ui.removeCallbacks(restart);
    }

    @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { changed(); }

    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { changed(); }

    /** Only a different set of outputs counts: the callback also reports the devices already there when it is registered. */
    private void changed() {
        String now = outputs();
        if (now.equals(known)) return;
        known = now;
        ui.removeCallbacks(restart);
        ui.postDelayed(restart, SETTLE_MS);
    }

    private String outputs() {
        AudioDeviceInfo[] devices = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        String[] ids = new String[devices.length];
        for (int i = 0; i < devices.length; i++) ids[i] = devices[i].getType() + "#" + devices[i].getId();
        Arrays.sort(ids);
        return Arrays.toString(ids);
    }
}
