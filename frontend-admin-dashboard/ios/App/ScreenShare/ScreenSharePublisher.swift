import Accelerate
import CoreMedia
import Foundation
import Network
import os
import ReplayKit
@preconcurrency import WebRTC

/// Publishes the iPad screen into the teacher's BBB class as a normal screen share: the same
/// bbb-webrtc-sfu WebSocket signalling and WebRTC media the HTML5 client uses for a laptop share,
/// so students see it in the screen-share area and bbb-webrtc-recorder records it.
///
/// Wire format (BBB 3.0 ScreenshareBroker): client → `start` with the SDP offer, `ping` every 15 s;
/// no ICE candidates (signalCandidates is false; mediasoup is ICE-lite) and no stop message (closing
/// the socket ends the share). Server → `startResponse`, `iceCandidate`, `playStart`,
/// `stopSharing`, `error`, `pong`.
/// `@unchecked Sendable`: all mutable state is confined to `queue`, except the frame state, which
/// `frameLock` guards.
/// The share's progress in the device log, readable (NSLog text shows as <private> on device).
private let shareLog = Logger(subsystem: "io.vacademy.meet", category: "share")

private func logShare(_ message: String) {
    shareLog.notice("[VacademyMeet] \(message, privacy: .public)")
}

final class ScreenSharePublisher: NSObject, @unchecked Sendable {

    /// Called once on the publisher queue when media reaches the class.
    var onLive: (() -> Void)?
    /// Called once with a message for the teacher when the share cannot continue.
    var onFailure: ((String) -> Void)?

    /// The extension has ~50 MB; a 1280-px long side keeps VP8 well inside it and reads clearly for
    /// slides and handwriting. Same caps as the Android app: 15 fps, at most 1 Mbps (a laptop share
    /// uses 1.5), starting at 800 kbps and never pushed below 300 kbps by bandwidth estimation.
    private static let maxLongSide = 1280.0
    private static let maxFps: Int32 = 15
    private static let bitrateKbps = 1000
    private static let startBitrateKbps = 800
    private static let minBitrateKbps = 300
    private static let pingInterval: TimeInterval = 15
    private static let startTimeout: TimeInterval = 30
    /// ReplayKit sends frames only when the screen changes; the last one is repeated at least this
    /// often so bbb-webrtc-sfu never sees the media stop on a still slide.
    private static let repeatFrameInterval: TimeInterval = 1
    /// How often the share's health goes to the device log ("Share stats …", as on Android).
    private static let statsInterval: TimeInterval = 10

    private static let initializeSSL: Void = { RTCInitializeSSL() }()

    private let session: MeetShared.Session
    private let queue = DispatchQueue(label: "io.vacademy.meet.share")
    /// The device sound, when the teacher chose to share it (the share sheet switch).
    private let audioDevice: ReplayKitAudioDevice?
    private var audioMuted = false

    // Publisher-queue state.
    private var finished = false
    private var live = false
    private var answerApplied = false
    private var iceConnected = false
    private var info: BbbApi.SessionInfo?
    private var factory: RTCPeerConnectionFactory?
    private var peer: RTCPeerConnection?
    private var socket: SfuSocket?
    private var timers: [DispatchSourceTimer] = []
    private var pendingRemoteCandidates: [RTCIceCandidate] = []

    // Frame state, shared with ReplayKit's thread (frameLock).
    private let frameLock = NSLock()
    private var source: RTCVideoSource?
    private var capturer: RTCVideoCapturer?
    private var lastPixelBuffer: CVPixelBuffer?
    private var lastRotation: RTCVideoRotation = ._0
    private var lastFrameAt: UInt64 = 0
    private var adaptedLongSide: Int32 = 0
    private var adaptedShortSide: Int32 = 0

    // PiP preview for the app (ReplayKit's thread only).
    private static let previewInterval: UInt64 = 200_000_000 // 5 fps
    private var previewBuffer: PreviewFrameBuffer?
    private var previewWanted = false
    private var previewCheckedAt: UInt64 = 0
    private var previewAt: UInt64 = 0

