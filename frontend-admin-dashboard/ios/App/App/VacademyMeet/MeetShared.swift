import Foundation

/// What the app and its screen-share broadcast extension (ScreenShare.appex) share. Compiled into
/// BOTH targets. They are separate processes, so everything goes through the App Group named by
/// `VacademyMeetAppGroup` in each target's Info.plist (= the MEET_APP_GROUP build setting) and
/// through Darwin notifications, whose names are scoped to that group so two white-label apps on
/// one iPad never hear each other.
enum MeetShared {

    /// The teacher's BBB session as the in-app class holds it. BBB checks the session token AND the
    /// HTTP session cookie the join set, so the extension needs both to publish into that class.
    struct Session: Codable {
        let host: String
        let sessionToken: String
        let cookie: String
        let userAgent: String
        /// The teacher's internal BBB user id and name, as the class page holds them.
        let userId: String
        let userName: String
        let savedAt: Date
        /// The share sheet's "Share device audio" choice (nil in sessions saved by older builds).
        var shareAudio: Bool? = nil
    }

    enum ShareState: String {
        case idle
        case starting
        case live
    }

    /// The device sound riding along with the share.
    enum ShareAudio: String {
        /// Not shared (turned off in the share sheet).
        case none
        case on
        case muted
    }

    enum Signal: String {
        /// Extension → app: the share state changed.
        case stateChanged
        /// App → extension: the teacher tapped "Stop sharing" or left the class.
        case stopRequested
        /// App → extension: the teacher tapped "Mute audio" / "Unmute audio" in the class.
        case toggleAudio
        /// Extension → app: a new PiP preview frame is in the shared buffer.
        case previewFrame
    }

    /// A live share writes a heartbeat this often; an older one means the extension is gone.
    static let heartbeatInterval: TimeInterval = 2
    private static let heartbeatTimeout: TimeInterval = 8

    private static let sessionKey = "vacademyMeet.session"
    private static let stateKey = "vacademyMeet.shareState"
    private static let errorKey = "vacademyMeet.shareError"
    private static let heartbeatKey = "vacademyMeet.heartbeat"
    private static let audioKey = "vacademyMeet.shareAudio"
    private static let previewWantedKey = "vacademyMeet.previewWanted"

    static var appGroupId: String? {
        guard let id = Bundle.main.object(forInfoDictionaryKey: "VacademyMeetAppGroup") as? String,
              !id.isEmpty, !id.contains("$(") else { return nil }
        return id
    }

    private static var defaults: UserDefaults? {
        appGroupId.flatMap { UserDefaults(suiteName: $0) }
    }

    // MARK: session

    static func saveSession(_ session: Session) {
        guard let data = try? JSONEncoder().encode(session) else { return }
        defaults?.set(data, forKey: sessionKey)
    }

    static func loadSession() -> Session? {
        guard let data = defaults?.data(forKey: sessionKey) else { return nil }
        return try? JSONDecoder().decode(Session.self, from: data)
    }

    static func clearSession() {
        defaults?.removeObject(forKey: sessionKey)
    }

    // MARK: share state

    static func setShareState(_ state: ShareState, error: String? = nil) {
        defaults?.set(state.rawValue, forKey: stateKey)
        if let error = error {
            defaults?.set(error, forKey: errorKey)
        } else {
            defaults?.removeObject(forKey: errorKey)
        }
        if state != .idle { beat() }
        post(.stateChanged)
    }

    /// Idle when nothing runs, including when the extension died without saying so.
    static func shareState() -> ShareState {
        let state = ShareState(rawValue: defaults?.string(forKey: stateKey) ?? "") ?? .idle
        guard state != .idle else { return .idle }
        let last = defaults?.double(forKey: heartbeatKey) ?? 0
        return Date().timeIntervalSince1970 - last > heartbeatTimeout ? .idle : state
    }

    static func setShareAudio(_ audio: ShareAudio) {
        defaults?.set(audio.rawValue, forKey: audioKey)
        post(.stateChanged)
    }

    /// The live share's sound; none when nothing is shared.
    static func shareAudio() -> ShareAudio {
        guard shareState() != .idle else { return .none }
        return ShareAudio(rawValue: defaults?.string(forKey: audioKey) ?? "") ?? .none
    }

    // MARK: PiP preview

    /// The app's PiP window is up and wants the shared picture (the extension copies frames only then).
    static func setPreviewWanted(_ wanted: Bool) {
        defaults?.set(wanted, forKey: previewWantedKey)
    }

    static func previewWanted() -> Bool {
        defaults?.bool(forKey: previewWantedKey) ?? false
    }

    static var previewFileURL: URL? {
        appGroupId
            .flatMap { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) }?
            .appendingPathComponent("pip-preview.nv12")
    }

    static func lastError() -> String? {
        defaults?.string(forKey: errorKey)
    }

    static func beat() {
        defaults?.set(Date().timeIntervalSince1970, forKey: heartbeatKey)
    }

    // MARK: Darwin notifications

    static func notificationName(_ signal: Signal) -> String {
        "\(appGroupId ?? "io.vacademy.meet").\(signal.rawValue)"
    }

    static func post(_ signal: Signal) {
        CFNotificationCenterPostNotification(
            CFNotificationCenterGetDarwinNotifyCenter(),
            CFNotificationName(notificationName(signal) as CFString),
            nil,
            nil,
            true
        )
    }
}

