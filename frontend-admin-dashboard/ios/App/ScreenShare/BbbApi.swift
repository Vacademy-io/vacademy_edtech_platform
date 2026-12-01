import Foundation
@preconcurrency import WebRTC

/// The two BBB HTTP calls the HTML5 client makes before publishing a screen share, made with the
/// teacher's session token AND their BBB session cookie (bbb-web refuses a token without the
/// JSESSIONID that its join set).
struct BbbApi {

    /// Who and where the teacher is in the class.
    struct SessionInfo {
        let internalMeetingId: String
        let voiceBridge: String
        let userId: String
        let userName: String
    }

    enum Failure: LocalizedError {
        case http(Int, String)
        case incomplete(String)

        var errorDescription: String? {
            switch self {
            case let .http(code, path): return "HTTP \(code) for \(path)"
            case let .incomplete(what): return what
            }
        }
    }

    let session: MeetShared.Session

    private static let urlSession: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        // The cookie is sent by hand (it belongs to the app's web view, not to this process).
        config.httpShouldSetCookies = false
        config.httpCookieAcceptPolicy = .never
        config.timeoutIntervalForRequest = 15
        return URLSession(configuration: config)
    }()

    /// The class's internal meeting id and voice bridge, from the REST call the BBB 3.0 client makes
    /// at start-up. bbb-webrtc-sfu replaces the ids with the ones nginx derives from the session;
    /// they are sent so the request looks exactly like the browser's.
    func fetchSessionInfo() async throws -> SessionInfo {
        let object = try await getJson("/api/rest/meetingStaticData", extraHeaders: ["x-session-token": session.sessionToken])
        guard let meeting = (object["meeting"] as? [[String: Any]])?.first,
              let meetingId = meeting["meetingId"] as? String, !meetingId.isEmpty,
              let voiceBridge = (meeting["voiceSettings"] as? [String: Any])?["voiceConf"] as? String,
              !voiceBridge.isEmpty, !session.userId.isEmpty
        else { throw Failure.incomplete("Class session is incomplete (meeting, voice bridge or user missing)") }
        return SessionInfo(internalMeetingId: meetingId, voiceBridge: voiceBridge, userId: session.userId, userName: session.userName)
    }

    /// The STUN/TURN servers BBB gives its own client. Empty on any failure: the share can often
    /// still connect directly, and the publish reports it when it cannot.
    func fetchIceServers() async -> [RTCIceServer] {
        guard let object = try? await getJson("/bigbluebutton/api/stuns?sessionToken=\(session.sessionToken)") else { return [] }
        var servers: [RTCIceServer] = []
        for stun in object["stunServers"] as? [[String: Any]] ?? [] {
            if let url = stun["url"] as? String, !url.isEmpty { servers.append(RTCIceServer(urlStrings: [url])) }
        }
        for turn in object["turnServers"] as? [[String: Any]] ?? [] {
            guard let url = turn["url"] as? String, !url.isEmpty else { continue }
            servers.append(RTCIceServer(
                urlStrings: [url],
                username: turn["username"] as? String,
                credential: turn["password"] as? String
            ))
        }
        return servers
    }

    private func getJson(_ path: String, extraHeaders: [String: String] = [:]) async throws -> [String: Any] {
        guard let url = URL(string: "https://\(session.host)\(path)") else { throw Failure.incomplete("Bad class host") }
        var request = URLRequest(url: url)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if !session.cookie.isEmpty { request.setValue(session.cookie, forHTTPHeaderField: "Cookie") }
        if !session.userAgent.isEmpty { request.setValue(session.userAgent, forHTTPHeaderField: "User-Agent") }
        for (name, value) in extraHeaders { request.setValue(value, forHTTPHeaderField: name) }
        let (data, response) = try await Self.urlSession.data(for: request)
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(code) else { throw Failure.http(code, url.path) }
        guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw Failure.incomplete("Unexpected response from \(url.path)")
        }
        return object
    }
}