    init(session: MeetShared.Session) {
        self.session = session
        self.audioDevice = session.shareAudio == true ? ReplayKitAudioDevice() : nil
        super.init()
    }

    /// ReplayKit's thread: one `.audioApp` sample buffer (ignored when sound is not shared).
    func pushAudio(_ sampleBuffer: CMSampleBuffer) {
        audioDevice?.push(sampleBuffer)
    }

    /// Mute / unmute the shared sound without renegotiating (silence goes out as DTX).
    func toggleAudioMute() {
        queue.async {
            guard let audioDevice = self.audioDevice, !self.finished else { return }
            self.audioMuted.toggle()
            audioDevice.setMuted(self.audioMuted)
            MeetShared.setShareAudio(self.audioMuted ? .muted : .on)
        }
    }

    func start() {
        _ = Self.initializeSSL
        let api = BbbApi(session: session)
        Task {
            do {
                let info = try await api.fetchSessionInfo()
                let iceServers = await api.fetchIceServers()
                queue.async { self.connect(info: info, iceServers: iceServers) }
            } catch {
                queue.async { self.fail("Could not connect to the class server for screen sharing.", error) }
            }
        }
    }

    func stop() {
        queue.async {
            guard !self.finished else { return }
            self.shutdown()
        }
    }

    // MARK: frames (ReplayKit thread)