/// Observes one Darwin notification for as long as this object lives. The handler runs on main.
final class DarwinObserver {
    private let name: String
    private let handler: () -> Void

    init(_ signal: MeetShared.Signal, handler: @escaping () -> Void) {
        self.name = MeetShared.notificationName(signal)
        self.handler = handler
        CFNotificationCenterAddObserver(
            CFNotificationCenterGetDarwinNotifyCenter(),
            Unmanaged.passUnretained(self).toOpaque(),
            { _, observer, _, _, _ in
                guard let observer = observer else { return }
                let target = Unmanaged<DarwinObserver>.fromOpaque(observer).takeUnretainedValue()
                DispatchQueue.main.async { [weak target] in target?.handler() }
            },
            name as CFString,
            nil,
            .deliverImmediately
        )
    }

    deinit {
        CFNotificationCenterRemoveObserver(
            CFNotificationCenterGetDarwinNotifyCenter(),
            Unmanaged.passUnretained(self).toOpaque(),
            CFNotificationName(name as CFString),
            nil
        )
    }
}

/// A small copy of the shared screen (NV12, long side <= 640) for the app's PiP window. Both
/// processes map the same App Group file, so a frame costs a memory copy, not a disk round trip.
/// Header: sequence (odd while the extension writes), width, height, EXIF orientation, pixel format.
final class PreviewFrameBuffer {
    static let maxLongSide = 640
    private static let headerSize = 64
    private static let capacity = headerSize + maxLongSide * maxLongSide * 3 / 2

    struct Frame {
        let width: Int
        let height: Int
        let orientation: UInt32
        let pixelFormat: OSType
        let luma: Data
        let chroma: Data
    }

    private let descriptor: Int32
    private let base: UnsafeMutableRawPointer

    init?(writable: Bool) {
        guard let url = MeetShared.previewFileURL else { return nil }
        let fd = open(url.path, writable ? (O_RDWR | O_CREAT) : O_RDONLY, 0o644)
        guard fd >= 0 else { return nil }
        if writable {
            guard ftruncate(fd, off_t(Self.capacity)) == 0 else {
                close(fd)
                return nil
            }
        } else {
            var info = stat()
            guard fstat(fd, &info) == 0, info.st_size >= off_t(Self.capacity) else {
                close(fd)
                return nil
            }
        }
        let protection = writable ? (PROT_READ | PROT_WRITE) : PROT_READ
        guard let mapped = mmap(nil, Self.capacity, protection, MAP_SHARED, fd, 0), mapped != MAP_FAILED else {
            close(fd)
            return nil
        }
        descriptor = fd
        base = mapped
    }

    deinit {
        munmap(base, Self.capacity)
        close(descriptor)
    }

    private func header(_ index: Int) -> UnsafeMutablePointer<UInt32> {
        base.advanced(by: index * 4).assumingMemoryBound(to: UInt32.self)
    }

    /// Extension: `fill` scales the frame into the luma / chroma areas (rows of `width` bytes).
    func write(width: Int, height: Int, orientation: UInt32, pixelFormat: OSType,
               fill: (_ luma: UnsafeMutableRawPointer, _ chroma: UnsafeMutableRawPointer) -> Bool) {
        guard width > 0, height > 0, width * height * 3 / 2 <= Self.capacity - Self.headerSize else { return }
        let sequence = header(0).pointee
        header(0).pointee = sequence | 1 // odd: being written
        let luma = base.advanced(by: Self.headerSize)
        let ok = fill(luma, luma.advanced(by: width * height))
        header(1).pointee = UInt32(width)
        header(2).pointee = UInt32(height)
        header(3).pointee = orientation
        header(4).pointee = pixelFormat
        header(0).pointee = ok ? (sequence | 1) &+ 1 : sequence
    }

    /// App: the latest complete frame, or nil while one is being written.
    func read() -> Frame? {
        let before = header(0).pointee
        guard before != 0, before & 1 == 0 else { return nil }
        let width = Int(header(1).pointee)
        let height = Int(header(2).pointee)
        guard width > 0, height > 0, width * height * 3 / 2 <= Self.capacity - Self.headerSize else { return nil }
        let orientation = header(3).pointee
        let pixelFormat = header(4).pointee
        let luma = Data(bytes: base.advanced(by: Self.headerSize), count: width * height)
        let chroma = Data(bytes: base.advanced(by: Self.headerSize + width * height), count: width * height / 2)
        guard header(0).pointee == before else { return nil }
        return Frame(width: width, height: height, orientation: orientation, pixelFormat: pixelFormat, luma: luma, chroma: chroma)
    }
}
