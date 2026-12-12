import Accelerate
import AVKit
import UIKit
import WebKit

/// Picture-in-picture for the class, Google Meet style, on iOS's video-call PiP (iOS 15+).
///
/// iOS cannot put a web page in the small window, so this draws it natively: while the teacher
/// shares, the shared screen itself (a small copy the broadcast extension hands over through
/// PreviewFrameBuffer, as the Android app's PiP shows); otherwise "Live class" and the others in the
/// class as their BBB avatars; plus the "Presenting" badge and new chat / private messages as cards. The class page supplies all of it through
/// `window.__vacademyMeet.pipSnapshot()` (vacademy_meet_toolbar.js), read every 1.5 s while the
/// window is up; setPip(true) there also closes BBB's chat panel so BBB raises its chat alerts.
///
/// The window opens by itself when the teacher leaves the app (e.g. to the app being shared).
final class MeetPipController: NSObject, AVPictureInPictureControllerDelegate {

    private static let pollInterval: TimeInterval = 1.5

    private let content = MeetPipViewController()
    private var controller: AVPictureInPictureController?
    private weak var webView: WKWebView?
    private var timer: Timer?
    private var previewObserver: DarwinObserver?
    private var previewReader: PreviewFrameBuffer?

    init(webView: WKWebView) {
        self.webView = webView
        super.init()
        guard AVPictureInPictureController.isPictureInPictureSupported() else { return }
        let source = AVPictureInPictureController.ContentSource(
            activeVideoCallSourceView: webView,
            contentViewController: content
        )
        let controller = AVPictureInPictureController(contentSource: source)
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        controller.delegate = self
        self.controller = controller
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        stopPreview()
        controller?.stopPictureInPicture()
        controller?.delegate = nil
        controller = nil
    }

    private func startPreview() {
        MeetShared.setPreviewWanted(true)
        previewObserver = DarwinObserver(.previewFrame) { [weak self] in self?.showPreviewFrame() }
        showPreviewFrame()
    }

    private func stopPreview() {
        MeetShared.setPreviewWanted(false)
        previewObserver = nil
    }

    private func showPreviewFrame() {
        if previewReader == nil { previewReader = PreviewFrameBuffer(writable: false) }
        guard let frame = previewReader?.read() else { return }
        content.showPreview(frame)
    }

    private func setPagePip(_ on: Bool) {
        webView?.evaluateJavaScript("window.__vacademyMeet&&window.__vacademyMeet.setPip(\(on))", completionHandler: nil)
    }

    private func poll() {
        webView?.evaluateJavaScript("window.__vacademyMeet&&window.__vacademyMeet.pipSnapshot?window.__vacademyMeet.pipSnapshot():''") { [weak self] result, _ in
            guard let self = self, let text = result as? String, let data = text.data(using: .utf8),
                  let snapshot = try? JSONDecoder().decode(MeetPipViewController.Snapshot.self, from: data) else { return }
            self.content.show(snapshot)
        }
    }

    // MARK: AVPictureInPictureControllerDelegate

    func pictureInPictureControllerWillStartPictureInPicture(_ controller: AVPictureInPictureController) {
        setPagePip(true)
        startPreview()
        poll()
        timer?.invalidate()
        timer = Timer.scheduledTimer(withTimeInterval: Self.pollInterval, repeats: true) { [weak self] _ in self?.poll() }
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) {
        timer?.invalidate()
        timer = nil
        stopPreview()
        setPagePip(false)
        content.clearChats()
    }

    func pictureInPictureController(
        _ controller: AVPictureInPictureController,
        failedToStartPictureInPictureWithError error: Error
    ) {
        NSLog("[VacademyMeet] PiP did not start: %@", String(describing: error))
    }

    func pictureInPictureController(
        _ controller: AVPictureInPictureController,
        restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void
    ) {
        completionHandler(true)
    }
}

/// What the small window shows. Sized by iOS; laid out for anything from ~200 pt wide up.
final class MeetPipViewController: AVPictureInPictureVideoCallViewController {

    struct Person: Decodable {
        let name: String
        let initials: String
        let color: String
    }

