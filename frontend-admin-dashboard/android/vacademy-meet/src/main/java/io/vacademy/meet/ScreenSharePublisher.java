package io.vacademy.meet;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.DataChannel;
import org.webrtc.DefaultVideoDecoderFactory;
import org.webrtc.EglBase;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStream;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.RtpParameters;
import org.webrtc.RtpReceiver;
import org.webrtc.RtpSender;
import org.webrtc.RtpTransceiver;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.VideoSource;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;
import org.webrtc.VideoTrack;
import org.webrtc.audio.JavaAudioDeviceModule;

/**
 * Publishes the screen into the teacher's BBB class as a normal screen share: the same
 * bbb-webrtc-sfu WebSocket signalling and WebRTC media the HTML5 client uses for a laptop share,
 * so students see it in the screen-share area and bbb-webrtc-recorder records it.
 *
 * All state lives on one worker thread; the listener is called on the main thread, once, when the
 * share is live and once when it has stopped (with an error message when it failed).
 */
final class ScreenSharePublisher implements ShareState.Preview {

    interface Listener {
        void onLive(ScreenSharePublisher source);

        void onStopped(ScreenSharePublisher source, @Nullable String error);
    }

    private static final String TAG = "VacademyMeet";
    /**
     * Long side of the sent picture. Many Android devices (MediaTek) have no hardware VP8 encoder, so
     * libvpx encodes on the CPU: at 1920 a phone needed ~35 ms a frame and the share stuttered. 1280
     * (e.g. 576x1280 on a phone, 1280x800 on a tablet) is ~2x cheaper and still sharp for text.
     */
    private static final int MAX_LONG_SIDE = 1280;
    /**
     * BBB's browser constraints ask for 5-10 fps, which looks jerky when a teacher scrolls a PDF or
     * writes on a tablet. 15 fps stays well inside the 1.5 Mbps budget for screen content.
     */
    private static final int MAX_FPS = 15;
    /** The PiP preview's copy: small and slower than the share, it only has to be recognisable. */
    private static final int PREVIEW_MAX_SIDE = 640;
    private static final long PREVIEW_MIN_INTERVAL_NS = 100_000_000L; // 10 fps
    /**
     * Ceiling for the share. The server only forwards video (no transcoding), so its cost is this
     * bitrate times the number of students. A laptop share may use 1500 kbps for up to 2560x1600;
     * 576x1280 needs far less, so 1000 kbps keeps text sharp and cuts the server's egress by a third.
     */
    private static final int BITRATE_KBPS = 1000;
    /** WebRTC otherwise starts near 300 kbps and ramps up, so the first seconds of a share look poor. */
    private static final int START_BITRATE_KBPS = 800;
    private static final int MIN_BITRATE_KBPS = 300;
    private static final long PING_INTERVAL_MS = 15_000;
    private static final long START_TIMEOUT_MS = 30_000;
    /**
     * Android draws a new frame only when the screen changes. A still screen (a slide being talked
     * through) would send nothing, and bbb-webrtc-sfu stops a share whose media stops flowing, so
     * the last frame is repeated at least this often.
     */
    private static final long REPEAT_FRAME_MS = 1_000;
    /** One log line with what the encoder actually sends, for support ("students see nothing"). */
    private static final long STATS_INTERVAL_MS = 10_000;
    /** Sound shared with the screen: what other apps play (Android 10+), 48 kHz mono 16-bit. */
    private static final int AUDIO_SAMPLE_RATE = 48_000;
    private static final Object FACTORY_INIT_LOCK = new Object();
    private static boolean factoryInitialized;

