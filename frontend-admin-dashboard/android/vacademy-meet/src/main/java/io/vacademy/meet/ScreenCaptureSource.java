package io.vacademy.meet;

import android.content.Context;
import android.content.Intent;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.view.Surface;
import org.webrtc.CapturerObserver;
import org.webrtc.SurfaceTextureHelper;
import org.webrtc.ThreadUtils;
import org.webrtc.VideoCapturer;
import org.webrtc.VideoFrame;
import org.webrtc.VideoSink;

/**
 * Screen frames for WebRTC from Android's MediaProjection, through a VirtualDisplay drawn into
 * WebRTC's SurfaceTexture.
 *
 * Like org.webrtc.ScreenCapturerAndroid, except that a size change (the tablet rotating) RESIZES
 * the existing VirtualDisplay. Android 14 allows one createVirtualDisplay per projection grant, so
 * re-creating it the way ScreenCapturerAndroid.changeCaptureFormat does would end the share.
 */
final class ScreenCaptureSource implements VideoCapturer, VideoSink {

    interface StopListener {
        /** The system or the user ended the projection (e.g. from the status-bar chip). */
        void onProjectionStopped();
    }

    private final Intent permissionData;
    private final int permissionResultCode;
    private final StopListener stopListener;

    private SurfaceTextureHelper textureHelper;
    private Context context;
    private CapturerObserver observer;
    private MediaProjection projection;
    private VirtualDisplay display;
    private int width;
    private int height;
    private int densityDpi;
    private boolean disposed;

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            stopListener.onProjectionStopped();
        }
    };

    ScreenCaptureSource(int permissionResultCode, Intent permissionData, int densityDpi, StopListener stopListener) {
        this.permissionResultCode = permissionResultCode;
        this.permissionData = permissionData;
        this.densityDpi = densityDpi;
        this.stopListener = stopListener;
    }

    @Override
    public synchronized void initialize(SurfaceTextureHelper textureHelper, Context context, CapturerObserver observer) {
        this.textureHelper = textureHelper;
        this.context = context;
        this.observer = observer;
    }

    @Override
    public synchronized void startCapture(int width, int height, int ignoredFramerate) {
        if (disposed) throw new IllegalStateException("Capturer is disposed");
        this.width = width;
        this.height = height;
        MediaProjectionManager manager = (MediaProjectionManager) context.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = manager.getMediaProjection(permissionResultCode, permissionData);
        if (projection == null) throw new IllegalStateException("MediaProjection refused");
        // Android 14 requires the callback before createVirtualDisplay.
        projection.registerCallback(projectionCallback, textureHelper.getHandler());
        ThreadUtils.invokeAtFrontUninterruptibly(textureHelper.getHandler(), () -> {
            textureHelper.setTextureSize(this.width, this.height);
            display = projection.createVirtualDisplay(
                "VacademyMeetScreen",
                this.width,
                this.height,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                new Surface(textureHelper.getSurfaceTexture()),
                null,
                null
            );
        });
        observer.onCapturerStarted(true);
        textureHelper.startListening(this);
    }

    /** The running projection (null before start / after stop); playback-audio capture needs it. */
    synchronized MediaProjection projection() {
        return projection;
    }

    /** New frame size after a rotation; keeps the same VirtualDisplay. */
    synchronized void resize(int width, int height, int densityDpi) {
        if (disposed || display == null || (width == this.width && height == this.height)) return;
        this.width = width;
        this.height = height;
        this.densityDpi = densityDpi;
        ThreadUtils.invokeAtFrontUninterruptibly(textureHelper.getHandler(), () -> {
            textureHelper.setTextureSize(this.width, this.height);
            display.resize(this.width, this.height, this.densityDpi);
        });
    }

    @Override
    public synchronized void stopCapture() {
        if (textureHelper == null) return;
        ThreadUtils.invokeAtFrontUninterruptibly(textureHelper.getHandler(), () -> {
            textureHelper.stopListening();
            if (observer != null) observer.onCapturerStopped();
            if (display != null) {
                display.release();
                display = null;
            }
            if (projection != null) {
                projection.unregisterCallback(projectionCallback);
                projection.stop();
                projection = null;
            }
        });
    }

    @Override
    public void changeCaptureFormat(int width, int height, int framerate) {
        resize(width, height, densityDpi);
    }

    @Override
    public synchronized void dispose() {
        disposed = true;
    }

    /** False on purpose, like the video source: see ScreenSharePublisher.startCapture. */
    @Override
    public boolean isScreencast() {
        return false;
    }

    @Override
    public void onFrame(VideoFrame frame) {
        observer.onFrameCaptured(frame);
    }
}