    struct Chat: Decodable {
        let sender: String
        let text: String
        let `private`: Bool
    }

    struct Snapshot: Decodable {
        let sharing: String
        let people: [Person]
        let total: Int
        let chats: [Chat]
    }

    private static let background = UIColor(red: 0x06 / 255.0, green: 0x17 / 255.0, blue: 0x2A / 255.0, alpha: 1)
    private static let blue = UIColor(red: 0x1A / 255.0, green: 0x73 / 255.0, blue: 0xE8 / 255.0, alpha: 1)
    private static let linkBlue = UIColor(red: 0x8A / 255.0, green: 0xB4 / 255.0, blue: 0xF8 / 255.0, alpha: 1)
    private static let cardBackground = UIColor(red: 0x20 / 255.0, green: 0x21 / 255.0, blue: 0x24 / 255.0, alpha: 1)
    private static let chatSeconds: TimeInterval = 7
    private static let maxAvatars = 5

    private let stage = CaptureHiddenView()
    private let preview = UIImageView()
    private var centerStack: UIStackView!
    private var showingPreview = false
    private let icon = UIImageView()
    private let iconCircle = UIView()
    private let titleLabel = UILabel()
    private let subtitleLabel = UILabel()
    private let people = UIStackView()
    private let badge = PaddedLabel()
    private let chats = UIStackView()
    private var peopleKey = ""
    private var sharing: Bool?

    override func viewDidLoad() {
        super.viewDidLoad()
        preferredContentSize = CGSize(width: 1280, height: 720)
        view.backgroundColor = Self.background
        stage.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stage)
        NSLayoutConstraint.activate([
            stage.topAnchor.constraint(equalTo: view.topAnchor),
            stage.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            stage.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            stage.trailingAnchor.constraint(equalTo: view.trailingAnchor),
        ])
        let container = stage.content
        container.backgroundColor = Self.background

        // The shared screen, full window, under the badge and the chat cards.
        preview.contentMode = .scaleAspectFit
        preview.backgroundColor = .black
        preview.isHidden = true
        preview.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(preview)

        iconCircle.backgroundColor = Self.blue
        iconCircle.layer.cornerRadius = 22
        icon.tintColor = .white
        icon.contentMode = .scaleAspectFit
        icon.translatesAutoresizingMaskIntoConstraints = false
        iconCircle.addSubview(icon)

        titleLabel.textColor = UIColor(red: 0xE8 / 255.0, green: 0xEA / 255.0, blue: 0xED / 255.0, alpha: 1)
        titleLabel.font = .systemFont(ofSize: 15, weight: .semibold)
        titleLabel.textAlignment = .center
        subtitleLabel.textColor = UIColor(red: 0x9A / 255.0, green: 0xA0 / 255.0, blue: 0xA6 / 255.0, alpha: 1)
        subtitleLabel.font = .systemFont(ofSize: 12)
        subtitleLabel.textAlignment = .center
        subtitleLabel.numberOfLines = 2
        people.axis = .horizontal
        people.spacing = 6

        let center = UIStackView(arrangedSubviews: [iconCircle, titleLabel, subtitleLabel, people])
        center.axis = .vertical
        center.alignment = .center
        center.spacing = 6
        center.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(center)
        centerStack = center

        badge.text = "\u{25CF} Presenting"
        badge.textColor = .white
        badge.font = .systemFont(ofSize: 11, weight: .semibold)
        badge.backgroundColor = UIColor(red: 0xDC / 255.0, green: 0x26 / 255.0, blue: 0x26 / 255.0, alpha: 1)
        badge.layer.cornerRadius = 10
        badge.layer.masksToBounds = true
        badge.isHidden = true
        badge.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(badge)

        chats.axis = .vertical
        chats.alignment = .leading
        chats.spacing = 4
        chats.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(chats)

