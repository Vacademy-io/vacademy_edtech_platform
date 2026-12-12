package io.vacademy.meet;

import java.util.ArrayList;
import java.util.List;
import org.webrtc.DefaultVideoEncoderFactory;
import org.webrtc.EglBase;
import org.webrtc.VideoCodecInfo;
import org.webrtc.VideoEncoder;
import org.webrtc.VideoEncoderFactory;

/**
 * Offers VP8 only (hardware where the device has it, else libvpx). Browser screen shares reach
 * bbb-webrtc-sfu as VP8 and the recorder writes them to WebM, so the app's share uses the same
 * codec and lands in recordings exactly like a laptop share.
 */
final class Vp8OnlyEncoderFactory implements VideoEncoderFactory {

    private final DefaultVideoEncoderFactory inner;

    Vp8OnlyEncoderFactory(EglBase.Context eglContext) {
        inner = new DefaultVideoEncoderFactory(eglContext, /* enableIntelVp8Encoder */ true, /* enableH264HighProfile */ false);
    }

    @Override
    public VideoEncoder createEncoder(VideoCodecInfo info) {
        return "VP8".equalsIgnoreCase(info.name) ? inner.createEncoder(info) : null;
    }

    @Override
    public VideoCodecInfo[] getSupportedCodecs() {
        List<VideoCodecInfo> vp8 = new ArrayList<>();
        for (VideoCodecInfo info : inner.getSupportedCodecs()) {
            if ("VP8".equalsIgnoreCase(info.name)) vp8.add(info);
        }
        return vp8.toArray(new VideoCodecInfo[0]);
    }
}
