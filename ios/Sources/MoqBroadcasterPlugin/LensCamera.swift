import AVFoundation
import Foundation
#if canImport(MoQKit)
import MoQKit
#endif

/// Camera description returned to JavaScript.
struct CameraDescription {
    let deviceId: String
    let label: String
    let position: String
    let lens: String
    let focalLength35mm: Double?
    let minZoom: Double
    let maxZoom: Double
    let hasTorch: Bool

    var dictionary: [String: Any] {
        var out: [String: Any] = [
            "deviceId": deviceId,
            "label": label,
            "position": position,
            "lens": lens,
            "minZoom": minZoom,
            "maxZoom": maxZoom,
            "hasTorch": hasTorch
        ]
        if let focalLength35mm { out["focalLength35mm"] = focalLength35mm }
        return out
    }
}

enum CameraCatalog {
    static var deviceTypes: [AVCaptureDevice.DeviceType] {
        var types: [AVCaptureDevice.DeviceType] = [
            .builtInWideAngleCamera,
            .builtInUltraWideCamera,
            .builtInTelephotoCamera,
            .builtInDualCamera,
            .builtInDualWideCamera,
            .builtInTripleCamera,
            .builtInTrueDepthCamera
        ]
        if #available(iOS 17.0, *) {
            types.append(.external)
        }
        return types
    }

    static func devices() -> [AVCaptureDevice] {
        AVCaptureDevice.DiscoverySession(deviceTypes: deviceTypes, mediaType: .video, position: .unspecified).devices
    }

    static func device(id: String) -> AVCaptureDevice? {
        AVCaptureDevice(uniqueID: id)
    }

    static func defaultDevice(position: AVCaptureDevice.Position = .back) -> AVCaptureDevice? {
        AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position)
            ?? AVCaptureDevice.default(for: .video)
    }

    static func describe(_ device: AVCaptureDevice) -> CameraDescription {
        let position = positionName(device)
        let lens: String
        switch device.deviceType {
        case .builtInUltraWideCamera: lens = "ultraWide"
        case .builtInTelephotoCamera: lens = "telephoto"
        case .builtInDualCamera, .builtInDualWideCamera, .builtInTripleCamera: lens = "multi"
        case .builtInWideAngleCamera, .builtInTrueDepthCamera: lens = "wide"
        default: lens = "unknown"
        }

        // 35 mm equivalent from the horizontal field of view of the active format.
        let fov = Double(device.activeFormat.videoFieldOfView)
        var focal: Double?
        if fov > 0 && lens != "multi" {
            focal = (36.0 / (2.0 * tan(fov * .pi / 360.0)) * 10).rounded() / 10
        }

        // On virtual (multi-lens) devices, zoom factor 1 is the widest lens. Expose zoom
        // relative to the wide lens so 0.5 means ultra-wide on every platform.
        var minZoom = Double(device.minAvailableVideoZoomFactor)
        var maxZoom = Double(min(device.maxAvailableVideoZoomFactor, 15))
        if let base = wideZoomBase(device) {
            minZoom /= base
            maxZoom /= base
        }

        return CameraDescription(
            deviceId: device.uniqueID,
            label: device.localizedName,
            position: position,
            lens: lens,
            focalLength35mm: focal,
            minZoom: minZoom,
            maxZoom: maxZoom,
            hasTorch: device.hasTorch
        )
    }

    static func positionName(_ device: AVCaptureDevice) -> String {
        switch device.position {
        case .front: return "front"
        case .back: return "back"
        default:
            if #available(iOS 17.0, *), device.deviceType == .external { return "external" }
            return "unknown"
        }
    }

    /// Native zoom factor that matches the wide lens on virtual devices with an ultra-wide.
    static func wideZoomBase(_ device: AVCaptureDevice) -> Double? {
        guard device.isVirtualDevice,
              device.constituentDevices.contains(where: { $0.deviceType == .builtInUltraWideCamera }),
              let first = device.virtualDeviceSwitchOverVideoZoomFactors.first
        else { return nil }
        return first.doubleValue
    }
}

#if canImport(MoQKit)
/// Camera source for MoQKit that can open any `AVCaptureDevice` (ultra-wide, telephoto,
/// multi-lens, external) and switch lens live without restarting the encoder.
final class LensCamera: NSObject, FrameSource, @unchecked Sendable {
    let captureSession = AVCaptureSession()
    private let queue = DispatchQueue(label: "app.capgo.moq.camera")
    private let lock = NSLock()
    private var frameHandler: (@Sendable (CMSampleBuffer) -> Bool)?
    private var input: AVCaptureDeviceInput?
    private var output: AVCaptureVideoDataOutput?
    private var orientation: AVCaptureVideoOrientation
    private let width: Int32
    private let height: Int32
    private let frameRate: Double
    private(set) var device: AVCaptureDevice?

    var onFrame: (@Sendable (CMSampleBuffer) -> Bool)? {
        get { lock.lock(); defer { lock.unlock() }; return frameHandler }
        set { lock.lock(); frameHandler = newValue; lock.unlock() }
    }

    var isRunning: Bool { captureSession.isRunning }