        NSLayoutConstraint.activate([
            preview.topAnchor.constraint(equalTo: container.topAnchor),
            preview.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            preview.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            preview.trailingAnchor.constraint(equalTo: container.trailingAnchor),

            iconCircle.widthAnchor.constraint(equalToConstant: 44),
            iconCircle.heightAnchor.constraint(equalToConstant: 44),
            icon.centerXAnchor.constraint(equalTo: iconCircle.centerXAnchor),
            icon.centerYAnchor.constraint(equalTo: iconCircle.centerYAnchor),
            icon.widthAnchor.constraint(equalToConstant: 22),
            icon.heightAnchor.constraint(equalToConstant: 22),

            center.centerXAnchor.constraint(equalTo: container.centerXAnchor),
            center.centerYAnchor.constraint(equalTo: container.centerYAnchor),
            center.leadingAnchor.constraint(greaterThanOrEqualTo: container.leadingAnchor, constant: 12),
            center.trailingAnchor.constraint(lessThanOrEqualTo: container.trailingAnchor, constant: -12),

            badge.topAnchor.constraint(equalTo: container.topAnchor, constant: 6),
            badge.leadingAnchor.constraint(equalTo: container.leadingAnchor, constant: 6),

            chats.leadingAnchor.constraint(equalTo: container.leadingAnchor, constant: 6),
            chats.trailingAnchor.constraint(lessThanOrEqualTo: container.trailingAnchor, constant: -6),
            chats.bottomAnchor.constraint(equalTo: container.bottomAnchor, constant: -6),
        ])
        apply(sharing: false)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // The smallest windows: no icon / subtitle, one chat card.
        let small = view.bounds.height < 150
        iconCircle.isHidden = small
        subtitleLabel.isHidden = small
        for (index, card) in chats.arrangedSubviews.enumerated() {
            card.isHidden = small && index < chats.arrangedSubviews.count - 1
        }
    }

    func show(_ snapshot: Snapshot) {
        loadViewIfNeeded()
        apply(sharing: snapshot.sharing != "idle")
        showPeople(snapshot.people, total: snapshot.total)
        for chat in snapshot.chats { addChat(chat) }
    }

    func clearChats() {
        chats.arrangedSubviews.forEach { $0.removeFromSuperview() }
    }

    /// The shared screen replaces the "You are presenting" card while frames arrive.
    func showPreview(_ frame: PreviewFrameBuffer.Frame) {
        loadViewIfNeeded()
        guard sharing == true, let image = Self.image(from: frame) else { return }
        preview.image = image
        if !showingPreview {
            showingPreview = true
            preview.isHidden = false
            centerStack.isHidden = true
        }
    }

    private func apply(sharing: Bool) {
        guard sharing != self.sharing else { return }
        self.sharing = sharing
        if !sharing {
            showingPreview = false
            preview.isHidden = true
            preview.image = nil
            centerStack?.isHidden = false
        }
        icon.image = UIImage(systemName: sharing ? "display" : "person.2.fill")
        titleLabel.text = sharing ? "You are presenting" : "Live class"
        subtitleLabel.text = sharing ? "Everyone in the class can see your screen" : "Tap to go back to the class"
        badge.isHidden = !sharing
    }

    private func showPeople(_ list: [Person], total: Int) {
        let shown = Array(list.prefix(Self.maxAvatars))
        let key = "\(total):" + shown.map { $0.name + $0.color }.joined(separator: ",")
        guard key != peopleKey else { return }
        peopleKey = key
        people.arrangedSubviews.forEach { $0.removeFromSuperview() }
        for person in shown {
            people.addArrangedSubview(avatar(person.initials.capitalized, color: UIColor(hex: person.color) ?? UIColor(white: 0.37, alpha: 1)))
        }
        if total > shown.count {
            people.addArrangedSubview(avatar("+\(total - shown.count)", color: UIColor(white: 0.24, alpha: 1)))
        }
        people.isHidden = people.arrangedSubviews.isEmpty
    }

    private func avatar(_ text: String, color: UIColor) -> UIView {
        let label = UILabel()
        label.text = text
        label.textColor = .white
        label.font = .systemFont(ofSize: 11, weight: .semibold)
        label.textAlignment = .center
        label.backgroundColor = color
        label.layer.cornerRadius = 14
        label.layer.masksToBounds = true
        label.translatesAutoresizingMaskIntoConstraints = false
        NSLayoutConstraint.activate([
            label.widthAnchor.constraint(equalToConstant: 28),
            label.heightAnchor.constraint(equalToConstant: 28),
        ])
        return label
    }

    private func addChat(_ chat: Chat) {
        let card = UIView()
        card.backgroundColor = Self.cardBackground
        card.layer.cornerRadius = 10

        let initial = UILabel()
        initial.text = String((chat.sender.isEmpty ? "?" : chat.sender).prefix(1)).uppercased()
        initial.textColor = .white
        initial.font = .systemFont(ofSize: 11, weight: .semibold)
        initial.textAlignment = .center
        initial.backgroundColor = Self.blue
        initial.layer.cornerRadius = 11
        initial.layer.masksToBounds = true

        let name = UILabel()
        let who = NSMutableAttributedString(
            string: chat.sender.isEmpty ? "New message" : chat.sender,
            attributes: [.foregroundColor: Self.linkBlue, .font: UIFont.systemFont(ofSize: 11, weight: .semibold)]
        )
        if chat.private {
            who.append(NSAttributedString(
                string: " \u{00B7} private",
                attributes: [.foregroundColor: UIColor(white: 0.62, alpha: 1), .font: UIFont.systemFont(ofSize: 11)]
            ))
        }
        name.attributedText = who
        name.lineBreakMode = .byTruncatingTail

        let text = UILabel()
        text.text = chat.text
        text.textColor = UIColor(red: 0xE8 / 255.0, green: 0xEA / 255.0, blue: 0xED / 255.0, alpha: 1)
        text.font = .systemFont(ofSize: 12)
        text.numberOfLines = 2

        let body = UIStackView(arrangedSubviews: [name, text])
        body.axis = .vertical
        body.spacing = 1
        let row = UIStackView(arrangedSubviews: [initial, body])
        row.alignment = .top
        row.spacing = 7
        row.translatesAutoresizingMaskIntoConstraints = false
        card.addSubview(row)
        NSLayoutConstraint.activate([
            initial.widthAnchor.constraint(equalToConstant: 22),
            initial.heightAnchor.constraint(equalToConstant: 22),
            row.topAnchor.constraint(equalTo: card.topAnchor, constant: 6),
            row.bottomAnchor.constraint(equalTo: card.bottomAnchor, constant: -6),
            row.leadingAnchor.constraint(equalTo: card.leadingAnchor, constant: 6),
            row.trailingAnchor.constraint(equalTo: card.trailingAnchor, constant: -10),
        ])

        chats.addArrangedSubview(card)
        while chats.arrangedSubviews.count > 2 { chats.arrangedSubviews.first?.removeFromSuperview() }
        view.setNeedsLayout()
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.chatSeconds) { [weak card] in
            card?.removeFromSuperview()
        }
    }
}

