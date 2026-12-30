import CoreBluetooth
import UIKit
import WebKit

/// Answers the page's Web Bluetooth calls (page.js). Only our own site may call.
final class Bridge: NSObject, WKScriptMessageHandlerWithReply {
    typealias Reply = (Any?, String?) -> Void

    private let ble = Ble()
    private weak var host: UIViewController?
    weak var webView: WKWebView?
    private var cancelled = Date.distantPast

    init(host: UIViewController) {
        self.host = host
        super.init()
        ble.onValue = { [weak self] device, service, chr, data in
            self?.send(["event": "value", "device": device, "service": service.uuidString.lowercased(),
                        "chr": chr.uuidString.lowercased(), "data": data.base64EncodedString()])
        }
        ble.onGone = { [weak self] device in self?.send(["event": "gone", "device": device]) }
    }

    /// The page is gone (reloaded): so is its link.
    func reset() {
        ble.disconnect()
        UIApplication.shared.isIdleTimerDisabled = false
    }

    private func send(_ event: [String: Any]) {
        webView?.callAsyncJavaScript("window.__uv5r && window.__uv5r(m)", arguments: ["m": event],
                                     in: nil, in: .page, completionHandler: nil)
    }

    private static func uuid(_ value: Any?) -> CBUUID? {
        // CBUUID(string:) traps on anything that is not a UUID
        guard let s = value as? String, UUID(uuidString: s) != nil else { return nil }
        return CBUUID(string: s)
    }

    // the error is "name|message"; page.js makes a DOMException of it
    private static func fail(_ reply: Reply, _ name: String, _ message: String) {
        reply(nil, "\(name)|\(message)")
    }

    private static func answer(_ reply: @escaping Reply) -> Ble.Done {
        { error in
            if let error { fail(reply, "NetworkError", error) } else { reply(true, nil) }
        }
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler reply: @escaping Reply) {
        let origin = message.frameInfo.securityOrigin
        guard origin.host == "127.0.0.1", origin.port == Int(Site.port),
              let m = message.body as? [String: Any], let op = m["op"] as? String else {
            return Self.fail(reply, "SecurityError", "not allowed")
        }
        let device = m["device"] as? String ?? ""
        let prefs = UserDefaults.standard
        switch op {
        case "devices":
            guard let address = prefs.string(forKey: "address") else { return reply([Any](), nil) }
            reply([["device": address, "name": prefs.string(forKey: "name") ?? ""]], nil)
        case "request":
            // the page asks again, for any device, when the first list is cancelled; "Show all" does that here
            if Date().timeIntervalSince(cancelled) < 1 { return Self.fail(reply, "NotFoundError", "cancelled") }
            let services = (m["services"] as? [Any] ?? []).compactMap { Self.uuid($0) }
            ble.whenReady { [weak self] on in
                guard let self, let host = self.host, on else {
                    return Self.fail(reply, "SecurityError", "Turn Bluetooth on and allow it for this app")
                }
                let chooser = Chooser(ble: self.ble, services: services) { [weak self] id, name in
                    guard let id else {
                        self?.cancelled = Date()
                        return Self.fail(reply, "NotFoundError", "cancelled")
                    }
                    prefs.set(id, forKey: "address")
                    prefs.set(name, forKey: "name")
                    reply(["device": id, "name": name], nil)
                }
                let sheet = UINavigationController(rootViewController: chooser)
                sheet.presentationController?.delegate = chooser
                host.present(sheet, animated: true)
            }
        case "connect":
            ble.connect(device, done: Self.answer(reply))
        case "disconnect":
            ble.disconnect()
            reply(true, nil)
        case "awake":
            UIApplication.shared.isIdleTimerDisabled = m["on"] as? Bool ?? false
            reply(true, nil)
        case "find":
            guard let service = Self.uuid(m["service"]), ble.has(service, Self.uuid(m["chr"])) else {
                return Self.fail(reply, "NotFoundError", "the radio does not have that")
            }
            reply(true, nil)
        case "notify", "write":
            guard let service = Self.uuid(m["service"]), let chr = Self.uuid(m["chr"]) else {
                return Self.fail(reply, "TypeError", "bad UUID")
            }
            if op == "notify" { return ble.notify(service, chr, done: Self.answer(reply)) }
            guard let data = Data(base64Encoded: m["data"] as? String ?? "") else {
                return Self.fail(reply, "TypeError", "bad data")
            }
            ble.write(service, chr, data, response: m["response"] as? Bool ?? true, done: Self.answer(reply))
        default:
            Self.fail(reply, "NotSupportedError", "not in the app")
        }
    }
}
