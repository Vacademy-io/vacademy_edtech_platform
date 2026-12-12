package io.vacademy.meet;

import androidx.annotation.Nullable;
import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.IceCandidate;

/**
 * bbb-webrtc-sfu signalling messages for a presenter's screen share, shaped exactly like the
 * BBB 3.0 HTML5 client's ScreenshareBroker (bigbluebutton-html5 imports/ui/services/bbb-webrtc-sfu,
 * screenshare-broker.js + api/screenshare/client/bridge/kurento.js). Keep this the only place that
 * knows the wire format.
 *
 * Client → server: start, ping. (No ICE candidates: signalCandidates is false. No stop message:
 * the client closes the socket.) Server → client: startResponse, iceCandidate, playStart,
 * stopSharing, error, pong.
 */
final class SfuMessages {

    private static final String TYPE = "screenshare";
    private static final String ROLE = "send";

    private SfuMessages() {}

    static JSONObject start(BbbApi.SessionInfo info, String sdpOffer, int bitrateKbps, boolean hasAudio) {
        JSONObject message = base("start", info);
        put(message, "internalMeetingId", info.internalMeetingId);
        put(message, "voiceBridge", info.voiceBridge);
        put(message, "userName", info.userName);
        put(message, "callerName", info.userId);
        put(message, "sdpOffer", sdpOffer);
        // True when the phone's sound rides along (an audio track in the same offer, as the
        // browser client does for "share tab audio").
        put(message, "hasAudio", hasAudio);
        put(message, "contentType", "screenshare");
        put(message, "bitrate", bitrateKbps);
        return message;
    }

    static JSONObject ping() {
        JSONObject message = new JSONObject();
        put(message, "id", "ping");
        return message;
    }

    @Nullable
    static IceCandidate remoteCandidate(@Nullable JSONObject wire) {
        if (wire == null) return null;
        String sdp = wire.optString("candidate");
        if (sdp.isEmpty()) return null;
        return new IceCandidate(wire.optString("sdpMid", "0"), wire.optInt("sdpMLineIndex", 0), sdp);
    }

    private static JSONObject base(String id, BbbApi.SessionInfo info) {
        JSONObject message = new JSONObject();
        put(message, "id", id);
        put(message, "type", TYPE);
        put(message, "role", ROLE);
        if (info != null) {
            put(message, "internalMeetingId", info.internalMeetingId);
            put(message, "voiceBridge", info.voiceBridge);
            put(message, "callerName", info.userId);
        }
        return message;
    }

    private static void put(JSONObject object, String key, Object value) {
        try {
            object.put(key, value);
        } catch (JSONException ignored) {
            // Only thrown for NaN/Infinity numbers, which are never passed here.
        }
    }
}