    func push(_ sampleBuffer: CMSampleBuffer) {
        guard CMSampleBufferIsValid(sampleBuffer), let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }
        let now = DispatchTime.now().uptimeNanoseconds
        frameLock.lock()
        guard let source = source, let capturer = capturer,
              // Drop early: no point converting frames the encoder would throw away.
              now - lastFrameAt >= UInt64(1_000_000_000 / Int64(Self.maxFps)) else {
            frameLock.unlock()
            return
        }
        adaptIfNeeded(source, width: CVPixelBufferGetWidth(pixelBuffer), height: CVPixelBufferGetHeight(pixelBuffer))
        lastPixelBuffer = pixelBuffer
        lastRotation = Self.rotation(of: sampleBuffer)
        lastFrameAt = now
        deliver(pixelBuffer, rotation: lastRotation, at: now, source: source, capturer: capturer)
        frameLock.unlock()
        writePreviewIfWanted(pixelBuffer, orientation: Self.orientation(of: sampleBuffer), now: now)
    }

    /// The app's PiP window shows the share: a small copy of the frame, only while it is up.
    private func writePreviewIfWanted(_ pixelBuffer: CVPixelBuffer, orientation: UInt32, now: UInt64) {
        if now - previewCheckedAt >= 1_000_000_000 {
            previewCheckedAt = now
            previewWanted = MeetShared.previewWanted()
        }
        guard previewWanted, now - previewAt >= Self.previewInterval else { return }
        previewAt = now
        let format = CVPixelBufferGetPixelFormatType(pixelBuffer)
        guard format == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange || format == kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
              CVPixelBufferGetPlaneCount(pixelBuffer) == 2 else { return }
        if previewBuffer == nil { previewBuffer = PreviewFrameBuffer(writable: true) }
        guard let previewBuffer = previewBuffer else { return }

        CVPixelBufferLockBaseAddress(pixelBuffer, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, .readOnly) }
        let sourceWidth = CVPixelBufferGetWidthOfPlane(pixelBuffer, 0)
        let sourceHeight = CVPixelBufferGetHeightOfPlane(pixelBuffer, 0)
        guard let lumaBase = CVPixelBufferGetBaseAddressOfPlane(pixelBuffer, 0),
              let chromaBase = CVPixelBufferGetBaseAddressOfPlane(pixelBuffer, 1),
              sourceWidth > 0, sourceHeight > 0 else { return }
        let scale = min(1.0, Double(PreviewFrameBuffer.maxLongSide) / Double(max(sourceWidth, sourceHeight)))
        let width = Int(Self.even(Double(sourceWidth) * scale))
        let height = Int(Self.even(Double(sourceHeight) * scale))
        previewBuffer.write(width: width, height: height, orientation: orientation, pixelFormat: format) { luma, chroma in
            var sourceLuma = vImage_Buffer(
                data: lumaBase, height: vImagePixelCount(sourceHeight), width: vImagePixelCount(sourceWidth),
                rowBytes: CVPixelBufferGetBytesPerRowOfPlane(pixelBuffer, 0)
            )
            var targetLuma = vImage_Buffer(data: luma, height: vImagePixelCount(height), width: vImagePixelCount(width), rowBytes: width)
            var sourceChroma = vImage_Buffer(
                data: chromaBase, height: vImagePixelCount(sourceHeight / 2), width: vImagePixelCount(sourceWidth / 2),
                rowBytes: CVPixelBufferGetBytesPerRowOfPlane(pixelBuffer, 1)
            )
            var targetChroma = vImage_Buffer(data: chroma, height: vImagePixelCount(height / 2), width: vImagePixelCount(width / 2), rowBytes: width)
            return vImageScale_Planar8(&sourceLuma, &targetLuma, nil, vImage_Flags(kvImageNoFlags)) == kvImageNoError
                && vImageScale_CbCr8(&sourceChroma, &targetChroma, nil, vImage_Flags(kvImageNoFlags)) == kvImageNoError
        }
        MeetShared.post(.previewFrame)
    }

    /// ReplayKit's EXIF orientation of the buffer (the app turns the preview upright with it).
    private static func orientation(of sampleBuffer: CMSampleBuffer) -> UInt32 {
        (CMGetAttachment(sampleBuffer, key: RPVideoSampleOrientationKey as CFString, attachmentModeOut: nil) as? NSNumber)?.uint32Value
            ?? CGImagePropertyOrientation.up.rawValue
    }

    private func repeatLastFrameIfIdle() {
        let now = DispatchTime.now().uptimeNanoseconds
        frameLock.lock()
        defer { frameLock.unlock() }
        guard let source = source, let capturer = capturer, let pixelBuffer = lastPixelBuffer,
              now - lastFrameAt >= UInt64(Self.repeatFrameInterval * 1_000_000_000) else { return }
        lastFrameAt = now
        deliver(pixelBuffer, rotation: lastRotation, at: now, source: source, capturer: capturer)
    }

    private func deliver(_ pixelBuffer: CVPixelBuffer, rotation: RTCVideoRotation, at nanos: UInt64, source: RTCVideoSource, capturer: RTCVideoCapturer) {
        let frame = RTCVideoFrame(buffer: RTCCVPixelBuffer(pixelBuffer: pixelBuffer), rotation: rotation, timeStampNs: Int64(nanos))
        source.capturer(capturer, didCapture: frame)
    }

    /// Scales to the long-side cap (orientation-agnostic) and caps the frame rate.
    private func adaptIfNeeded(_ source: RTCVideoSource, width: Int, height: Int) {
        let scale = min(1.0, Self.maxLongSide / Double(max(width, height)))
        let long = Self.even(Double(max(width, height)) * scale)
        let short = Self.even(Double(min(width, height)) * scale)
        guard long != adaptedLongSide || short != adaptedShortSide else { return }
        adaptedLongSide = long
        adaptedShortSide = short
        source.adaptOutputFormat(toWidth: long, height: short, fps: Self.maxFps)
    }

    private static func even(_ value: Double) -> Int32 {
        let rounded = Int32(value.rounded())
        return max(2, rounded - rounded % 2)
    }

    /// ReplayKit's buffers stay in the panel's native orientation and say how to turn them.
    private static func rotation(of sampleBuffer: CMSampleBuffer) -> RTCVideoRotation {
        guard let number = CMGetAttachment(sampleBuffer, key: RPVideoSampleOrientationKey as CFString, attachmentModeOut: nil) as? NSNumber,
              let orientation = CGImagePropertyOrientation(rawValue: number.uint32Value) else { return ._0 }
        switch orientation {
        case .up, .upMirrored: return ._0
        case .down, .downMirrored: return ._180
        case .left, .leftMirrored: return ._90
        case .right, .rightMirrored: return ._270
        @unknown default: return ._0
        }
    }

    // MARK: WebRTC (publisher queue)

    private func connect(info: BbbApi.SessionInfo, iceServers: [RTCIceServer]) {
        guard !finished else { return }
        self.info = info

        // Video only. Keep WebRTC away from the audio session entirely, so this process never
        // interrupts the class audio running in the app.
        let audioSession = RTCAudioSession.sharedInstance()
        audioSession.useManualAudio = true
        audioSession.isAudioEnabled = false

        // With sound shared, WebRTC's audio input is ReplayKit's app audio (never a microphone).
        let factory = RTCPeerConnectionFactory(
            encoderFactory: Vp8OnlyEncoderFactory(),
            decoderFactory: RTCDefaultVideoDecoderFactory(),
            audioDevice: audioDevice
        )
        self.factory = factory

        let config = RTCConfiguration()
        config.iceServers = iceServers
        config.sdpSemantics = .unifiedPlan
        config.bundlePolicy = .maxBundle
        config.rtcpMuxPolicy = .require
        config.continualGatheringPolicy = .gatherOnce
        let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        guard let peer = factory.peerConnection(with: config, constraints: constraints, delegate: self) else {
            fail("Could not start screen sharing on this device.", nil)
            return
        }
        self.peer = peer
        peer.setBweMinBitrateBps(
            NSNumber(value: Self.minBitrateKbps * 1000),
            currentBitrateBps: NSNumber(value: Self.startBitrateKbps * 1000),
            maxBitrateBps: NSNumber(value: Self.bitrateKbps * 1000)
        )

        // Audio BEFORE video: bbb-webrtc-sfu writes its answer as audio then video (the order a
        // browser's getDisplayMedia stream gives), and WebRTC rejects an answer whose m-lines are in
        // a different order from the offer's.
        if audioDevice != nil {
            // Music and video sound: no voice processing (it would pump and cut it).
            let raw = RTCMediaConstraints(
                mandatoryConstraints: [
                    "googEchoCancellation": "false",
                    "googAutoGainControl": "false",
                    "googNoiseSuppression": "false",
                    "googHighpassFilter": "false",
                ],
                optionalConstraints: nil
            )
            let audioTrack = factory.audioTrack(with: factory.audioSource(with: raw), trackId: "screenshare-audio")
            let audioInit = RTCRtpTransceiverInit()
            audioInit.direction = .sendOnly
            audioInit.streamIds = ["screenshare"]
            if peer.addTransceiver(with: audioTrack, init: audioInit) == nil {
                logShare("device sound not shared (video only)")
            }
        }

        // Motion mode, not screen-content mode: libvpx's screencast layers drop frames hard to keep
        // text crisp, which made scrolling and videos stutter (same choice as the Android app).
        let source = factory.videoSource(forScreenCast: false)
        let capturer = RTCVideoCapturer(delegate: source)
        let track = factory.videoTrack(with: source, trackId: "screenshare")
        let transceiverInit = RTCRtpTransceiverInit()
        transceiverInit.direction = .sendOnly
        transceiverInit.streamIds = ["screenshare"]
        guard let transceiver = peer.addTransceiver(with: track, init: transceiverInit) else {
            fail("Could not start screen sharing on this device.", nil)
            return
        }
        let parameters = transceiver.sender.parameters
        // Text and handwriting must stay sharp: drop frames before resolution.
        parameters.degradationPreference = NSNumber(value: RTCDegradationPreference.maintainResolution.rawValue)
        for encoding in parameters.encodings {
            encoding.maxBitrateBps = NSNumber(value: Self.bitrateKbps * 1000)
            encoding.maxFramerate = NSNumber(value: Self.maxFps)
        }
        transceiver.sender.parameters = parameters

        frameLock.lock()
        self.source = source
        self.capturer = capturer
        frameLock.unlock()

        openSocket()
        schedule(every: Self.pingInterval) { [weak self] in self?.socket?.send(Self.json(["id": "ping"])) }
        schedule(every: Self.repeatFrameInterval) { [weak self] in self?.repeatLastFrameIfIdle() }
        schedule(after: Self.startTimeout) { [weak self] in
            guard let self = self, !self.live else { return }
            self.fail("Could not connect to the class server for screen sharing.", nil)
        }
    }

    private func openSocket() {
        guard let url = URL(string: "wss://\(session.host)/bbb-webrtc-sfu?sessionToken=\(session.sessionToken)") else {
            fail("Could not connect to the class server for screen sharing.", nil)
            return
        }
        var headers: [(name: String, value: String)] = [("Origin", "https://\(session.host)")]
        if !session.cookie.isEmpty { headers.append(("Cookie", session.cookie)) }
        if !session.userAgent.isEmpty { headers.append(("User-Agent", session.userAgent)) }
        let socket = SfuSocket(url: url, headers: headers, queue: queue) { [weak self] event in
            self?.handle(event)
        }
        self.socket = socket
        socket.open()
    }

    private func handle(_ event: SfuSocket.Event) {
        guard !finished else { return }
        switch event {
        case .open:
            createOffer()
        case let .message(text):
            handleMessage(text)
        case let .closed(error):
            fail(live ? "Screen sharing stopped: the connection was lost." : "Could not connect to the class server for screen sharing.", error)
        }
    }

    private func createOffer() {
        guard let peer = peer else { return }
        peer.offer(for: RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)) { [weak self] offer, error in
            guard let self = self else { return }
            self.queue.async {
                guard !self.finished else { return }
                guard let offer = offer, error == nil else {
                    self.fail("Could not start screen sharing on this device.", error)
                    return
                }
                // Without the video-orientation extension negotiated, libwebrtc turns the pixels
                // itself, so viewers AND the recording get an upright picture in landscape.
                let local = RTCSessionDescription(type: .offer, sdp: Self.withOpusDtx(Self.removingVideoOrientation(offer.sdp)))
                peer.setLocalDescription(local) { error in
                    self.queue.async {
                        guard !self.finished else { return }
                        if let error = error {
                            self.fail("Could not start screen sharing on this device.", error)
                        } else {
                            self.sendStart(sdpOffer: local.sdp)
                        }
                    }
                }
            }
        }
    }

    private func sendStart(sdpOffer: String) {
        guard let info = info else { return }
        socket?.send(Self.json([
            "id": "start",
            "type": "screenshare",
            "role": "send",
            "internalMeetingId": info.internalMeetingId,
            "voiceBridge": info.voiceBridge,
            "userName": info.userName,
            "callerName": info.userId,
            "sdpOffer": sdpOffer,
            "hasAudio": audioDevice != nil,
            "contentType": "screenshare",
            "bitrate": Self.bitrateKbps,
        ]))
    }

    private func handleMessage(_ text: String) {
        guard let data = text.data(using: .utf8),
              let message = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return }
        let id = message["id"] as? String ?? ""
        if id != "pong" { logShare("SFU → \(id)" + (id == "error" || id == "stopSharing" ? " " + text : "")) }
        switch id {
        case "startResponse":
            guard (message["response"] as? String)?.lowercased() == "accepted",
                  let sdp = message["sdpAnswer"] as? String, !sdp.isEmpty else {
                fail("The class server did not accept the screen share. Make sure you are the presenter.", nil)
                return
            }
            applyAnswer(sdp)
        case "iceCandidate":
            guard let wire = message["candidate"] as? [String: Any], let sdp = wire["candidate"] as? String, !sdp.isEmpty else { return }
            let candidate = RTCIceCandidate(
                sdp: sdp,
                sdpMLineIndex: Int32((wire["sdpMLineIndex"] as? NSNumber)?.intValue ?? 0),
                sdpMid: wire["sdpMid"] as? String
            )
            if answerApplied {
                peer?.add(candidate) { _ in }
            } else {
                pendingRemoteCandidates.append(candidate)
            }
        case "playStart":
            goLive()
        case "playStop", "stopSharing":
            // stopSharing: the SFU saw no media for too long (code 2211) or ended the share.
            fail(live ? "Screen sharing stopped: the connection was lost." : "Could not connect to the class server for screen sharing.", nil)
        case "error":
            fail("The class server did not accept the screen share. Make sure you are the presenter.", nil)
        default:
            break // pong and anything informational
        }
    }

    private func applyAnswer(_ sdp: String) {
        guard let peer = peer else { return }
        // Opus DTX must be in the ANSWER: the encoder follows the remote fmtp. Silence (nothing
        // playing, or muted) then sends a packet every 400 ms instead of 50 per second.
        peer.setRemoteDescription(RTCSessionDescription(type: .answer, sdp: Self.withOpusDtx(sdp))) { [weak self] error in
            guard let self = self else { return }
            self.queue.async {
                guard !self.finished else { return }
                if let error = error {
                    self.fail("The class server did not accept the screen share. Make sure you are the presenter.", error)
                    return
                }
                self.answerApplied = true
                for candidate in self.pendingRemoteCandidates { peer.add(candidate) { _ in } }
                self.pendingRemoteCandidates.removeAll()
                if self.iceConnected { self.goLive() }
            }
        }
    }

    private func goLive() {
        guard !live, !finished else { return }
        live = true
        logShare("screen share live (sound: \(audioDevice == nil ? "off" : "on"))")
        MeetShared.setShareAudio(audioDevice == nil ? .none : .on)
        schedule(every: Self.statsInterval) { [weak self] in self?.logStats() }
        onLive?()
    }

    /// One line of outbound video stats: what the class is getting.
    private func logStats() {
        peer?.statistics { report in
            for stats in report.statistics.values where stats.type == "outbound-rtp" {
                let values = stats.values
                guard values["kind"].map({ "\($0)" }) == "video" else { continue }
                let value = { (key: String) in values[key].map { "\($0)" } ?? "-" }
                logShare(
                    "Share stats: frames=\(value("framesEncoded")) sent=\(value("bytesSent"))B "
                        + "size=\(value("frameWidth"))x\(value("frameHeight")) fps=\(value("framesPerSecond")) "
                        + "target=\(value("targetBitrate")) limit=\(value("qualityLimitationReason"))"
                )
            }
        }
    }

    // MARK: teardown

    private func fail(_ message: String, _ error: Error?) {
        guard !finished else { return }
        logShare("screen share stopped: \(message) \(error.map { String(describing: $0) } ?? "")")
        shutdown()
        onFailure?(message)
    }

    /// Releases everything. Closing the socket is how a BBB share ends (there is no stop message).
    private func shutdown() {
        finished = true
        timers.forEach { $0.cancel() }
        timers.removeAll()
        frameLock.lock()
        source = nil
        capturer = nil
        lastPixelBuffer = nil
        frameLock.unlock()
        socket?.close()
        socket = nil
        peer?.close()
        peer = nil
        factory = nil
    }

    private func schedule(every interval: TimeInterval, _ action: @escaping () -> Void) {
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + interval, repeating: interval)
        timer.setEventHandler(handler: action)
        timer.resume()
        timers.append(timer)
    }

    private func schedule(after delay: TimeInterval, _ action: @escaping () -> Void) {
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + delay)
        timer.setEventHandler(handler: action)
        timer.resume()
        timers.append(timer)
    }

    private static func json(_ object: [String: Any]) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: object) else { return "{}" }
        return String(data: data, encoding: .utf8) ?? "{}"
    }

    /// Adds `usedtx=1` to Opus's fmtp line (no-op without audio).
    static func withOpusDtx(_ sdp: String) -> String {
        let lines = sdp.components(separatedBy: "\r\n")
        guard let rtpmap = lines.first(where: { $0.hasPrefix("a=rtpmap:") && $0.contains(" opus/48000") }),
              let payload = rtpmap.dropFirst("a=rtpmap:".count).split(separator: " ").first else { return sdp }
        let fmtp = "a=fmtp:\(payload) "
        return lines
            .map { $0.hasPrefix(fmtp) && !$0.contains("usedtx=") ? $0 + ";usedtx=1" : $0 }
            .joined(separator: "\r\n")
    }

    private static func removingVideoOrientation(_ sdp: String) -> String {
        sdp.components(separatedBy: "\r\n")
            .filter { !$0.contains("urn:3gpp:video-orientation") }
            .joined(separator: "\r\n")
    }
}