extension MeetPipViewController {
    /// NV12 → RGB on the CPU (vImage): an app in PiP runs in the background, where the GPU is off limits.
    static func image(from frame: PreviewFrameBuffer.Frame) -> UIImage? {
        let width = frame.width
        let height = frame.height
        let fullRange = frame.pixelFormat == kCVPixelFormatType_420YpCbCr8BiPlanarFullRange
        var range = fullRange
            ? vImage_YpCbCrPixelRange(Yp_bias: 0, CbCr_bias: 128, YpRangeMax: 255, CbCrRangeMax: 255, YpMax: 255, YpMin: 0, CbCrMax: 255, CbCrMin: 0)
            : vImage_YpCbCrPixelRange(Yp_bias: 16, CbCr_bias: 128, YpRangeMax: 235, CbCrRangeMax: 240, YpMax: 235, YpMin: 16, CbCrMax: 240, CbCrMin: 16)
        var conversion = vImage_YpCbCrToARGB()
        guard vImageConvert_YpCbCrToARGB_GenerateConversion(
            kvImage_YpCbCrToARGBMatrix_ITU_R_709_2, &range, &conversion, kvImage420Yp8_CbCr8, kvImageARGB8888, vImage_Flags(kvImageNoFlags)
        ) == kvImageNoError else { return nil }

        var luma = frame.luma
        var chroma = frame.chroma
        var argb = Data(count: width * height * 4)
        let status: vImage_Error = luma.withUnsafeMutableBytes { lumaBytes in
            chroma.withUnsafeMutableBytes { chromaBytes in
                argb.withUnsafeMutableBytes { argbBytes in
                    var source = vImage_Buffer(data: lumaBytes.baseAddress, height: vImagePixelCount(height), width: vImagePixelCount(width), rowBytes: width)
                    var sourceChroma = vImage_Buffer(data: chromaBytes.baseAddress, height: vImagePixelCount(height / 2), width: vImagePixelCount(width / 2), rowBytes: width)
                    var target = vImage_Buffer(data: argbBytes.baseAddress, height: vImagePixelCount(height), width: vImagePixelCount(width), rowBytes: width * 4)
                    return vImageConvert_420Yp8_CbCr8ToARGB8888(&source, &sourceChroma, &target, &conversion, nil, 255, vImage_Flags(kvImageNoFlags))
                }
            }
        }
        guard status == kvImageNoError, let provider = CGDataProvider(data: argb as CFData),
              let cgImage = CGImage(
                width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: width * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipFirst.rawValue),
                provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent
              ) else { return nil }
        return UIImage(cgImage: cgImage, scale: 1, orientation: Self.uiOrientation(exif: frame.orientation))
    }

    /// ReplayKit's buffers stay in the panel's native orientation. Its left/right tags mean "turn
    /// clockwise / counter-clockwise to show" (the publisher maps .left to a 90° clockwise turn for
    /// the class, which students see upright), i.e. the opposite of UIImage's .left/.right.
    private static func uiOrientation(exif: UInt32) -> UIImage.Orientation {
        switch CGImagePropertyOrientation(rawValue: exif) ?? .up {
        case .up: return .up
        case .upMirrored: return .upMirrored
        case .down: return .down
        case .downMirrored: return .downMirrored
        case .left: return .right
        case .leftMirrored: return .rightMirrored
        case .right: return .left
        case .rightMirrored: return .leftMirrored
        @unknown default: return .up
        }
    }
}

