import ReplayKit
import UIKit
import WebKit

/// The teacher's live class (BBB HTML5 client) inside the app, full screen, as on Android.
///
/// The share button sits in BBB's own action bar, after the camera button (vacademy_meet_toolbar.js,
/// the same script the Android app injects; this app bundles that file). A tap reaches this screen
/// through `webkit.messageHandlers.vacademyMeet`.
///
/// iPadOS has no getDisplayMedia in Safari or WKWebView, so the share itself is the app's broadcast
/// upload extension (ScreenShare.appex): iOS hands it the whole screen, and it publishes to
/// bbb-webrtc-sfu with the teacher's session, which this screen saves to the App Group first.
/// The page keeps doing everything else (audio, webcam, chat, whiteboard) as it does in Safari.
final class MeetViewController: UIViewController, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {

    private static let extensionName = "ScreenShare.appex"
    private static let messageHandler = "vacademyMeet"

    /// BBB user settings that must be in place before the client starts: chat pop-up alerts on
    /// (BBB's default is off), so messages show while the chat panel is closed and in PiP.
    private static let preferencesScript = """
    (function(){try{var k='BBB_changed_settings_application';
    var v=JSON.parse(sessionStorage.getItem(k)||'{}')||{};
    if(typeof v!=='object')v={};
    if(v.chatPushAlerts===undefined){v.chatPushAlerts=true;sessionStorage.setItem(k,JSON.stringify(v));}
    }catch(e){}})();
    """

    /// The teacher's session (BBB keeps it in sessionStorage under a "BBB_" prefix).
    private static let readClassScript = """
    (function(){try{
    var s=function(k){var v=sessionStorage.getItem('BBB_'+k);if(v==null)return '';try{return JSON.parse(v)||'';}catch(e){return v;}};
    return JSON.stringify({
    sessionToken:String(s('sessionToken')||new URLSearchParams(location.search).get('sessionToken')||''),
    userId:String(s('userID')||''),userName:String(s('fullname')||'')});
    }catch(e){return '{}';}})()
    """

    private var meetingURL: URL
    private var sessionToken: String?
    private var sessionHost: String?
    private var pageUserAgent = ""
    private var firstPageFinished = false
    private var leaving = false

    private var webView: WKWebView!
    private let errorView = UIView()
    private var picker: RPSystemBroadcastPickerView?
    private var pip: MeetPipController?
    private var stateObserver: DarwinObserver?
    private var urlObservation: NSKeyValueObservation?
    private var activeObserver: NSObjectProtocol?

    init(url: URL) {
        meetingURL = url
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    deinit {
        urlObservation?.invalidate()
        if let activeObserver = activeObserver { NotificationCenter.default.removeObserver(activeObserver) }
    }

    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .all }

    /// True when this build carries the broadcast extension (white-label targets may not).
    private var canShareScreen: Bool {
        guard MeetShared.appGroupId != nil, let plugIns = Bundle.main.builtInPlugInsURL else { return false }
        return FileManager.default.fileExists(atPath: plugIns.appendingPathComponent(Self.extensionName).path)
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = UIColor(red: 0x06 / 255.0, green: 0x17 / 255.0, blue: 0x2A / 255.0, alpha: 1)
        buildWebView()
        buildErrorView()
        buildPicker()
        pip = MeetPipController(webView: webView)

        stateObserver = DarwinObserver(.stateChanged) { [weak self] in self?.pushShareState() }
        activeObserver = NotificationCenter.default.addObserver(
            forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main
        ) { [weak self] _ in self?.pushShareState() }
        webView.load(URLRequest(url: meetingURL))
    }

    /// Another class was started from the app while this one is open.
    func load(_ url: URL) {
        guard url != meetingURL else { return }
        MeetShared.post(.stopRequested)
        meetingURL = url
        sessionToken = nil
        sessionHost = nil
        firstPageFinished = false
        errorView.isHidden = true
        webView.load(URLRequest(url: url))
    }

    // MARK: layout

