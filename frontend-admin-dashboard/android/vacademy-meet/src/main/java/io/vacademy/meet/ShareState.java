package io.vacademy.meet;

import android.os.Handler;
import android.os.Looper;
import androidx.annotation.Nullable;
import java.util.concurrent.CopyOnWriteArraySet;

/** Screen-share status, published by MeetService and shown by MeetActivity. Main thread only. */
final class ShareState {

    enum Status {
        IDLE,
        STARTING,
        LIVE,
    }

    interface Listener {
        /** {@code error} is set only on the change to IDLE that a failure caused. */
        void onShareState(Status status, @Nullable String error);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Listener> LISTENERS = new CopyOnWriteArraySet<>();
    private static volatile Status current = Status.IDLE;

    /** The device sound riding along with the share. */
    enum Audio {
        /** Not shared (turned off before sharing, Android 9, or the device refused capture). */
        NONE,
        ON,
        MUTED,
    }

    private static volatile Audio audio = Audio.NONE;

    static Audio audio() {
        return audio;
    }

    /** Changes the audio mode and tells listeners (with the current status, no error). */
    static void setAudio(Audio next) {
        audio = next;
        Status status = current;
        MAIN.post(() -> {
            for (Listener listener : LISTENERS) listener.onShareState(status, null);
        });
    }

    /** The running share's picture, for the PiP preview. */
    interface Preview {
        /** The GL context the shared frames live in (null once the share is shutting down). */
        @Nullable
        org.webrtc.EglBase.Context eglContext();

        /** Where to copy the shared frames to, or null to stop. Any thread. */
        void setPreviewSink(@Nullable org.webrtc.VideoSink sink);
    }

    private static volatile Preview preview;

    /** The running share's picture, or null when nothing is shared. */
    @Nullable
    static Preview preview() {
        return preview;
    }

    static void setPreview(Preview next) {
        preview = next;
    }

    /** Clears the preview if it is still {@code owner}'s. */
    static void clearPreview(Preview owner) {
        if (preview == owner) preview = null;
    }

    private ShareState() {}

    static Status get() {
        return current;
    }

    static boolean isActive() {
        return current != Status.IDLE;
    }

    static void set(Status status, @Nullable String error) {
        current = status;
        if (status == Status.IDLE) audio = Audio.NONE;
        MAIN.post(() -> {
            for (Listener listener : LISTENERS) listener.onShareState(status, error);
        });
    }

    /** Adds the listener and tells it the current status (without a past error). */
    static void addListener(Listener listener) {
        LISTENERS.add(listener);
        MAIN.post(() -> {
            if (LISTENERS.contains(listener)) listener.onShareState(current, null);
        });
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }
}