/// Content iOS leaves out of screenshots, screen recordings and broadcasts (the secure text-entry
/// canvas). The iPad always shares its whole screen, so without this the class would see this PiP
/// window — private-message cards included — and an endless window-in-window picture. Where the
/// canvas is not there (a future iOS), the content simply shows normally.
private final class CaptureHiddenView: UIView {
    let content = UIView()
    private let field = UITextField()
    private var canvas: UIView?

    override init(frame: CGRect) {
        super.init(frame: frame)
        field.isSecureTextEntry = true
        field.isUserInteractionEnabled = false
        addSubview(field)
        field.layoutIfNeeded()
        canvas = field.subviews.first
        (canvas ?? self).addSubview(content)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        field.frame = bounds
        canvas?.frame = bounds
        content.frame = bounds
    }
}

/// A label with room around its text (the "Presenting" pill).
private final class PaddedLabel: UILabel {
    private let insets = UIEdgeInsets(top: 4, left: 8, bottom: 4, right: 8)

    override func drawText(in rect: CGRect) {
        super.drawText(in: rect.inset(by: insets))
    }

    override var intrinsicContentSize: CGSize {
        let size = super.intrinsicContentSize
        return CGSize(width: size.width + insets.left + insets.right, height: size.height + insets.top + insets.bottom)
    }
}

private extension UIColor {
    /// "#RRGGBB" (BBB's avatar colours).
    convenience init?(hex: String) {
        let digits = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        guard digits.count == 6, let value = UInt32(digits, radix: 16) else { return nil }
        self.init(
            red: CGFloat((value >> 16) & 0xFF) / 255,
            green: CGFloat((value >> 8) & 0xFF) / 255,
            blue: CGFloat(value & 0xFF) / 255,
            alpha: 1
        )
    }
}
