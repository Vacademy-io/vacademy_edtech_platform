import Capacitor
import UIKit

/// JS: `VacademyMeet.open({ url })` → `{ opened, reason? }` (src/native/vacademyMeet.ts).
///
/// Registered in MainViewController.capacitorDidLoad. Resolving `opened: false` is never an
/// error: the caller then opens the join URL in Safari exactly as before this plugin existed.
@objc(VacademyMeetPlugin)
public class VacademyMeetPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "VacademyMeetPlugin"
    public let jsName = "VacademyMeet"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "open", returnType: CAPPluginReturnPromise)
    ]

    @objc func open(_ call: CAPPluginCall) {
        guard let url = MeetHosts.parseHttps(call.getString("url")) else {
            declined(call, "invalid-url")
            return
        }
        guard MeetHosts.isAllowed(url) else {
            declined(call, "host-not-allowed")
            return
        }
        DispatchQueue.main.async { [weak self] in
            guard let root = self?.bridge?.viewController else {
                self?.declined(call, "no-view-controller")
                return
            }
            var top: UIViewController = root
            while let presented = top.presentedViewController, !presented.isBeingDismissed {
                top = presented
            }
            if let open = top as? MeetViewController {
                open.load(url)
            } else {
                let meeting = MeetViewController(url: url)
                meeting.modalPresentationStyle = .fullScreen
                top.present(meeting, animated: true)
            }
            call.resolve(["opened": true])
        }
    }

    private func declined(_ call: CAPPluginCall, _ reason: String) {
        call.resolve(["opened": false, "reason": reason])
    }
}

/// Which class URLs open in-app: exact hosts from Info.plist `VacademyMeetHosts`.
enum MeetHosts {
    static func parseHttps(_ raw: String?) -> URL? {
        guard let raw = raw, !raw.isEmpty, raw == raw.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.contains("\\"),
              let url = URL(string: raw), url.scheme?.lowercased() == "https",
              let host = url.host, !host.isEmpty else { return nil }
        return url
    }

    static func isAllowed(_ url: URL) -> Bool {
        guard let host = url.host?.lowercased() else { return false }
        let allowed = (Bundle.main.object(forInfoDictionaryKey: "VacademyMeetHosts") as? [String]) ?? []
        return allowed.contains { $0.lowercased() == host }
    }
}
