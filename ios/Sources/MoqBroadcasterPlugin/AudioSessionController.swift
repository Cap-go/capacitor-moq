import AVFoundation
import Foundation

/// MoQKit leaves AVAudioSession to the host app, so the plugin owns its category and
/// reacts to interruptions (calls, Siri, other apps) and media server resets while live.
final class AudioSessionController: @unchecked Sendable {
    private var observers: [NSObjectProtocol] = []

    static func configure() throws {
        let session = AVAudioSession.sharedInstance()
        var options: AVAudioSession.CategoryOptions = [.defaultToSpeaker, .allowBluetoothA2DP, .mixWithOthers]
        #if compiler(>=6.2)
        options.insert(.allowBluetoothHFP)
        #else
        options.insert(.allowBluetooth)
        #endif
        try session.setCategory(.playAndRecord, mode: .videoRecording, options: options)
        try session.setActive(true)
    }

    func install(onInterruptionBegan: @escaping @Sendable () -> Void, onResume: @escaping @Sendable (String?) -> Void) {
        guard observers.isEmpty else { return }
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: nil) { note in
            let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            switch raw.flatMap({ AVAudioSession.InterruptionType(rawValue: $0) }) {
            case .began: onInterruptionBegan()
            case .ended: onResume(nil)
            default: break
            }
        })
        observers.append(center.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification, object: nil, queue: nil) { _ in
            onResume("iOS media services were reset, restarting audio")
        })
    }

    func remove() {
        observers.forEach { NotificationCenter.default.removeObserver($0) }
        observers.removeAll()
    }
}
