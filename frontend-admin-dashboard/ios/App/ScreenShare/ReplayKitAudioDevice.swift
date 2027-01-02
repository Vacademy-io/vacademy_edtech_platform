import AVFoundation
import CoreMedia
@preconcurrency import WebRTC

/// WebRTC's "microphone" for the screen share: the device sound ReplayKit hands the extension
/// (`.audioApp`), never an actual microphone. The teacher's voice stays with the class page, as on a
/// laptop, where a screen share carries the tab/system sound only.
///
/// ReplayKit delivers app audio in its own format (often 44.1 kHz stereo, sometimes big-endian
/// 16-bit) and in bursts; WebRTC wants 10 ms of 48 kHz mono per call. This converts and re-chunks.
/// Muted, it sends silence: Opus DTX (negotiated by the publisher) then sends almost nothing.
final class ReplayKitAudioDevice: NSObject, RTCAudioDevice, @unchecked Sendable {

    private static let sampleRate = 48_000.0
    private static let chunkFrames = 480 // 10 ms

    private let lock = NSLock()
    private weak var delegate: RTCAudioDeviceDelegate?
    private var recording = false
    private var muted = false
    private var pending: [Int16] = []
    private var sampleTime: Float64 = 0
    private var converter: AVAudioConverter?
    private var converterInput: AVAudioFormat?
    private let outputFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: sampleRate, channels: 1, interleaved: true)!

    /// Silence instead of the device sound (the class page's "Mute audio").
    func setMuted(_ value: Bool) {
        lock.lock()
        muted = value
        lock.unlock()
    }

    /// ReplayKit's thread: one `.audioApp` sample buffer.
    func push(_ sampleBuffer: CMSampleBuffer) {
        lock.lock()
        let active = recording && delegate != nil
        lock.unlock()
        guard active, let samples = convert(sampleBuffer), !samples.isEmpty else { return }

        lock.lock()
        pending.append(contentsOf: muted ? [Int16](repeating: 0, count: samples.count) : samples)
        // Never let a stalled consumer grow memory (the extension has ~50 MB): keep at most 1 s.
        if pending.count > Int(Self.sampleRate) { pending.removeFirst(pending.count - Int(Self.sampleRate)) }
        var chunks: [[Int16]] = []
        while pending.count >= Self.chunkFrames {
            chunks.append(Array(pending.prefix(Self.chunkFrames)))
            pending.removeFirst(Self.chunkFrames)
        }
        let delegate = self.delegate
        lock.unlock()

        guard let delegate = delegate else { return }
        for chunk in chunks { deliver(chunk, to: delegate) }
    }

    private func deliver(_ chunk: [Int16], to delegate: RTCAudioDeviceDelegate) {
        var flags = AudioUnitRenderActionFlags()
        var timestamp = AudioTimeStamp()
        timestamp.mFlags = .sampleTimeValid
        timestamp.mSampleTime = sampleTime
        sampleTime += Float64(chunk.count)
        var samples = chunk
        samples.withUnsafeMutableBytes { raw in
            var list = AudioBufferList(
                mNumberBuffers: 1,
                mBuffers: AudioBuffer(mNumberChannels: 1, mDataByteSize: UInt32(raw.count), mData: raw.baseAddress)
            )
            _ = delegate.deliverRecordedData(&flags, &timestamp, 1, UInt32(chunk.count), &list, nil, nil)
        }
    }

    /// Any ReplayKit PCM → 48 kHz mono 16-bit.
    private func convert(_ sampleBuffer: CMSampleBuffer) -> [Int16]? {
        guard let description = CMSampleBufferGetFormatDescription(sampleBuffer),
              let streamDescription = CMAudioFormatDescriptionGetStreamBasicDescription(description) else { return nil }
        var asbd = streamDescription.pointee
        let frames = CMSampleBufferGetNumSamples(sampleBuffer)
        guard frames > 0, asbd.mFormatID == kAudioFormatLinearPCM else { return nil }
        let bigEndian = asbd.mFormatFlags & kAudioFormatFlagIsBigEndian != 0
        asbd.mFormatFlags &= ~kAudioFormatFlagIsBigEndian
        guard let inputFormat = AVAudioFormat(streamDescription: &asbd),
              let input = AVAudioPCMBuffer(pcmFormat: inputFormat, frameCapacity: AVAudioFrameCount(frames)) else { return nil }
        input.frameLength = AVAudioFrameCount(frames)
        guard CMSampleBufferCopyPCMDataIntoAudioBufferList(
            sampleBuffer, at: 0, frameCount: Int32(frames), into: input.mutableAudioBufferList
        ) == noErr else { return nil }
        if bigEndian { Self.swapBytes(input.mutableAudioBufferList, bitsPerSample: asbd.mBitsPerChannel) }

        if converter == nil || converterInput != inputFormat {
            converter = AVAudioConverter(from: inputFormat, to: outputFormat)
            converterInput = inputFormat
        }
        guard let converter = converter else { return nil }
        let capacity = AVAudioFrameCount(Double(frames) * Self.sampleRate / asbd.mSampleRate) + 32
        guard let output = AVAudioPCMBuffer(pcmFormat: outputFormat, frameCapacity: capacity) else { return nil }
        var handedOver = false
        var error: NSError?
        let status = converter.convert(to: output, error: &error) { _, inputStatus in
            if handedOver {
                inputStatus.pointee = .noDataNow
                return nil
            }
            handedOver = true
            inputStatus.pointee = .haveData
            return input
        }
        guard status != .error, let data = output.int16ChannelData else { return nil }
        return Array(UnsafeBufferPointer(start: data[0], count: Int(output.frameLength)))
    }

    private static func swapBytes(_ list: UnsafeMutablePointer<AudioBufferList>, bitsPerSample: UInt32) {
        for buffer in UnsafeMutableAudioBufferListPointer(list) {
            guard let data = buffer.mData else { continue }
            if bitsPerSample == 16 {
                let words = data.assumingMemoryBound(to: UInt16.self)
                for i in 0..<Int(buffer.mDataByteSize) / 2 { words[i] = words[i].byteSwapped }
            } else if bitsPerSample == 32 {
                let words = data.assumingMemoryBound(to: UInt32.self)
                for i in 0..<Int(buffer.mDataByteSize) / 4 { words[i] = words[i].byteSwapped }
            }
        }
    }

    // MARK: RTCAudioDevice — recording only; this process never plays anything.

    var deviceInputSampleRate: Double { Self.sampleRate }
    var inputIOBufferDuration: TimeInterval { Double(Self.chunkFrames) / Self.sampleRate }
    var inputNumberOfChannels: Int { 1 }
    var inputLatency: TimeInterval { 0 }
    var deviceOutputSampleRate: Double { Self.sampleRate }
    var outputIOBufferDuration: TimeInterval { Double(Self.chunkFrames) / Self.sampleRate }
    var outputNumberOfChannels: Int { 1 }
    var outputLatency: TimeInterval { 0 }

    var isInitialized: Bool {
        lock.lock()
        defer { lock.unlock() }
        return delegate != nil
    }

    func initialize(with delegate: RTCAudioDeviceDelegate) -> Bool {
        lock.lock()
        self.delegate = delegate
        lock.unlock()
        return true
    }

    func terminateDevice() -> Bool {
        lock.lock()
        delegate = nil
        recording = false
        pending.removeAll()
        lock.unlock()
        return true
    }

    var isPlayoutInitialized: Bool { true }
    func initializePlayout() -> Bool { true }
    var isPlaying: Bool { false }
    func startPlayout() -> Bool { true }
    func stopPlayout() -> Bool { true }

    var isRecordingInitialized: Bool { true }
    func initializeRecording() -> Bool { true }

    var isRecording: Bool {
        lock.lock()
        defer { lock.unlock() }
        return recording
    }

    func startRecording() -> Bool {
        lock.lock()
        recording = true
        lock.unlock()
        return true
    }

    func stopRecording() -> Bool {
        lock.lock()
        recording = false
        pending.removeAll()
        lock.unlock()
        return true
    }
}
