import AVFoundation
import SwiftUI

@main
struct UV5RMiniApp: App {
    @Environment(\.scenePhase) private var phase

    init() {
        // sound from the radio is heard with the mute switch on, and goes on behind the lock screen as far as iOS lets it
        try? AVAudioSession.sharedInstance().setCategory(.playback)
    }

    var body: some Scene {
        WindowGroup {
            WebScreen()
                .ignoresSafeArea()      // the page lays itself out with env(safe-area-inset-*)
        }
        .onChange(of: phase) { now in
            if now == .active { Site.shared.ensureServing() }
        }
    }
}

struct WebScreen: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> WebViewController { WebViewController() }
    func updateUIViewController(_ controller: WebViewController, context: Context) {}
}
