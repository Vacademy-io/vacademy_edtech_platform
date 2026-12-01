package io.vacademy.meet;

import android.content.Intent;

/**
 * The teacher's BBB session, as the in-app class holds it: what the native screen sender needs to
 * talk to the same class as that teacher (BBB checks the session token AND the HTTP session cookie
 * that the join set, so both are passed on).
 */
final class MeetSession {

    private static final String EXTRA_HOST = "io.vacademy.meet.session.HOST";
    private static final String EXTRA_TOKEN = "io.vacademy.meet.session.TOKEN";
    private static final String EXTRA_COOKIE = "io.vacademy.meet.session.COOKIE";
    private static final String EXTRA_USER_AGENT = "io.vacademy.meet.session.USER_AGENT";
    private static final String EXTRA_USER_ID = "io.vacademy.meet.session.USER_ID";
    private static final String EXTRA_USER_NAME = "io.vacademy.meet.session.USER_NAME";

    final String host;
    final String sessionToken;
    /** Cookie header for https://host/ as the WebView holds it (may be empty). */
    final String cookie;
    final String userAgent;
    /** The teacher's internal BBB user id and name, as the class page holds them (BBB_userID / BBB_fullname). */
    final String userId;
    final String userName;

    MeetSession(String host, String sessionToken, String cookie, String userAgent, String userId, String userName) {
        this.host = host;
        this.sessionToken = sessionToken;
        this.cookie = cookie == null ? "" : cookie;
        this.userAgent = userAgent == null ? "" : userAgent;
        this.userId = userId == null ? "" : userId;
        this.userName = userName == null ? "" : userName;
    }

    String origin() {
        return "https://" + host;
    }

    void writeTo(Intent intent) {
        intent.putExtra(EXTRA_HOST, host);
        intent.putExtra(EXTRA_TOKEN, sessionToken);
        intent.putExtra(EXTRA_COOKIE, cookie);
        intent.putExtra(EXTRA_USER_AGENT, userAgent);
        intent.putExtra(EXTRA_USER_ID, userId);
        intent.putExtra(EXTRA_USER_NAME, userName);
    }

    /** Null when the intent does not carry a complete session. */
    static MeetSession readFrom(Intent intent) {
        if (intent == null) return null;
        String host = intent.getStringExtra(EXTRA_HOST);
        String token = intent.getStringExtra(EXTRA_TOKEN);
        if (host == null || host.isEmpty() || token == null || token.isEmpty()) return null;
        return new MeetSession(
            host,
            token,
            intent.getStringExtra(EXTRA_COOKIE),
            intent.getStringExtra(EXTRA_USER_AGENT),
            intent.getStringExtra(EXTRA_USER_ID),
            intent.getStringExtra(EXTRA_USER_NAME)
        );
    }
}
