import ReplayKit

/// The broadcast upload extension iOS starts when the teacher taps "Share screen" (the system
/// "Start Broadcast" sheet). iOS hands it every screen frame, even while the teacher is in another
/// app; it publishes them into the teacher's class as a normal BBB screen share.
///
/// It runs in its own process with a ~50 MB memory limit, so frames are scaled down and capped at a
/// low frame rate before encoding (ScreenSharePublisher).
final class SampleHandler: RPBroadcastSampleHandler {

    private let lock = NSLock()
    private var publisher: ScreenSharePublisher?
    private var stopObserver: DarwinObserver?
    private var audioObserver: DarwinObserver?
    private var heartbeat: DispatchSourceTimer?
    private var finished = false

    override func broadcastStarted(withSetupInfo setupInfo: [String: NSObject]?) {
        guard MeetShared.appGroupId != nil, let session = MeetShared.loadSession() else {
            finish(with: "Open your class in the app first, then tap Share screen.")
            return
        }
        MeetShared.setShareState(.starting)
        startHeartbeat()
        stopObserver = DarwinObserver(.stopRequested) { [weak self] in
            self?.finish(with: "You stopped sharing your screen.")
        }
        audioObserver = DarwinObserver(.toggleAudio) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            let publisher = self.publisher
            self.lock.unlock()
            publisher?.toggleAudioMute()
        }
        MeetShared.setShareAudio(.none)

        let publisher = ScreenSharePublisher(session: session)
        publisher.onLive = { MeetShared.setShareState(.live) }
        publisher.onFailure = { [weak self] message in
            DispatchQueue.main.async { self?.finish(with: message) }
        }
        lock.lock()
        self.publisher = publisher
        lock.unlock()
        publisher.start()
    }

    override func processSampleBuffer(_ sampleBuffer: CMSampleBuffer, with sampleBufferType: RPSampleBufferType) {
        lock.lock()
        let publisher = self.publisher
        lock.unlock()
        switch sampleBufferType {
        case .video:
            publisher?.push(sampleBuffer)
        case .audioApp:
            // The iPad's sound (videos, apps). Ignored unless the teacher chose to share it.
            publisher?.pushAudio(sampleBuffer)
        default:
            break // .audioMic: the teacher's voice stays with the class page.
        }
    }

    override func broadcastFinished() {
        // Stopped from Control Center / the red status pill.
        tearDown()
        MeetShared.setShareState(.idle)
    }

    /// Ends the broadcast; iOS shows `message` to the teacher.
    private func finish(with message: String) {
        guard !finished else { return }
        tearDown()
        MeetShared.setShareState(.idle, error: message)
        finishBroadcastWithError(NSError(
            domain: "io.vacademy.meet",
            code: 1,
            userInfo: [NSLocalizedDescriptionKey: message]
        ))
    }

    private func tearDown() {
        finished = true
        heartbeat?.cancel()
        heartbeat = nil
        stopObserver = nil
        audioObserver = nil
        lock.lock()
        let publisher = self.publisher
        self.publisher = nil
        lock.unlock()
        publisher?.stop()
    }

    /// Lets the app tell a live share from one whose extension was killed (e.g. by iOS for memory).
    private func startHeartbeat() {
        let timer = DispatchSource.makeTimerSource(queue: .global(qos: .utility))
        timer.schedule(deadline: .now(), repeating: MeetShared.heartbeatInterval)
        timer.setEventHandler { MeetShared.beat() }
        timer.resume()
        heartbeat = timer
    }
}