// MARK: RTCPeerConnectionDelegate (called on WebRTC's signalling thread)

extension ScreenSharePublisher: RTCPeerConnectionDelegate {
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        queue.async {
            guard !self.finished else { return }
            switch newState {
            case .connected, .completed:
                self.iceConnected = true
                if self.answerApplied { self.goLive() }
            case .failed:
                self.fail(self.live ? "Screen sharing stopped: the connection was lost." : "Could not connect to the class server for screen sharing.", nil)
            default:
                break
            }
        }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}
    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}
    /// Not signalled; see the type comment.
    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}
    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {}
}

/// VP8 only. Browser screen shares reach bbb-webrtc-sfu as VP8 (its mediasoup router offers nothing
/// else) and the recorder writes them to WebM, so the iPad share uses the same codec.
final class Vp8OnlyEncoderFactory: NSObject, RTCVideoEncoderFactory {
    func createEncoder(_ info: RTCVideoCodecInfo) -> RTCVideoEncoder? {
        info.name == kRTCVideoCodecVp8Name ? RTCVideoEncoderVP8.vp8Encoder() : nil
    }

    func supportedCodecs() -> [RTCVideoCodecInfo] {
        [RTCVideoCodecInfo(name: kRTCVideoCodecVp8Name)]
    }
}

