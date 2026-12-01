import UIKit

/// "Share your screen", shown before iOS's own broadcast sheet: the device-sound choice and a clear
/// Start sharing button (Meet style, the same sheet as the Android app's).
///
/// Device sound starts OFF on iOS: ReplayKit records everything the iPad plays, the class itself
/// included (Android can leave the app's own sound out, iOS cannot), so students would hear the
/// class twice. The teacher turns it on for a video.
final class ShareSheetViewController: UIViewController {

    private static let actionBlue = UIColor(red: 0x1A / 255.0, green: 0x73 / 255.0, blue: 0xE8 / 255.0, alpha: 1)

    private let onStart: (_ shareAudio: Bool) -> Void
    private let audioSwitch = UISwitch()

    init(onStart: @escaping (_ shareAudio: Bool) -> Void) {
        self.onStart = onStart
        super.init(nibName: nil, bundle: nil)
        if UIDevice.current.userInterfaceIdiom == .pad {
            modalPresentationStyle = .formSheet
            preferredContentSize = CGSize(width: 460, height: 330)
        } else {
            modalPresentationStyle = .pageSheet
            if let sheet = sheetPresentationController {
                sheet.detents = [.medium()]
                sheet.prefersGrabberVisible = true
            }
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground

        let title = label("Share your screen", style: .title3, weight: .semibold)

        let audioTitle = label("Share device audio", style: .body, weight: .regular)
        audioSwitch.isOn = false
        audioSwitch.onTintColor = Self.actionBlue
        let audioRow = UIStackView(arrangedSubviews: [audioTitle, audioSwitch])
        audioRow.alignment = .center
        audioRow.spacing = 12
        let audioHint = label(
            "Sound from videos and apps you play. The class sound is included too, so turn this on only while you play a video.",
            style: .footnote,
            weight: .regular
        )
        audioHint.textColor = .secondaryLabel

        let device = UIDevice.current.userInterfaceIdiom == .pad ? "iPad" : "iPhone"
        let next = label(
            "Next, your \(device) asks you to start the broadcast. Your whole screen is shared, so close anything private first.",
            style: .subheadline,
            weight: .regular
        )

        let cancel = UIButton(type: .system)
        var cancelConfig = UIButton.Configuration.plain()
        cancelConfig.title = "Cancel"
        cancelConfig.baseForegroundColor = Self.actionBlue
        cancel.configuration = cancelConfig
        cancel.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)

        let start = UIButton(type: .system)
        var startConfig = UIButton.Configuration.filled()
        startConfig.title = "Start sharing"
        startConfig.baseBackgroundColor = Self.actionBlue
        startConfig.baseForegroundColor = .white
        startConfig.cornerStyle = .capsule
        startConfig.contentInsets = NSDirectionalEdgeInsets(top: 10, leading: 20, bottom: 10, trailing: 20)
        start.configuration = startConfig
        start.addTarget(self, action: #selector(startTapped), for: .touchUpInside)

        let spacer = UIView()
        let buttons = UIStackView(arrangedSubviews: [spacer, cancel, start])
        buttons.alignment = .center
        buttons.spacing = 8

        let stack = UIStackView(arrangedSubviews: [title, audioRow, audioHint, next, buttons])
        stack.axis = .vertical
        stack.spacing = 12
        stack.setCustomSpacing(4, after: audioRow)
        stack.setCustomSpacing(20, after: next)
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor, constant: 24),
            stack.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor, constant: -24),
            stack.bottomAnchor.constraint(lessThanOrEqualTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -16),
        ])
    }

    private func label(_ text: String, style: UIFont.TextStyle, weight: UIFont.Weight) -> UILabel {
        let label = UILabel()
        label.text = text
        label.numberOfLines = 0
        let base = UIFont.preferredFont(forTextStyle: style)
        label.font = UIFontMetrics(forTextStyle: style).scaledFont(for: .systemFont(ofSize: base.pointSize, weight: weight))
        label.adjustsFontForContentSizeCategory = true
        return label
    }

    @objc private func cancelTapped() {
        dismiss(animated: true)
    }

    @objc private func startTapped() {
        let shareAudio = audioSwitch.isOn
        dismiss(animated: true) { [onStart] in onStart(shareAudio) }
    }
}
