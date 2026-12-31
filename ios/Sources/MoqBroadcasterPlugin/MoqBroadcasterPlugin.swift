import AVFoundation
import Capacitor
import Foundation
import UIKit

@objc(MoqBroadcasterPlugin)
public class MoqBroadcasterPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "MoqBroadcasterPlugin"
    public let jsName = "MoqBroadcaster"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "listCameras", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setCamera", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setZoom", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setTorch", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "startBroadcast", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "stopBroadcast", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "setMuted", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getStatus", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getStats", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "showPreview", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "hidePreview", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "checkPermissions", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "requestPermissions", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getPluginVersion", returnType: CAPPluginReturnPromise)
    ]

    static let pluginVersion = "9.0.0"

    private lazy var engine = MoqBroadcasterEngine(
        onStatus: { [weak self] status in self?.notifyListeners("statusChange", data: status) },
        onError: { [weak self] message, recoverable in
            self?.notifyListeners("error", data: ["message": message, "recoverable": recoverable])
        }
    )
    private var previewView: UIView?
    private var previewLayer: AVCaptureVideoPreviewLayer?

    // MARK: Cameras

    @objc func listCameras(_ call: CAPPluginCall) {
        let cameras = CameraCatalog.devices().map { CameraCatalog.describe($0).dictionary }
        call.resolve(["cameras": cameras])
    }

    @objc func setCamera(_ call: CAPPluginCall) {
        guard let id = call.getString("deviceId") else { return call.reject("deviceId is required") }
        run(call) { engine in try await engine.setCamera(id) }
    }

    @objc func setZoom(_ call: CAPPluginCall) {
        guard let zoom = call.getDouble("zoom") else { return call.reject("zoom is required") }
        run(call) { engine in try await engine.setZoom(zoom) }
    }

    @objc func setTorch(_ call: CAPPluginCall) {
        guard let enabled = call.getBool("enabled") else { return call.reject("enabled is required") }
        run(call) { engine in try await engine.setTorch(enabled) }
    }

    // MARK: Broadcast

    @objc func startBroadcast(_ call: CAPPluginCall) {
        guard let relayUrl = call.getString("relayUrl"), !relayUrl.isEmpty else {
            return call.reject("relayUrl is required")
        }
        let path = (call.getString("path") ?? "").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !path.isEmpty else { return call.reject("path is required") }
        let videoDisabled = (call.options["video"] as? Bool) == false
        let audioDisabled = (call.options["audio"] as? Bool) == false
        if videoDisabled && audioDisabled { return call.reject("video and audio cannot both be disabled") }
        if !videoDisabled && AVCaptureDevice.authorizationStatus(for: .video) != .authorized {
            return call.reject("Camera permission is not granted. Call requestPermissions() first.")
        }
        if !audioDisabled && AVCaptureDevice.authorizationStatus(for: .audio) != .authorized {
            return call.reject("Microphone permission is not granted. Call requestPermissions() first.")
        }

        var config = BroadcastConfig(
            relayUrl: relayUrl,
            path: path,
            cameraId: call.getString("cameraId"),
            videoEnabled: !videoDisabled,
            audioEnabled: !audioDisabled,
            muted: call.getBool("muted") ?? false,
            reconnect: call.getBool("reconnect") ?? true,
            keepAwake: call.getBool("keepAwake") ?? true
        )
        if let video = call.getObject("video") {
            config.width = Int32(video["width"] as? Int ?? 1280)
            config.height = Int32(video["height"] as? Int ?? 720)
            config.videoBitrate = UInt32(video["bitrate"] as? Int ?? 2_500_000)
            config.frameRate = video["frameRate"] as? Double ?? 30
            config.keyframeInterval = video["keyframeInterval"] as? Double ?? 2
            config.videoCodec = video["codec"] as? String ?? "h264"
            if let orientation = video["orientation"] as? String {
                config.orientation = Self.orientation(orientation)
            } else {
                config.orientation = config.width >= config.height ? .landscapeRight : .portrait
            }
        }
        if let audio = call.getObject("audio") {
            config.audioCodec = audio["codec"] as? String
            config.audioBitrate = UInt32(audio["bitrate"] as? Int ?? 128_000)
            config.sampleRate = audio["sampleRate"] as? Double ?? 48_000
            config.channels = UInt32(audio["channels"] as? Int ?? 1)
        }
        let finalConfig = config
        runResult(call) { engine in try await engine.start(finalConfig) }
    }

    @objc func stopBroadcast(_ call: CAPPluginCall) {
        run(call) { engine in await engine.stop() }
    }

    @objc func setMuted(_ call: CAPPluginCall) {
        guard let muted = call.getBool("muted") else { return call.reject("muted is required") }
        run(call) { engine in await engine.setMuted(muted) }
    }

    @objc func getStatus(_ call: CAPPluginCall) {
        Task { call.resolve(await engine.status()) }
    }

    @objc func getStats(_ call: CAPPluginCall) {
        Task { call.resolve(await engine.stats()) }
    }

    // MARK: Preview

    @objc func showPreview(_ call: CAPPluginCall) {
        guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized else {
            return call.reject("Camera permission is not granted. Call requestPermissions() first.")
        }
        guard let left = call.getDouble("x"), let top = call.getDouble("y"),
              let width = call.getDouble("width"), let height = call.getDouble("height") else {
            return call.reject("x, y, width and height are required")
        }
        let radius = call.getDouble("cornerRadius") ?? 0
        Task {
            do {
                let session = try await engine.startPreviewCapture()
                await MainActor.run {
                    self.placePreview(session: session, frame: CGRect(x: left, y: top, width: width, height: height), radius: radius)
                }
                call.resolve()
            } catch {
                call.reject(error.localizedDescription)
            }
        }
    }

    @objc func hidePreview(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            self.previewLayer?.removeFromSuperlayer()
            self.previewView?.removeFromSuperview()
            self.previewLayer = nil
            self.previewView = nil
        }
        Task {
            await engine.stopPreviewCapture()
            call.resolve()
        }
    }

    @MainActor
    private func placePreview(session: AVCaptureSession, frame: CGRect, radius: Double) {
        guard let webView = bridge?.webView, let container = webView.superview else { return }
        let view = previewView ?? UIView()
        view.isUserInteractionEnabled = false
        view.backgroundColor = .black
        view.frame = webView.convert(frame, to: container)
        view.layer.cornerRadius = radius
        view.clipsToBounds = radius > 0
        if view.superview == nil { container.addSubview(view) }
        let layer = previewLayer ?? AVCaptureVideoPreviewLayer()
        if layer.session !== session { layer.session = session }
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        if layer.superlayer == nil { view.layer.addSublayer(layer) }
        previewView = view
        previewLayer = layer
    }

    // MARK: Permissions

    @objc override public func checkPermissions(_ call: CAPPluginCall) {
        call.resolve(permissionStatus())
    }

    @objc override public func requestPermissions(_ call: CAPPluginCall) {
        let requested = (call.getArray("permissions") as? [String]) ?? ["camera", "microphone"]
        let group = DispatchGroup()
        if requested.contains("camera") && AVCaptureDevice.authorizationStatus(for: .video) == .notDetermined {
            group.enter()
            AVCaptureDevice.requestAccess(for: .video) { _ in group.leave() }
        }
        if requested.contains("microphone") && AVCaptureDevice.authorizationStatus(for: .audio) == .notDetermined {
            group.enter()
            AVCaptureDevice.requestAccess(for: .audio) { _ in group.leave() }
        }
        group.notify(queue: .main) { call.resolve(self.permissionStatus()) }
    }

    private func permissionStatus() -> [String: String] {
        ["camera": Self.permission(.video), "microphone": Self.permission(.audio)]
    }

    private static func permission(_ type: AVMediaType) -> String {
        switch AVCaptureDevice.authorizationStatus(for: type) {
        case .authorized: return "granted"
        case .denied, .restricted: return "denied"
        default: return "prompt"
        }
    }

    // MARK: Helpers

    @objc func getPluginVersion(_ call: CAPPluginCall) {
        call.resolve(["version": Self.pluginVersion])
    }

    private static func orientation(_ value: String) -> AVCaptureVideoOrientation {
        switch value {
        case "portrait": return .portrait
        case "portraitUpsideDown": return .portraitUpsideDown
        case "landscapeLeft": return .landscapeLeft
        default: return .landscapeRight
        }
    }

    private func run(_ call: CAPPluginCall, _ body: @escaping (MoqBroadcasterEngine) async throws -> Void) {
        let engine = self.engine
        Task {
            do {
                try await body(engine)
                call.resolve()
            } catch {
                call.reject(error.localizedDescription)
            }
        }
    }

    private func runResult(_ call: CAPPluginCall, _ body: @escaping (MoqBroadcasterEngine) async throws -> [String: Any]) {
        let engine = self.engine
        Task {
            do {
                call.resolve(try await body(engine))
            } catch {
                call.reject(error.localizedDescription)
            }
        }
    }
}
