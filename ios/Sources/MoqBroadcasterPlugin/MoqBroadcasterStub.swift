import AVFoundation
import Foundation

#if !canImport(MoQKit)
/// CocoaPods build: MoQKit and its Rust bindings ship only as Swift packages, so every
/// broadcast call reports that Swift Package Manager is required.
actor MoqBroadcasterEngine {
    static let message = "@capgo/capacitor-moq needs Swift Package Manager on iOS: MoQKit and its Rust bindings ship as Swift packages only."

    init(onStatus: @escaping @Sendable ([String: Any]) -> Void, onError: @escaping @Sendable (String, Bool) -> Void) {}

    func status() -> [String: Any] { ["state": "idle", "muted": false] }
    func stats() async -> [String: Any] {
        ["state": "idle", "durationMs": 0, "video": "none", "audio": "none", "reconnects": 0]
    }
    func setCamera(_ deviceId: String) throws { throw BroadcastError.unavailable(Self.message) }
    func setZoom(_ zoom: Double) throws { throw BroadcastError.unavailable(Self.message) }
    func setTorch(_ enabled: Bool) throws { throw BroadcastError.unavailable(Self.message) }
    func startPreviewCapture() throws -> AVCaptureSession { throw BroadcastError.unavailable(Self.message) }
    func stopPreviewCapture() {}
    func start(_ cfg: BroadcastConfig) async throws -> [String: Any] { throw BroadcastError.unavailable(Self.message) }
    func stop() async {}
    func setMuted(_ value: Bool) {}
}
#endif