    private func buildWebView() {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.websiteDataStore = .default()
        // The same browser identity as Safari on this device, so BBB treats the class exactly as it
        // does when the teacher opens it in Safari today.
        config.applicationNameForUserAgent = Self.safariApplicationName()

        let content = config.userContentController
        content.add(WeakScriptMessageHandler(self), name: Self.messageHandler)
        content.addUserScript(WKUserScript(
            source: Self.onClassPagesOnly(Self.preferencesScript),
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        ))
        if let toolbar = Self.toolbarScript() {
            content.addUserScript(WKUserScript(
                source: Self.onClassPagesOnly(toolbar),
                injectionTime: .atDocumentEnd,
                forMainFrameOnly: true
            ))
        }

        webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = false
        webView.isOpaque = false
        webView.backgroundColor = view.backgroundColor
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        #if DEBUG
        // Safari Web Inspector on debug builds only (release builds stay closed).
        if #available(iOS 16.4, *) { webView.isInspectable = true }
        #endif
        webView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(webView)

        // Full screen inside the safe area: BBB's own top and action bars replace the old native bar.
        let safe = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            webView.topAnchor.constraint(equalTo: safe.topAnchor),
            webView.leadingAnchor.constraint(equalTo: safe.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: safe.trailingAnchor),
            webView.bottomAnchor.constraint(equalTo: safe.bottomAnchor),
        ])

        // BBB updates the address with history.replaceState; the token can show up there too.
        urlObservation = webView.observe(\.url, options: [.new]) { [weak self] webView, _ in
            DispatchQueue.main.async { self?.captureSessionToken(webView.url) }
        }
    }

    private func buildErrorView() {
        errorView.backgroundColor = view.backgroundColor
        errorView.isHidden = true
        errorView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(errorView)

        let message = UILabel()
        message.text = "Could not open the class. Check your internet connection and try again."
        message.textColor = .white
        message.numberOfLines = 0
        message.textAlignment = .center
        let retry = UIButton(type: .system)
        configure(retry, title: "Retry", color: UIColor(red: 0x1A / 255.0, green: 0x73 / 255.0, blue: 0xE8 / 255.0, alpha: 1))
        retry.addTarget(self, action: #selector(retryTapped), for: .touchUpInside)
        // With no BBB page there is no BBB "Leave": the way back to the app.
        let close = UIButton(type: .system)
        configure(close, title: "Close", color: UIColor(white: 0.25, alpha: 1))
        close.addTarget(self, action: #selector(closeTapped), for: .touchUpInside)
        let buttons = UIStackView(arrangedSubviews: [close, retry])
        buttons.spacing = 12

        let stack = UIStackView(arrangedSubviews: [message, buttons])
        stack.axis = .vertical
        stack.alignment = .center
        stack.spacing = 20
        stack.translatesAutoresizingMaskIntoConstraints = false
        errorView.addSubview(stack)

        NSLayoutConstraint.activate([
            errorView.topAnchor.constraint(equalTo: view.topAnchor),
            errorView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            errorView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            errorView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            stack.centerXAnchor.constraint(equalTo: errorView.centerXAnchor),
            stack.centerYAnchor.constraint(equalTo: errorView.centerYAnchor),
            stack.leadingAnchor.constraint(greaterThanOrEqualTo: errorView.leadingAnchor, constant: 32),
            stack.trailingAnchor.constraint(lessThanOrEqualTo: errorView.trailingAnchor, constant: -32),
        ])
    }

    private func configure(_ button: UIButton, title: String, color: UIColor) {
        var config = UIButton.Configuration.filled()
        config.title = title
        config.baseBackgroundColor = color
        config.baseForegroundColor = .white
        config.cornerStyle = .capsule
        config.contentInsets = NSDirectionalEdgeInsets(top: 9, leading: 18, bottom: 9, trailing: 18)
        button.configuration = config
    }

    /// The system broadcast picker, kept out of sight and tapped for the share button.
    private func buildPicker() {
        guard canShareScreen, let bundleId = Bundle.main.bundleIdentifier else { return }
        let picker = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 44, height: 44))
        picker.preferredExtension = bundleId + ".ScreenShare"
        picker.showsMicrophoneButton = false
        picker.alpha = 0.011
        picker.isUserInteractionEnabled = false
        view.insertSubview(picker, at: 0)
        self.picker = picker
    }

    // MARK: the class page → app (vacademy_meet_toolbar.js)

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.frameInfo.isMainFrame, let url = webView.url, isClassPage(url),
              let body = message.body as? [String: Any], let action = body["action"] as? String else { return }
        switch action {
        case "share":
            shareTapped(presenter: body["presenter"] as? Bool ?? false)
        case "onStopShare":
            MeetShared.post(.stopRequested)
        case "onToggleShareAudio":
            MeetShared.post(.toggleAudio)
        default:
            break // "controls": iOS's PiP window has no custom buttons
        }
    }

    /// Keeps the page's share button, bar and PiP card in step with the extension.
    private func pushShareState() {
        let state = MeetShared.shareState()
        let audio = MeetShared.shareAudio()
        webView.evaluateJavaScript(
            "window.__vacademyMeet&&window.__vacademyMeet.setShareState('\(state.rawValue)','\(audio.rawValue)')",
            completionHandler: nil
        )
    }

    // MARK: actions

    private func shareTapped(presenter: Bool) {
        if MeetShared.shareState() != .idle {
            MeetShared.post(.stopRequested)
            return
        }
        guard canShareScreen else {
            showMessage("Screen sharing is not available in this app.")
            return
        }
        // akka-apps EJECTS a non-presenter who publishes a screen share.
        guard presenter else {
            showMessage("Only the presenter can share the screen. Make yourself the presenter (+ menu \u{2192} Take presenter), then try again.")
            return
        }
        readClassState { [weak self] state in
            guard let self = self else { return }
            guard let token = self.sessionToken, let host = self.sessionHost else {
                self.showMessage("Join the class first, then share your screen.")
                return
            }
            let sheet = ShareSheetViewController { [weak self] shareAudio in
                self?.saveSessionAndShowPicker(
                    token: token, host: host, userId: state.userId, userName: state.userName, shareAudio: shareAudio
                )
            }
            self.present(sheet, animated: true)
        }
    }

    private func saveSessionAndShowPicker(token: String, host: String, userId: String, userName: String, shareAudio: Bool) {
        webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self] cookies in
            guard let self = self else { return }
            let header = cookies
                .filter { Self.cookie($0, matches: host) }
                .map { "\($0.name)=\($0.value)" }
                .joined(separator: "; ")
            MeetShared.saveSession(MeetShared.Session(
                host: host,
                sessionToken: token,
                cookie: header,
                userAgent: self.pageUserAgent,
                userId: userId,
                userName: userName,
                savedAt: Date(),
                shareAudio: shareAudio
            ))
            self.showBroadcastPicker()
        }
    }

    private func showBroadcastPicker() {
        guard let picker = picker else { return }
        for case let button as UIButton in picker.subviews {
            button.sendActions(for: .touchUpInside)
            return
        }
        showMessage("Screen sharing is not available on this device.")
    }

    private func leave() {
        guard !leaving else { return }
        leaving = true
        // Leaving the class page leaves the class; a share without its class makes no sense.
        MeetShared.post(.stopRequested)
        MeetShared.clearSession()
        stateObserver = nil
        pip?.stop()
        pip = nil
        urlObservation?.invalidate()
        webView.configuration.userContentController.removeScriptMessageHandler(forName: Self.messageHandler)
        webView.stopLoading()
        webView.loadHTMLString("", baseURL: nil)
        dismiss(animated: true)
    }

    @objc private func retryTapped() {
        errorView.isHidden = true
        webView.load(URLRequest(url: meetingURL))
    }

    @objc private func closeTapped() {
        leave()
    }

    private func showMessage(_ text: String) {
        let alert = UIAlertController(title: nil, message: text, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default))
        present(alert, animated: true)
    }

    // MARK: session token

    private func captureSessionToken(_ url: URL?) {
        guard let url = url, let host = url.host, MeetHosts.isAllowed(url),
              let token = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                  .queryItems?.first(where: { $0.name == "sessionToken" })?.value,
              !token.isEmpty else { return }
        sessionToken = token
        sessionHost = host
    }

    private struct ClassState {
        var userId = ""
        var userName = ""
    }

    private func readClassState(_ done: @escaping (ClassState) -> Void) {
        webView.evaluateJavaScript(Self.readClassScript) { [weak self] result, _ in
            var state = ClassState()
            guard let self = self else { return }
            if let text = result as? String, let data = text.data(using: .utf8),
               let object = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
                state.userId = object["userId"] as? String ?? ""
                state.userName = object["userName"] as? String ?? ""
                if let token = object["sessionToken"] as? String, !token.isEmpty,
                   let url = self.webView.url, let host = url.host, MeetHosts.isAllowed(url) {
                    self.sessionToken = token
                    self.sessionHost = host
                }
            }
            done(state)
        }
    }

    // MARK: helpers

    /// The BBB client's pages on the allowed class hosts.
    private func isClassPage(_ url: URL) -> Bool {
        guard url.scheme?.lowercased() == "https", MeetHosts.isAllowed(url) else { return false }
        return url.path.hasPrefix("/html5client") || url.path.hasPrefix("/bigbluebutton/")
    }

    /// Runs `source` only on the class pages of the allowed hosts (user scripts run on every page).
    private static func onClassPagesOnly(_ source: String) -> String {
        let hosts = (Bundle.main.object(forInfoDictionaryKey: "VacademyMeetHosts") as? [String] ?? []).map { $0.lowercased() }
        let hostList = (try? JSONSerialization.data(withJSONObject: hosts)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]"
        return """
        (function(){
        if (location.protocol !== 'https:' || \(hostList).indexOf(location.hostname.toLowerCase()) < 0) return;
        var p = location.pathname;
        if (p.indexOf('/html5client') !== 0 && p.indexOf('/bigbluebutton/') !== 0) return;
        \(source)
        })();
        """
    }

    /// vacademy_meet_toolbar.js, bundled from the Android module (one copy for both apps).
    private static func toolbarScript() -> String? {
        guard let url = Bundle.main.url(forResource: "vacademy_meet_toolbar", withExtension: "js"),
              let source = try? String(contentsOf: url, encoding: .utf8) else {
            NSLog("[VacademyMeet] vacademy_meet_toolbar.js is missing from the app bundle")
            return nil
        }
        return source
    }

    private static func cookie(_ cookie: HTTPCookie, matches host: String) -> Bool {
        let domain = cookie.domain.lowercased()
        let host = host.lowercased()
        if domain == host { return true }
        let suffix = domain.hasPrefix(".") ? domain : "." + domain
        return ("." + host).hasSuffix(suffix)
    }

    private static func safariApplicationName() -> String {
        let os = ProcessInfo.processInfo.operatingSystemVersion
        let version = "Version/\(os.majorVersion).\(os.minorVersion)"
        // iPad WKWebView asks for desktop pages, as Safari on iPad does, and Safari then says this.
        return UIDevice.current.userInterfaceIdiom == .pad
            ? "\(version) Safari/605.1.15"
            : "\(version) Mobile/15E148 Safari/604.1"
    }

    // MARK: WKNavigationDelegate

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        let url = navigationAction.request.url
        let scheme = url?.scheme?.lowercased() ?? ""
        if navigationAction.targetFrame?.isMainFrame ?? true {
            // https only; the page never launches other apps from here.
            guard scheme == "https" || url?.absoluteString == "about:blank" else {
                decisionHandler(.cancel)
                return
            }
            // BBB's own Leave / meeting-ended screen sends the page to the logout URL: the class is
            // over for this teacher, so go back to the app.
            if firstPageFinished, let url = url, scheme == "https", !isClassPage(url) {
                decisionHandler(.cancel)
                leave()
                return
            }
            captureSessionToken(url)
        } else if !["https", "about", "blob", "data"].contains(scheme) {
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        errorView.isHidden = true
        captureSessionToken(webView.url)
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        captureSessionToken(webView.url)
        if let url = webView.url, isClassPage(url) { firstPageFinished = true }
        pushShareState()
        webView.evaluateJavaScript("navigator.userAgent") { [weak self] result, _ in
            if let ua = result as? String { self?.pageUserAgent = ua }
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        showLoadError(error)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        showLoadError(error)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        // The page is gone, and with it the teacher's place in the class.
        errorView.isHidden = false
    }

    private func showLoadError(_ error: Error) {
        if leaving || (error as NSError).code == NSURLErrorCancelled { return }
        errorView.isHidden = false
    }

    // MARK: WKUIDelegate

    /// Microphone and camera for the class hosts only (iOS still asks the teacher once per app).
    func webView(
        _ webView: WKWebView,
        requestMediaCapturePermissionFor origin: WKSecurityOrigin,
        initiatedByFrame frame: WKFrameInfo,
        type: WKMediaCaptureType,
        decisionHandler: @escaping (WKPermissionDecision) -> Void
    ) {
        let classHost = origin.protocol.lowercased() == "https"
            && (origin.port == 0 || origin.port == 443)
            && URL(string: "https://\(origin.host)").map(MeetHosts.isAllowed) == true
        decisionHandler(classHost ? .grant : .deny)
    }
}

/// WKUserContentController keeps its handlers strongly; this breaks the screen ↔ web view cycle.
private final class WeakScriptMessageHandler: NSObject, WKScriptMessageHandler {
    private weak var target: WKScriptMessageHandler?

    init(_ target: WKScriptMessageHandler) {
        self.target = target
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        target?.userContentController(userContentController, didReceive: message)
    }
}
