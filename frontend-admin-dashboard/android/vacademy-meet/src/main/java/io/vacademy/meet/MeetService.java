package io.vacademy.meet;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;

/**
 * Foreground service for the in-app class. Two jobs, one notification:
 *
 *  - Class: while the teacher's mic is on, a microphone-type foreground service keeps it working
 *    when they switch to another app (Android silences background apps' microphones otherwise).
 *    Chrome does the same for a browser tab with its "using your microphone" notification.
 *  - Share: the screen capture (mediaProjection type) and its WebRTC publish to bbb-webrtc-sfu.
 *
 * Started only from MeetActivity while it is on screen, as Android 12+ requires for both types.
 */
public class MeetService extends Service {

    private static final String TAG = "VacademyMeet";
    private static final String ACTION_CLASS_START = "io.vacademy.meet.CLASS_START";
    private static final String ACTION_SHARE_START = "io.vacademy.meet.SHARE_START";
    private static final String ACTION_SHARE_STOP = "io.vacademy.meet.SHARE_STOP";
    private static final String ACTION_SHARE_AUDIO_TOGGLE = "io.vacademy.meet.SHARE_AUDIO_TOGGLE";
    private static final String EXTRA_SHARE_AUDIO = "io.vacademy.meet.SHARE_AUDIO";
    private static final String EXTRA_RESULT_CODE = "io.vacademy.meet.RESULT_CODE";
    private static final String EXTRA_RESULT_DATA = "io.vacademy.meet.RESULT_DATA";
    private static final String CHANNEL_ID = "vacademy_meet";
    private static final int NOTIFICATION_ID = 41201;

    /** True between ACTION_CLASS_START and onDestroy: the teacher's mic is in use. */
    private boolean classActive;
    private ScreenSharePublisher publisher;

    // --- called by MeetActivity --------------------------------------------------------------------

    static void startClass(Context context) {
        if (!hasMicPermission(context)) return;
        start(context, new Intent(context, MeetService.class).setAction(ACTION_CLASS_START));
    }

    static void startShare(Context context, int resultCode, Intent resultData, MeetSession session, boolean shareAudio) {
        Intent intent = new Intent(context, MeetService.class)
            .setAction(ACTION_SHARE_START)
            .putExtra(EXTRA_RESULT_CODE, resultCode)
            .putExtra(EXTRA_RESULT_DATA, resultData)
            .putExtra(EXTRA_SHARE_AUDIO, shareAudio);
        session.writeTo(intent);
        ShareState.set(ShareState.Status.STARTING, null);
        start(context, intent);
    }

    /** Mute / unmute the device sound in a running share. */
    static void toggleShareAudio(Context context) {
        if (!ShareState.isActive()) return;
        try {
            context.startService(new Intent(context, MeetService.class).setAction(ACTION_SHARE_AUDIO_TOGGLE));
        } catch (Exception e) {
            Log.w(TAG, "Could not toggle the shared audio", e);
        }
    }

    static void stopShare(Context context) {
        if (!ShareState.isActive()) return;
        try {
            context.startService(new Intent(context, MeetService.class).setAction(ACTION_SHARE_STOP));
        } catch (Exception e) {
            Log.w(TAG, "Could not stop the share", e);
        }
    }

    /** Ends everything (the share too). Safe when nothing is running. */
    static void stopClass(Context context) {
        context.stopService(new Intent(context, MeetService.class));
    }

    private static void start(Context context, Intent intent) {
        try {
            ContextCompat.startForegroundService(context, intent);
        } catch (Exception e) {
            Log.w(TAG, "Could not start the live class service", e);
            if (ACTION_SHARE_START.equals(intent.getAction())) {
                ShareState.set(ShareState.Status.IDLE, context.getString(R.string.vacademy_meet_error_capture));
            }
        }
    }

    /** "Stop sharing" for the notification and the PiP window's controls. */
    static PendingIntent stopSharePendingIntent(Context context) {
        int immutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        return PendingIntent.getService(
            context,
            1,
            new Intent(context, MeetService.class).setAction(ACTION_SHARE_STOP),
            immutable | PendingIntent.FLAG_UPDATE_CURRENT
        );
    }

    private static boolean hasMicPermission(Context context) {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    // --- service -----------------------------------------------------------------------------------

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CLASS_START.equals(action)) {
            classActive = true;
            if (!enterForeground()) {
                classActive = false;
                stopIfIdle();
            }
        } else if (ACTION_SHARE_START.equals(action)) {
            startShare(intent);
        } else if (ACTION_SHARE_AUDIO_TOGGLE.equals(action)) {
            if (publisher != null) {
                publisher.toggleAudioMute();
                updateNotification();
            }
        } else if (ACTION_SHARE_STOP.equals(action)) {
            if (publisher != null) {
                publisher.stop();
            } else {
                ShareState.set(ShareState.Status.IDLE, null);
                stopIfIdle();
            }
        } else {
            // A restart without an intent: nothing to resume (the projection grant is single-use).
            stopIfIdle();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        classActive = false;
        if (publisher != null) {
            ScreenSharePublisher stopping = publisher;
            publisher = null;
            stopping.stop();
        }
        if (ShareState.isActive()) ShareState.set(ShareState.Status.IDLE, null);
        super.onDestroy();
    }