    init(width: Int32, height: Int32, frameRate: Double, orientation: AVCaptureVideoOrientation) {
        self.width = width
        self.height = height
        self.frameRate = frameRate
        self.orientation = orientation
        super.init()
    }

    func start(device: AVCaptureDevice) throws {
        try queue.sync {
            captureSession.beginConfiguration()
            defer { captureSession.commitConfiguration() }
            if captureSession.isMultitaskingCameraAccessSupported {
                captureSession.isMultitaskingCameraAccessEnabled = true
            }
            let preset = Self.preset(width: width, height: height)
            if captureSession.canSetSessionPreset(preset) {
                captureSession.sessionPreset = preset
            }
            try attach(device: device)
            if output == nil {
                let out = AVCaptureVideoDataOutput()
                out.videoSettings = [
                    kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
                ]
                out.alwaysDiscardsLateVideoFrames = true
                out.setSampleBufferDelegate(self, queue: queue)
                guard captureSession.canAddOutput(out) else {
                    throw BroadcastError.camera("Cannot add camera output")
                }
                captureSession.addOutput(out)
                output = out
            }
            applyOrientation()
        }
        queue.async { [captureSession] in
            if !captureSession.isRunning { captureSession.startRunning() }
        }
    }

    func switchTo(device: AVCaptureDevice) throws {
        try queue.sync {
            captureSession.beginConfiguration()
            defer { captureSession.commitConfiguration() }
            try attach(device: device)
            applyOrientation()
        }
    }

    func stop() {
        onFrame = nil
        queue.sync {
            if captureSession.isRunning { captureSession.stopRunning() }
            captureSession.beginConfiguration()
            if let output {
                output.setSampleBufferDelegate(nil, queue: nil)
                captureSession.removeOutput(output)
            }
            if let input { captureSession.removeInput(input) }
            captureSession.commitConfiguration()
            output = nil
            input = nil
            device = nil
        }
    }

    func setZoom(_ zoom: Double) throws {
        guard let device else { return }
        try device.lockForConfiguration()
        defer { device.unlockForConfiguration() }
        let base = CameraCatalog.wideZoomBase(device) ?? 1
        let target = CGFloat(zoom * base)
        device.videoZoomFactor = min(max(target, device.minAvailableVideoZoomFactor), device.maxAvailableVideoZoomFactor)
    }

    func setTorch(_ enabled: Bool) throws {
        guard let device, device.hasTorch else { return }
        try device.lockForConfiguration()
        defer { device.unlockForConfiguration() }
        device.torchMode = enabled ? .on : .off
    }

    /// Must run on `queue` inside a configuration block.
    private func attach(device newDevice: AVCaptureDevice) throws {
        let newInput = try AVCaptureDeviceInput(device: newDevice)
        if let input { captureSession.removeInput(input) }
        guard captureSession.canAddInput(newInput) else {
            if let input { captureSession.addInput(input) }
            throw BroadcastError.camera("Cannot use camera \(newDevice.localizedName)")
        }
        captureSession.addInput(newInput)
        input = newInput
        device = newDevice
        configureFrameRate(newDevice)
        // Start virtual devices on the wide lens, like the native Camera app.
        if let base = CameraCatalog.wideZoomBase(newDevice) {
            try? newDevice.lockForConfiguration()
            newDevice.videoZoomFactor = CGFloat(base)
            newDevice.unlockForConfiguration()
        }
    }

    private func configureFrameRate(_ device: AVCaptureDevice) {
        guard frameRate > 0,
              device.activeFormat.videoSupportedFrameRateRanges.contains(where: { $0.maxFrameRate >= frameRate && $0.minFrameRate <= frameRate })
        else { return }
        do {
            try device.lockForConfiguration()
            let duration = CMTime(value: 1, timescale: CMTimeScale(frameRate))
            device.activeVideoMinFrameDuration = duration
            device.activeVideoMaxFrameDuration = duration
            device.unlockForConfiguration()
        } catch {
            // Keep the device default frame rate.
        }
    }

    private func applyOrientation() {
        guard let connection = output?.connection(with: .video) else { return }
        if connection.isVideoOrientationSupported {
            connection.videoOrientation = orientation
        }
        if connection.isVideoMirroringSupported {
            connection.automaticallyAdjustsVideoMirroring = false
            connection.isVideoMirrored = false
        }
    }

    private static func preset(width: Int32, height: Int32) -> AVCaptureSession.Preset {
        let pixels = Int(width) * Int(height)
        if pixels <= 640 * 480 { return .vga640x480 }
        if pixels <= 1280 * 720 { return .hd1280x720 }
        if pixels <= 1920 * 1080 { return .hd1920x1080 }
        return .hd4K3840x2160
    }
}

extension LensCamera: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        guard let handler = onFrame else { return }
        if !handler(sampleBuffer) {
            onFrame = nil
        }
    }
}
#endif

enum BroadcastError: LocalizedError {
    case camera(String)
    case state(String)
    case unavailable(String)

    var errorDescription: String? {
        switch self {
        case .camera(let message), .state(let message), .unavailable(let message):
            return message
        }
    }
}