/// The bbb-webrtc-sfu WebSocket, on Network.framework so the server's WebSocket ping frames
/// (every 20 s) are answered automatically. Events arrive on the given queue.
final class SfuSocket {
    enum Event {
        case open
        case message(String)
        case closed(Error?)
    }

    private let connection: NWConnection
    private let queue: DispatchQueue
    private let onEvent: (Event) -> Void
    private var done = false

    init(url: URL, headers: [(name: String, value: String)], queue: DispatchQueue, onEvent: @escaping (Event) -> Void) {
        let webSocket = NWProtocolWebSocket.Options()
        webSocket.autoReplyPing = true
        webSocket.maximumMessageSize = 1 << 20
        webSocket.setAdditionalHeaders(headers)
        let parameters = NWParameters(tls: NWProtocolTLS.Options(), tcp: NWProtocolTCP.Options())
        parameters.defaultProtocolStack.applicationProtocols.insert(webSocket, at: 0)
        connection = NWConnection(to: .url(url), using: parameters)
        self.queue = queue
        self.onEvent = onEvent
    }

    func open() {
        connection.stateUpdateHandler = { [weak self] state in
            guard let self = self else { return }
            switch state {
            case .ready:
                self.onEvent(.open)
                self.receive()
            case let .failed(error), let .waiting(error):
                self.finish(error)
            case .cancelled:
                self.finish(nil)
            default:
                break
            }
        }
        connection.start(queue: queue)
    }