    private void startShare(Intent intent) {
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent.class);
        MeetSession session = MeetSession.readFrom(intent);
        if (resultData == null || session == null) {
            ShareState.set(ShareState.Status.IDLE, getString(R.string.vacademy_meet_error_capture));
            stopIfIdle();
            return;
        }
        if (publisher != null) {
            // One share at a time; the old one is finished before the new one takes the slot.
            ScreenSharePublisher old = publisher;
            publisher = null;
            old.stop();
        }
        boolean shareAudio = intent.getBooleanExtra(EXTRA_SHARE_AUDIO, true);
        ScreenSharePublisher next = new ScreenSharePublisher(getApplicationContext(), session, resultCode, resultData, shareAudio, new PublisherCallbacks());
        publisher = next;
        // Android 14+: the mediaProjection-type foreground service must be running before the
        // projection is created, which the publisher does after this returns.
        if (!enterForeground()) {
            publisher = null;
            ShareState.set(ShareState.Status.IDLE, getString(R.string.vacademy_meet_error_capture));
            stopIfIdle();
            return;
        }
        ShareState.set(ShareState.Status.STARTING, null);
        next.start();
    }

    private final class PublisherCallbacks implements ScreenSharePublisher.Listener {

        private ScreenSharePublisher owner() {
            return publisher;
        }

        @Override
        public void onLive(ScreenSharePublisher source) {
            if (source != owner()) return;
            ShareState.set(ShareState.Status.LIVE, null);
            updateNotification(); // adds the audio button once the sound is known to be shared
        }

        @Override
        public void onStopped(ScreenSharePublisher source, @Nullable String error) {
            if (source != owner()) return;
            publisher = null;
            ShareState.set(ShareState.Status.IDLE, error);
            if (classActive) {
                // Back to the class notification (microphone type only). If Android will not change
                // the type from the background, keep the current one and just swap the text.
                if (!enterForeground()) updateNotification();
            } else {
                stopIfIdle();
            }
        }
    }

    private void stopIfIdle() {
        if (classActive || publisher != null) return;
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** (Re)enters the foreground with the types the current jobs need. False when Android refuses. */
    private boolean enterForeground() {
        int types = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && publisher != null) {
            types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMicPermission(this)) {
            types |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && types == 0) {
            // Nothing this service may legally run for (no share, no microphone permission).
            return false;
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), types);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "startForeground refused", e);
            return false;
        }
    }

    private void updateNotification() {
        try {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification());
        } catch (SecurityException e) {
            // No notification permission: the foreground service keeps running without it.
        }
    }

    private Notification buildNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    new NotificationChannel(CHANNEL_ID, getString(R.string.vacademy_meet_channel_name), NotificationManager.IMPORTANCE_LOW)
                );
            }
        }
        int immutable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.vacademy_meet_ic_share)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE);

        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch != null) {
            // Brings the app's task (with the class on top) back to the front.
            launch.setPackage(getPackageName());
            builder.setContentIntent(PendingIntent.getActivity(this, 0, launch, immutable | PendingIntent.FLAG_UPDATE_CURRENT));
        }

        if (publisher != null) {
            PendingIntent stop = stopSharePendingIntent(this);
            builder
                .setContentTitle(getString(R.string.vacademy_meet_notification_sharing))
                .setContentText(getString(R.string.vacademy_meet_notification_sharing_text))
                .addAction(0, getString(R.string.vacademy_meet_notification_stop), stop);
            ShareState.Audio audio = ShareState.audio();
            if (audio != ShareState.Audio.NONE) {
                int immutable2 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
                PendingIntent toggle = PendingIntent.getService(
                    this,
                    2,
                    new Intent(this, MeetService.class).setAction(ACTION_SHARE_AUDIO_TOGGLE),
                    immutable2 | PendingIntent.FLAG_UPDATE_CURRENT
                );
                builder.addAction(
                    0,
                    getString(audio == ShareState.Audio.MUTED ? R.string.vacademy_meet_notification_unmute_audio : R.string.vacademy_meet_notification_mute_audio),
                    toggle
                );
            }
        } else {
            builder.setContentTitle(getString(R.string.vacademy_meet_notification_class));
        }
        return builder.build();
    }
}