    private final Context context;
    private final MeetSession session;
    private final int permissionResultCode;
    private final Intent permissionData;
    private final Listener listener;
    /** The teacher's choice in the share sheet. */
    private final boolean shareAudio;
    /** Mute / unmute the shared sound without renegotiating (silence goes out as DTX). */
    private volatile boolean audioMuted;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "VacademyMeetShare"));
    private final OkHttpClient http = new OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build();

    // --- worker-thread state ---------------------------------------------------------------------
    private boolean finished;
    private boolean live;
    private boolean answerApplied;
    private boolean iceConnected;
    private BbbApi.SessionInfo info;
    private EglBase egl;
    private JavaAudioDeviceModule audioModule;
    private PeerConnectionFactory factory;
    private PeerConnection peer;
    private SurfaceTextureHelper textureHelper;
    private VideoSource videoSource;
    private VideoTrack videoTrack;
    private org.webrtc.AudioSource audioSource;
    private org.webrtc.AudioTrack audioTrack;
    /** Other apps' playback (AudioPlaybackCapture); read by the audio module's callback thread. */
    private volatile android.media.AudioRecord playbackAudio;
    private byte[] audioScratch = new byte[0];
    private final java.util.concurrent.atomic.AtomicLong audioCallbacks = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong audioBytesCaptured = new java.util.concurrent.atomic.AtomicLong();
    private volatile String audioCallbackShape = "";
    private ScreenCaptureSource capturer;
    private WebSocket socket;
    private ScheduledFuture<?> pingTask;
    private ScheduledFuture<?> startTimeout;
    private ScheduledFuture<?> repeatFrameTask;
    private ScheduledFuture<?> statsTask;
    /** The PiP preview (MeetActivity's renderer); fed from the capture thread. */
    private volatile VideoSink previewSink;
    private volatile EglBase.Context previewEgl;
    private long lastPreviewNs;
    /**
     * Gives the preview its OWN small CPU copy of each frame (<= 640 px, <= 10 fps). Handing it the
     * capture frame itself pins the one capture texture whenever the PiP window is not drawing
     * (moved, resized, stashed), and the capturer then stops feeding the ENCODER too: the class
     * saw a 10 s freeze. A copy is released here, before returning, so the share never waits.
     */
    private final VideoSink previewRelay = frame -> {
        VideoSink sink = previewSink;
        if (sink == null) return;
        long now = System.nanoTime();
        if (now - lastPreviewNs < PREVIEW_MIN_INTERVAL_NS) return;
        lastPreviewNs = now;
        VideoFrame.Buffer buffer = frame.getBuffer();
        int width = buffer.getWidth();
        int height = buffer.getHeight();
        float scale = Math.min(1f, (float) PREVIEW_MAX_SIDE / Math.max(width, height));
        int scaledWidth = Math.max(2, Math.round(width * scale) & ~1);
        int scaledHeight = Math.max(2, Math.round(height * scale) & ~1);
        VideoFrame.Buffer scaled = buffer.cropAndScale(0, 0, width, height, scaledWidth, scaledHeight);
        VideoFrame.I420Buffer copy;
        try {
            copy = scaled.toI420();
        } finally {
            scaled.release();
        }
        if (copy == null) return;
        VideoFrame preview = new VideoFrame(copy, frame.getRotation(), frame.getTimestampNs());
        try {
            sink.onFrame(preview);
        } finally {
            preview.release();
        }
    };
    private DisplayManager.DisplayListener displayListener;
    private final List<IceCandidate> pendingRemoteCandidates = new ArrayList<>();

    ScreenSharePublisher(Context context, MeetSession session, int permissionResultCode, Intent permissionData, boolean shareAudio, Listener listener) {
        this.shareAudio = shareAudio;
        this.context = context.getApplicationContext();
        this.session = session;
        this.permissionResultCode = permissionResultCode;
        this.permissionData = permissionData;
        this.listener = listener;
    }

    void start() {
        post(() -> {
            try {
                BbbApi api = new BbbApi(http, session);
                info = api.fetchSessionInfo();
                List<PeerConnection.IceServer> iceServers = api.fetchIceServers();
                createPeerConnection(iceServers);
                startCapture();
                openSocket();
                startTimeout = worker.schedule(
                    () -> {
                        if (!live) fail(R.string.vacademy_meet_error_connect, null);
                    },
                    START_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS
                );
            } catch (Throwable t) {
                fail(R.string.vacademy_meet_error_connect, t);
            }
        });
    }

    /** Stops on request (no error shown). Safe to call more than once. */
    /** Flips the shared sound between on and muted. No-op when no sound is shared. */
    void toggleAudioMute() {
        if (playbackAudio == null) return;
        audioMuted = !audioMuted;
        ShareState.setAudio(audioMuted ? ShareState.Audio.MUTED : ShareState.Audio.ON);
    }

    @Override
    @Nullable
    public EglBase.Context eglContext() {
        return previewEgl;
    }

    @Override
    public void setPreviewSink(@Nullable VideoSink sink) {
        previewSink = sink;
    }

    void stop() {
        post(() -> {
            if (finished) return;
            shutdown();
            notifyStopped(null);
        });
    }

    // --- WebRTC ----------------------------------------------------------------------------------

    private void createPeerConnection(List<PeerConnection.IceServer> iceServers) {
        synchronized (FACTORY_INIT_LOCK) {
            if (!factoryInitialized) {
                PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
                factoryInitialized = true;
            }
        }
        egl = EglBase.create();
        // This audio module NEVER opens the microphone (the teacher's voice stays with the class
        // page). When the phone's sound is shared, its buffers are filled from playback capture.
        audioModule = JavaAudioDeviceModule.builder(context)
            .setSampleRate(AUDIO_SAMPLE_RATE)
            .setUseStereoInput(false)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setAudioBufferCallback(this::fillSharedAudio)
            .createAudioDeviceModule();
        audioModule.setAudioRecordEnabled(false);
        factory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioModule)
            .setVideoEncoderFactory(new Vp8OnlyEncoderFactory(egl.getEglBaseContext()))
            .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext()))
            .createPeerConnectionFactory();

        PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(iceServers);
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        config.bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE;
        config.rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE;
        config.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE;
        peer = factory.createPeerConnection(config, new PeerObserver());
        if (peer == null) throw new IllegalStateException("createPeerConnection returned null");
    }

    private void startCapture() {
        CaptureSize size = captureSize();
        textureHelper = SurfaceTextureHelper.create("VacademyMeetCapture", egl.getEglBaseContext());
        // Motion mode, not screen-content mode: libvpx's screencast layers drop frames hard to keep
        // text crisp, which made scrolling and videos stutter on CPU-encoded phones. BALANCED (below)
        // keeps the frame rate and gives up a little sharpness only under pressure.
        videoSource = factory.createVideoSource(/* isScreencast */ false);
        capturer = new ScreenCaptureSource(
            permissionResultCode,
            permissionData,
            size.densityDpi,
            // The teacher (or the system) ended the projection from outside the app.
            () -> post(() -> {
                if (finished) return;
                shutdown();
                notifyStopped(null);
            })
        );
        capturer.initialize(textureHelper, context, videoSource.getCapturerObserver());
        capturer.startCapture(size.width, size.height, MAX_FPS);
        videoSource.adaptOutputFormat(Math.max(size.width, size.height), Math.min(size.width, size.height), MAX_FPS);
        videoTrack = factory.createVideoTrack("screenshare", videoSource);
        // The PiP preview copies these frames on the device only; nothing extra goes to the server.
        videoTrack.addSink(previewRelay);
        previewEgl = egl.getEglBaseContext();
        ShareState.setPreview(this);
        // Audio BEFORE video: bbb-webrtc-sfu writes its answer as audio then video (the order a
        // browser's getDisplayMedia stream gives), and WebRTC rejects an answer whose m-lines are
        // in a different order from the offer's.
        addSharedAudio();
        SurfaceTextureHelper frames = textureHelper;
        repeatFrameTask = worker.scheduleWithFixedDelay(frames::forceFrame, REPEAT_FRAME_MS, REPEAT_FRAME_MS, TimeUnit.MILLISECONDS);

        RtpTransceiver transceiver = peer.addTransceiver(
            videoTrack,
            new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, Collections.singletonList("screenshare"))
        );
        RtpSender sender = transceiver.getSender();
        RtpParameters parameters = sender.getParameters();
        // Teaching content (slides, PDFs, handwriting) must stay sharp: under bandwidth pressure drop
        // frames, never resolution. (BALANCED fell to 288x640 on a ~600 kbps uplink and blurred the
        // text; the earlier stutter came from CPU starvation, fixed in fillSharedAudio.)
        parameters.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION;
        for (RtpParameters.Encoding encoding : parameters.encodings) {
            encoding.maxBitrateBps = BITRATE_KBPS * 1000;
            encoding.maxFramerate = MAX_FPS;
        }
        sender.setParameters(parameters);
        peer.setBitrate(MIN_BITRATE_KBPS * 1000, START_BITRATE_KBPS * 1000, BITRATE_KBPS * 1000);

        watchRotation();
    }

    /**
     * Adds the phone's sound (videos, other apps) to the share, Android 10+. Excludes this app's own
     * audio, so students never hear the class played back to them. Any failure leaves a video-only
     * share, as before.
     */
    private void addSharedAudio() {
        if (!shareAudio || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return;
        android.media.projection.MediaProjection projection = capturer == null ? null : capturer.projection();
        if (projection == null) return;
        try {
            android.media.AudioPlaybackCaptureConfiguration config = new android.media.AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(android.media.AudioAttributes.USAGE_GAME)
                .addMatchingUsage(android.media.AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(android.os.Process.myUid())
                .build();
            android.media.AudioFormat format = new android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(android.media.AudioFormat.CHANNEL_IN_MONO)
                .build();
            int minBuffer = android.media.AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                android.media.AudioFormat.CHANNEL_IN_MONO,
                android.media.AudioFormat.ENCODING_PCM_16BIT
            );
            @SuppressWarnings("MissingPermission")
            android.media.AudioRecord record = new android.media.AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(minBuffer, AUDIO_SAMPLE_RATE / 5 * 2)) // >= 200 ms
                .setAudioPlaybackCaptureConfig(config)
                .build();
            record.startRecording();
            playbackAudio = record;

            MediaConstraints raw = new MediaConstraints();
            // Music and video sound: no voice processing (it would pump and cut it).
            for (String key : new String[] { "googEchoCancellation", "googAutoGainControl", "googNoiseSuppression", "googHighpassFilter" }) {
                raw.mandatory.add(new MediaConstraints.KeyValuePair(key, "false"));
            }
            audioSource = factory.createAudioSource(raw);
            audioTrack = factory.createAudioTrack("screenshare-audio", audioSource);
            peer.addTransceiver(
                audioTrack,
                new RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.SEND_ONLY, Collections.singletonList("screenshare"))
            );
            Log.i(TAG, "Sharing the device's sound with the screen");
            ShareState.setAudio(ShareState.Audio.ON);
        } catch (Exception e) {
            Log.w(TAG, "Phone sound not shared (video only)", e);
            releasePlaybackAudio();
            audioTrack = null;
            audioSource = null;
        }
    }

    /**
     * Audio module callback: fill its buffer with captured playback. With the microphone disabled
     * the module's thread is NOT paced by any device, so this callback paces it: a blocking read of
     * playback capture (which delivers real-time data, silence included), or a sleep of the same
     * length when there is no capture. Without that the thread spins and starves the video encoder.
     */
    private long fillSharedAudio(java.nio.ByteBuffer buffer, int audioFormat, int channelCount, int sampleRate, int bytesFromMic, long captureTimeNs) {
        // With the microphone disabled the module reports 0 bytes read but still sends the whole
        // buffer (10 ms of audio), so fill all of it.
        int bytes = bytesFromMic > 0 ? bytesFromMic : buffer.capacity();
        android.media.AudioRecord record = playbackAudio;
        if (audioScratch.length < bytes) audioScratch = new byte[bytes];
        audioCallbacks.incrementAndGet();
        audioCallbackShape = "bytes=" + bytes + " rate=" + sampleRate + " ch=" + channelCount + " fmt=" + audioFormat;
        int read = 0;
        if (record != null) {
            int got = record.read(audioScratch, 0, bytes, android.media.AudioRecord.READ_BLOCKING);
            if (got > 0) {
                read = got;
                audioBytesCaptured.addAndGet(got);
            }
        }
        if (read <= 0) {
            long frameBytes = 2L * Math.max(1, channelCount);
            long sleepMs = bytes * 1000L / (frameBytes * Math.max(8000, sampleRate));
            try {
                Thread.sleep(Math.max(1, sleepMs));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        // Muted: keep reading (that paces the thread) but send silence.
        if (audioMuted) read = 0;
        if (read < bytes) java.util.Arrays.fill(audioScratch, Math.max(0, read), bytes, (byte) 0);
        java.nio.ByteBuffer target = buffer.duplicate();
        target.clear();
        target.put(audioScratch, 0, Math.min(bytes, target.remaining()));
        return captureTimeNs;
    }

    private void releasePlaybackAudio() {
        android.media.AudioRecord record = playbackAudio;
        playbackAudio = null;
        if (record == null) return;
        try {
            record.stop();
        } catch (Exception ignored) {
            // already stopped
        }
        record.release();
    }

    private static final class CaptureSize {
        final int width;
        final int height;
        final int densityDpi;

        CaptureSize(int width, int height, int densityDpi) {
            this.width = width;
            this.height = height;
            this.densityDpi = densityDpi;
        }
    }

    @SuppressWarnings("deprecation")
    private CaptureSize captureSize() {
        DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        Display display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        double scale = Math.min(1.0, MAX_LONG_SIDE / (double) Math.max(metrics.widthPixels, metrics.heightPixels));
        return new CaptureSize(even(metrics.widthPixels * scale), even(metrics.heightPixels * scale), metrics.densityDpi);
    }

    private static int even(double value) {
        int rounded = (int) Math.round(value);
        return Math.max(2, rounded - (rounded % 2));
    }

    /** Portrait ↔ landscape swaps the screen's size; the virtual display follows it. */
    private void watchRotation() {
        DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
        displayListener = new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int displayId) {}

            @Override
            public void onDisplayRemoved(int displayId) {}

            @Override
            public void onDisplayChanged(int displayId) {
                if (displayId != Display.DEFAULT_DISPLAY) return;
                post(() -> {
                    if (finished || capturer == null) return;
                    CaptureSize size = captureSize();
                    capturer.resize(size.width, size.height, size.densityDpi);
                });
            }
        };
        displays.registerDisplayListener(displayListener, main);
    }

    // --- signalling ------------------------------------------------------------------------------

    private void openSocket() {
        Request.Builder request = new Request.Builder()
            .url("wss://" + session.host + "/bbb-webrtc-sfu?sessionToken=" + session.sessionToken)
            .header("Origin", session.origin());
        if (!session.cookie.isEmpty()) request.header("Cookie", session.cookie);
        if (!session.userAgent.isEmpty()) request.header("User-Agent", session.userAgent);
        OkHttpClient socketClient = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build();
        socket = socketClient.newWebSocket(request.build(), new SocketListener());
    }

    private final class SocketListener extends WebSocketListener {

        @Override
        public void onOpen(WebSocket webSocket, Response response) {
            post(() -> {
                if (finished || webSocket != socket) return;
                createOffer();
                pingTask = worker.scheduleWithFixedDelay(
                    () -> send(SfuMessages.ping()),
                    PING_INTERVAL_MS,
                    PING_INTERVAL_MS,
                    TimeUnit.MILLISECONDS
                );
            });
        }

        @Override
        public void onMessage(WebSocket webSocket, String text) {
            post(() -> {
                if (!finished && webSocket == socket) handleMessage(text);
            });
        }

        @Override
        public void onClosing(WebSocket webSocket, int code, String reason) {
            webSocket.close(1000, null);
            onGone(webSocket, null);
        }

        @Override
        public void onFailure(WebSocket webSocket, Throwable t, @Nullable Response response) {
            onGone(webSocket, t);
        }

        private void onGone(WebSocket webSocket, @Nullable Throwable t) {
            post(() -> {
                if (finished || webSocket != socket) return;
                fail(live ? R.string.vacademy_meet_error_lost : R.string.vacademy_meet_error_connect, t);
            });
        }
    }

    private void createOffer() {
        peer.createOffer(
            new SdpAdapter() {
                @Override
                public void onCreateSuccess(SessionDescription created) {
                    post(() -> {
                        if (finished) return;
                        SessionDescription offer = new SessionDescription(created.type, withOpusDtx(created.description));
                        peer.setLocalDescription(
                            new SdpAdapter() {
                                @Override
                                public void onSetSuccess() {
                                    post(() -> {
                                        if (!finished) sendStart(offer.description);
                                    });
                                }

                                @Override
                                public void onSetFailure(String error) {
                                    post(() -> fail(R.string.vacademy_meet_error_connect, new IllegalStateException(error)));
                                }
                            },
                            offer
                        );
                    });
                }

                @Override
                public void onCreateFailure(String error) {
                    post(() -> fail(R.string.vacademy_meet_error_connect, new IllegalStateException(error)));
                }
            },
            new MediaConstraints()
        );
    }

    /**
     * Sent right after setLocalDescription, without waiting for or trickling our ICE candidates:
     * the BBB client does the same (signalCandidates: false). mediasoup is ICE-lite, so its
     * answer carries the server's candidates and it learns ours from our connectivity checks.
     */
    /**
     * Opus DTX for the shared sound: while nothing plays, the encoder sends almost nothing, so the
     * server forwards almost nothing to each student. Applied to the offer and the server's answer
     * (the answer is what our encoder obeys). Video-only descriptions are returned unchanged.
     */
    static String withOpusDtx(String sdp) {
        java.util.regex.Matcher opus = java.util.regex.Pattern.compile("a=rtpmap:(\\d+) opus/48000").matcher(sdp);
        if (!opus.find()) return sdp;
        String fmtp = "a=fmtp:" + opus.group(1) + " ";
        StringBuilder out = new StringBuilder();
        for (String line : sdp.split("\r\n", -1)) {
            if (out.length() > 0) out.append("\r\n");
            out.append(line.startsWith(fmtp) && !line.contains("usedtx=") ? line + ";usedtx=1" : line);
        }
        return out.toString();
    }

    private void sendStart(String sdpOffer) {
        send(SfuMessages.start(info, sdpOffer, BITRATE_KBPS, audioTrack != null));
    }

    private void handleMessage(String text) {
        JSONObject message;
        try {
            message = new JSONObject(text);
        } catch (JSONException e) {
            return;
        }
        String id = message.optString("id");
        if (!"pong".equals(id)) Log.i(TAG, "SFU → " + id + ("error".equals(id) || "stopSharing".equals(id) ? " " + text : ""));
        switch (id) {
            case "startResponse":
                if (!"accepted".equalsIgnoreCase(message.optString("response"))) {
                    fail(R.string.vacademy_meet_error_rejected, new IllegalStateException("startResponse " + text));
                    return;
                }
                applyAnswer(message.optString("sdpAnswer"));
                break;
            case "iceCandidate":
                IceCandidate candidate = SfuMessages.remoteCandidate(message.optJSONObject("candidate"));
                if (candidate == null) return;
                if (answerApplied) {
                    peer.addIceCandidate(candidate);
                } else {
                    pendingRemoteCandidates.add(candidate);
                }
                break;
            case "playStart":
                goLive();
                break;
            case "playStop":
            case "stopSharing":
                // stopSharing: the SFU saw no media for too long (code 2211) or ended the share.
                fail(live ? R.string.vacademy_meet_error_lost : R.string.vacademy_meet_error_connect, new IllegalStateException(text));
                break;
            case "error":
                fail(R.string.vacademy_meet_error_rejected, new IllegalStateException("SFU error " + text));
                break;
            default:
                // pong and anything informational.
                break;
        }
    }

    private void applyAnswer(String sdp) {
        if (sdp == null || sdp.isEmpty()) {
            fail(R.string.vacademy_meet_error_rejected, new IllegalStateException("startResponse without sdpAnswer"));
            return;
        }
        peer.setRemoteDescription(
            new SdpAdapter() {
                @Override
                public void onSetSuccess() {
                    post(() -> {
                        if (finished) return;
                        answerApplied = true;
                        for (IceCandidate candidate : pendingRemoteCandidates) peer.addIceCandidate(candidate);
                        pendingRemoteCandidates.clear();
                        if (iceConnected) goLive();
                    });
                }

                @Override
                public void onSetFailure(String error) {
                    post(() -> fail(R.string.vacademy_meet_error_rejected, new IllegalStateException(error)));
                }
            },
            // DTX must be in the ANSWER: libwebrtc configures our Opus encoder from the remote side's
            // fmtp, so this is what makes the shared sound go quiet on the wire during silence.
            new SessionDescription(SessionDescription.Type.ANSWER, withOpusDtx(sdp))
        );
    }

    private void goLive() {
        if (live || finished) return;
        live = true;
        if (startTimeout != null) startTimeout.cancel(false);
        statsTask = worker.scheduleWithFixedDelay(this::logStats, 2_000, STATS_INTERVAL_MS, TimeUnit.MILLISECONDS);
        main.post(() -> listener.onLive(this));
    }

    private void logStats() {
        PeerConnection current = peer;
        if (finished || current == null) return;
        current.getStats(report -> {
            java.util.Map<String, org.webrtc.RTCStats> all = report.getStatsMap();
            for (org.webrtc.RTCStats stats : all.values()) {
                java.util.Map<String, Object> m = stats.getMembers();
                if ("outbound-rtp".equals(stats.getType()) && "video".equals(String.valueOf(m.get("kind")))) {
                    double encodeMs = number(m.get("totalEncodeTime")) * 1000 / Math.max(1, number(m.get("framesEncoded")));
                    Log.i(
                        TAG,
                        "Share stats: frames=" + m.get("framesEncoded") + " sent=" + m.get("bytesSent") + "B size=" +
                        m.get("frameWidth") + "x" + m.get("frameHeight") + " fps=" + m.get("framesPerSecond") +
                        " encodeMs=" + String.format(java.util.Locale.ROOT, "%.1f", encodeMs) +
                        " encoder=" + m.get("encoderImplementation") + " limit=" + m.get("qualityLimitationReason") +
                        " nack=" + m.get("nackCount") + " pli=" + m.get("pliCount") + " resent=" + m.get("retransmittedPacketsSent") +
                        " keyframes=" + m.get("keyFramesEncoded") + " target=" + m.get("targetBitrate")
                    );
                } else if ("outbound-rtp".equals(stats.getType()) && "audio".equals(String.valueOf(m.get("kind")))) {
                    android.media.AudioRecord record = playbackAudio;
                    Log.i(
                        TAG,
                        "Share audio: sent=" + m.get("bytesSent") + "B packets=" + m.get("packetsSent") + " callbacks=" + audioCallbacks.get() +
                        " captured=" + audioBytesCaptured.get() + "B " + audioCallbackShape +
                        " recordState=" + (record == null ? "none" : String.valueOf(record.getRecordingState()))
                    );
                } else if ("media-source".equals(stats.getType()) && "audio".equals(String.valueOf(m.get("kind")))) {
                    Log.i(TAG, "Share audio level: " + m.get("audioLevel") + " energy=" + m.get("totalAudioEnergy"));
                } else if ("remote-inbound-rtp".equals(stats.getType()) && "video".equals(String.valueOf(m.get("kind")))) {
                    Log.i(TAG, "Share network: rtt=" + m.get("roundTripTime") + "s lost=" + m.get("packetsLost") + " fractionLost=" + m.get("fractionLost") + " jitter=" + m.get("jitter"));
                } else if ("candidate-pair".equals(stats.getType()) && Boolean.TRUE.equals(m.get("nominated")) && "succeeded".equals(String.valueOf(m.get("state")))) {
                    Log.i(TAG, "Share path: rtt=" + m.get("currentRoundTripTime") + "s outBitrate=" + m.get("availableOutgoingBitrate"));
                }
            }
        });
    }

    private static double number(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : 0;
    }

    private void send(JSONObject message) {
        WebSocket current = socket;
        if (current != null && message != null) current.send(message.toString());
    }

    private final class PeerObserver implements PeerConnection.Observer {

        @Override
        public void onIceCandidate(IceCandidate candidate) {
            // Not signalled; see sendStart.
        }

        @Override
        public void onIceConnectionChange(PeerConnection.IceConnectionState state) {
            post(() -> {
                if (finished) return;
                switch (state) {
                    case CONNECTED:
                    case COMPLETED:
                        iceConnected = true;
                        if (answerApplied) goLive();
                        break;
                    case FAILED:
                        fail(live ? R.string.vacademy_meet_error_lost : R.string.vacademy_meet_error_connect, null);
                        break;
                    default:
                        break;
                }
            });
        }

        @Override
        public void onSignalingChange(PeerConnection.SignalingState state) {}

        @Override
        public void onIceConnectionReceivingChange(boolean receiving) {}

        @Override
        public void onIceGatheringChange(PeerConnection.IceGatheringState state) {}

        @Override
        public void onIceCandidatesRemoved(IceCandidate[] candidates) {}

        @Override
        public void onAddStream(MediaStream stream) {}

        @Override
        public void onRemoveStream(MediaStream stream) {}

        @Override
        public void onDataChannel(DataChannel channel) {}

        @Override
        public void onRenegotiationNeeded() {}

        @Override
        public void onAddTrack(RtpReceiver receiver, MediaStream[] streams) {}
    }

    private abstract static class SdpAdapter implements SdpObserver {

        @Override
        public void onCreateSuccess(SessionDescription description) {}

        @Override
        public void onSetSuccess() {}

        @Override
        public void onCreateFailure(String error) {}

        @Override
        public void onSetFailure(String error) {}
    }

    // --- teardown --------------------------------------------------------------------------------

    private void fail(int messageRes, @Nullable Throwable cause) {
        if (finished) return;
        Log.w(TAG, "Screen share stopped: " + context.getString(messageRes), cause);
        shutdown();
        notifyStopped(context.getString(messageRes));
    }

    private void notifyStopped(@Nullable String error) {
        main.post(() -> listener.onStopped(this, error));
        worker.shutdown();
    }

    /** Releases everything, in the order libwebrtc expects. Worker thread only. */
    private void shutdown() {
        finished = true;
        ShareState.clearPreview(this);
        previewSink = null;
        previewEgl = null;
        if (pingTask != null) pingTask.cancel(false);
        if (startTimeout != null) startTimeout.cancel(false);
        if (repeatFrameTask != null) repeatFrameTask.cancel(false);
        if (statsTask != null) statsTask.cancel(false);
        if (displayListener != null) {
            DisplayManager displays = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            displays.unregisterDisplayListener(displayListener);
            displayListener = null;
        }
        // There is no "stop" message: closing the socket is how the BBB client ends a share, and the
        // SFU then tears it down and tells the class it stopped.
        WebSocket closing = socket;
        socket = null;
        if (closing != null) closing.close(1000, null);
        quietly(this::releasePlaybackAudio);
        quietly(() -> {
            if (capturer != null) capturer.stopCapture();
        });
        quietly(() -> {
            if (peer != null) peer.dispose();
        });
        quietly(() -> {
            if (videoTrack != null) videoTrack.dispose();
        });
        quietly(() -> {
            if (audioTrack != null) audioTrack.dispose();
        });
        quietly(() -> {
            if (audioSource != null) audioSource.dispose();
        });
        quietly(() -> {
            if (capturer != null) capturer.dispose();
        });
        quietly(() -> {
            if (videoSource != null) videoSource.dispose();
        });
        quietly(() -> {
            if (textureHelper != null) textureHelper.dispose();
        });
        quietly(() -> {
            if (factory != null) factory.dispose();
        });
        quietly(() -> {
            if (audioModule != null) audioModule.release();
        });
        quietly(() -> {
            if (egl != null) egl.release();
        });
        peer = null;
        videoTrack = null;
        audioTrack = null;
        audioSource = null;
        capturer = null;
        videoSource = null;
        textureHelper = null;
        factory = null;
        audioModule = null;
        egl = null;
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void quietly(Step step) {
        try {
            step.run();
        } catch (Exception e) {
            Log.d(TAG, "teardown step failed", e);
        }
    }

    /** Runs on the worker; late callbacks after shutdown are dropped. */
    private void post(Runnable task) {
        try {
            worker.execute(task);
        } catch (RejectedExecutionException ignored) {
            // Already shut down.
        }
    }
}