    func send(_ text: String) {
        guard !done else { return }
        let metadata = NWProtocolWebSocket.Metadata(opcode: .text)
        let context = NWConnection.ContentContext(identifier: "text", metadata: [metadata])
        connection.send(content: text.data(using: .utf8), contentContext: context, isComplete: true, completion: .contentProcessed { _ in })
    }

    func close() {
        guard !done else { return }
        done = true
        let metadata = NWProtocolWebSocket.Metadata(opcode: .close)
        metadata.closeCode = .protocolCode(.normalClosure)
        let context = NWConnection.ContentContext(identifier: "close", metadata: [metadata])
        connection.send(content: nil, contentContext: context, isComplete: true, completion: .contentProcessed { [connection] _ in
            connection.cancel()
        })
    }

    private func receive() {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self = self, !self.done else { return }
            if let error = error {
                self.finish(error)
                return
            }
            if let metadata = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata {
                switch metadata.opcode {
                case .text:
                    if let data = data, let text = String(data: data, encoding: .utf8) { self.onEvent(.message(text)) }
                case .close:
                    self.finish(nil)
                    return
                default:
                    break
                }
            }
            self.receive()
        }
    }

    private func finish(_ error: Error?) {
        guard !done else { return }
        done = true
        connection.cancel()
        onEvent(.closed(error))
    }
}
