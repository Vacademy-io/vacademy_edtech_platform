package io.vacademy.meet;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.PeerConnection;

/**
 * The two BBB HTTP calls the HTML5 client itself makes before publishing a screen share, made
 * with the teacher's session token AND their BBB session cookie (bbb-web checks both: a token
 * without the JSESSIONID that its join set is refused).
 */
final class BbbApi {

    /** Who and where the teacher is in the class, as bbb-web knows them. */
    static final class SessionInfo {
        final String internalMeetingId;
        final String voiceBridge;
        final String userId;
        final String userName;

        SessionInfo(String internalMeetingId, String voiceBridge, String userId, String userName) {
            this.internalMeetingId = internalMeetingId;
            this.voiceBridge = voiceBridge;
            this.userId = userId;
            this.userName = userName;
        }
    }

    private final OkHttpClient http;
    private final MeetSession session;

    BbbApi(OkHttpClient http, MeetSession session) {
        this.http = http;
        this.session = session;
    }

    /**
     * The class's internal meeting id and voice bridge, from the same REST call the BBB 3.0 client
     * makes at start-up (GET /api/rest/meetingStaticData, x-session-token header + session cookie).
     * The teacher's own user id and name come from the class page (MeetSession). bbb-webrtc-sfu
     * replaces the ids with the ones nginx derives from the session anyway; they are sent so the
     * request looks exactly like the browser's.
     */
    SessionInfo fetchSessionInfo() throws IOException, JSONException {
        Request.Builder request = newRequest("/api/rest/meetingStaticData").header("x-session-token", session.sessionToken);
        JSONObject root = execute(request);
        JSONArray meetings = root.optJSONArray("meeting");
        JSONObject meeting = meetings != null && meetings.length() > 0 ? meetings.optJSONObject(0) : null;
        if (meeting == null) throw new IOException("meetingStaticData returned no meeting");
        String meetingId = meeting.optString("meetingId");
        JSONObject voice = meeting.optJSONObject("voiceSettings");
        String voiceBridge = voice == null ? "" : voice.optString("voiceConf");
        if (meetingId.isEmpty() || voiceBridge.isEmpty() || session.userId.isEmpty()) {
            throw new IOException("Class session is incomplete (meeting, voice bridge or user missing)");
        }
        return new SessionInfo(meetingId, voiceBridge, session.userId, session.userName);
    }

    /** GET /bigbluebutton/api/stuns?sessionToken=… → the STUN/TURN servers BBB gives its own client. */
    List<PeerConnection.IceServer> fetchIceServers() {
        List<PeerConnection.IceServer> servers = new ArrayList<>();
        try {
            JSONObject root = getJson("/bigbluebutton/api/stuns?sessionToken=" + session.sessionToken);
            JSONArray stuns = root.optJSONArray("stunServers");
            for (int i = 0; stuns != null && i < stuns.length(); i++) {
                String url = stuns.getJSONObject(i).optString("url");
                if (!url.isEmpty()) servers.add(PeerConnection.IceServer.builder(url).createIceServer());
            }
            JSONArray turns = root.optJSONArray("turnServers");
            for (int i = 0; turns != null && i < turns.length(); i++) {
                JSONObject turn = turns.getJSONObject(i);
                String url = turn.optString("url");
                if (url.isEmpty()) continue;
                servers.add(
                    PeerConnection.IceServer.builder(url)
                        .setUsername(turn.optString("username"))
                        .setPassword(turn.optString("password"))
                        .createIceServer()
                );
            }
        } catch (Exception e) {
            // Without them the share can still connect directly; the publish itself reports failures.
        }
        return servers;
    }

    private JSONObject getJson(String path) throws IOException, JSONException {
        return execute(newRequest(path));
    }

    private Request.Builder newRequest(String path) {
        Request.Builder request = new Request.Builder().url(session.origin() + path).header("Accept", "application/json");
        if (!session.cookie.isEmpty()) request.header("Cookie", session.cookie);
        if (!session.userAgent.isEmpty()) request.header("User-Agent", session.userAgent);
        return request;
    }

    private JSONObject execute(Request.Builder request) throws IOException, JSONException {
        try (Response response = http.newCall(request.build()).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null) throw new IOException("HTTP " + response.code() + " for " + request.build().url().encodedPath());
            return new JSONObject(body.string());
        }
    }
}
