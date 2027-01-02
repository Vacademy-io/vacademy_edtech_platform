import Capacitor
import UIKit

/// The app's bridge view controller (Main.storyboard). Identical to CAPBridgeViewController except
/// that it registers the plugins that live in this app's own sources, which Capacitor does not find
/// on its own when the npm plugins come in through Swift Package Manager.
class MainViewController: CAPBridgeViewController {
    override open func capacitorDidLoad() {
        bridge?.registerPluginInstance(VacademyMeetPlugin())
    }
}
