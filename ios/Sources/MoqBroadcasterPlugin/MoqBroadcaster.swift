import AVFoundation
import Foundation
import UIKit
#if canImport(MoQKit)
import MoQKit
#endif

/// Settings resolved from `startBroadcast()` options.
struct CaptureSize: Equatable {
    var width: Int32
    var height: Int32
    var frameRate: Double
}

struct BroadcastConfig {
    var relayUrl: String
    var path: String
    var cameraId: String?
    var videoEnabled: Bool
    var width: Int32 = 1280
    var height: Int32 = 720
    var videoBitrate: UInt32 = 2_500_000
    var frameRate: Double = 30
    var keyframeInterval: Double = 2
    var videoCodec: String = "h264"
    var orientation: AVCaptureVideoOrientation = .landscapeRight
    var audioEnabled: Bool
    var audioCodec: String?
    var audioBitrate: UInt32 = 128_000
    var sampleRate: Double = 48_000
    var channels: UInt32 = 1
    var muted: Bool
    var reconnect: Bool
    var keepAwake: Bool
}

#if canImport(MoQKit)
/// Owns capture, the relay session and the publisher, and keeps them alive across relay
/// reconnects. All mutable state is confined to the actor.
actor MoqBroadcasterEngine {
    private let onStatus: @Sendable ([String: Any]) -> Void
    private let onError: @Sendable (String, Bool) -> Void

    // Capture (shared by preview and broadcast)
    private var camera: LensCamera?
    private var cameraSize: CaptureSize?
    private var microphone: MicrophoneCapture?
    private var selectedCameraId: String?
    private var pendingZoom: Double?
    private var pendingTorch = false
    private var previewVisible = false

    // Broadcast
    private var config: BroadcastConfig?
    private var session: Session?
    private var publisher: Publisher?
    private var videoTrack: PublishedMediaTrack?
    private var audioTrack: PublishedMediaTrack?
    private var trackStates: [String: String] = [:]
    private var superviseTask: Task<Void, Never>?
    private let audio = AudioSessionController()
    private var state = "idle"
    private var lastError: String?
    private var muted = false
    private var liveSince: Date?
    private var reconnects = 0
    private var generation = 0

    init(onStatus: @escaping @Sendable ([String: Any]) -> Void, onError: @escaping @Sendable (String, Bool) -> Void) {
        self.onStatus = onStatus
        self.onError = onError
    }

    var previewSession: AVCaptureSession? { camera?.captureSession }

    // MARK: Status

    func status() -> [String: Any] {
        var out: [String: Any] = ["state": state, "muted": muted]
        if let config {
            out["relayUrl"] = config.relayUrl
            out["path"] = config.path
        }
        if let id = camera?.device?.uniqueID ?? selectedCameraId { out["cameraId"] = id }
        if let lastError { out["error"] = lastError }
        return out
    }

    func stats() async -> [String: Any] {
        var out: [String: Any] = [
            "state": state,
            "durationMs": state == "live" ? Int((liveSince.map { Date().timeIntervalSince($0) } ?? 0) * 1000) : 0,
            "video": config?.videoEnabled == true ? (trackStates["video"] ?? "idle") : "none",
            "audio": config?.audioEnabled == true ? (trackStates["audio"] ?? "idle") : "none",
            "reconnects": reconnects
        ]
        if let stats = await session?.connectionStats() {
            if let rtt = stats.roundTripTime {
                let parts = rtt.components
                out["rttMs"] = Double(parts.seconds) * 1000 + Double(parts.attoseconds) / 1e15
            }
            if let value = stats.estimatedSendRateBps { out["sendBitrate"] = Int(value) }
            if let value = stats.bytesSent { out["bytesSent"] = Int(value) }
            if let value = stats.bytesLost { out["bytesLost"] = Int(value) }
            if let value = stats.packetsSent { out["packetsSent"] = Int(value) }
            if let value = stats.packetsLost { out["packetsLost"] = Int(value) }
        }
        return out
    }

    private func setState(_ newState: String, error: String? = nil) {
        state = newState
        lastError = error
        if newState == "live", liveSince == nil { liveSince = Date() }
        if newState == "idle" || newState == "error" { liveSince = nil }
        onStatus(status())
    }

    // MARK: Camera control

    func setCamera(_ deviceId: String) throws {
        guard let device = CameraCatalog.device(id: deviceId) else {
            throw BroadcastError.camera("Unknown camera '\(deviceId)'")
        }
        selectedCameraId = deviceId
        pendingZoom = nil
        pendingTorch = false
        if let camera, camera.device != nil {
            try camera.switchTo(device: device)
        }
        onStatus(status())
    }

    func setZoom(_ zoom: Double) throws {
        pendingZoom = zoom
        try camera?.setZoom(zoom)
    }

    func setTorch(_ enabled: Bool) throws {
        pendingTorch = enabled
        try camera?.setTorch(enabled)
    }

    private func resolveDevice() throws -> AVCaptureDevice {
        if let id = selectedCameraId, let device = CameraCatalog.device(id: id) { return device }
        guard let device = CameraCatalog.defaultDevice() else {
            throw BroadcastError.camera("No camera available")
        }
        return device
    }

    private func ensureCamera(width: Int32, height: Int32, frameRate: Double, orientation: AVCaptureVideoOrientation) throws -> LensCamera {
        if let camera, cameraSize == CaptureSize(width: width, height: height, frameRate: frameRate), camera.device != nil {
            return camera
        }
        camera?.stop()
        let capture = LensCamera(width: width, height: height, frameRate: frameRate, orientation: orientation)
        try capture.start(device: try resolveDevice())
        if let pendingZoom { try? capture.setZoom(pendingZoom) }
        if pendingTorch { try? capture.setTorch(true) }
        camera = capture
        cameraSize = CaptureSize(width: width, height: height, frameRate: frameRate)
        return capture
    }

    private func releaseCameraIfUnused() {
        guard config?.videoEnabled != true, !previewVisible else { return }
        camera?.stop()
        camera = nil
        cameraSize = nil
    }

    // MARK: Preview

    func startPreviewCapture() throws -> AVCaptureSession {
        previewVisible = true
        let size = cameraSize
            ?? config.map { CaptureSize(width: $0.width, height: $0.height, frameRate: $0.frameRate) }
            ?? CaptureSize(width: 1280, height: 720, frameRate: 30)
        let orientation = config?.orientation ?? (size.width >= size.height ? .landscapeRight : .portrait)
        return try ensureCamera(width: size.width, height: size.height, frameRate: size.frameRate, orientation: orientation)
            .captureSession
    }

    func stopPreviewCapture() {
        previewVisible = false
        releaseCameraIfUnused()
    }

    // MARK: Broadcast

    func start(_ cfg: BroadcastConfig) async throws -> [String: Any] {
        guard config == nil else {
            throw BroadcastError.state("A broadcast is already running. Call stopBroadcast() first.")
        }
        config = cfg
        muted = cfg.muted
        reconnects = 0
        lastError = nil
        generation += 1
        if let id = cfg.cameraId { selectedCameraId = id }
        setState("connecting")
        do {
            if cfg.keepAwake { await setIdleTimer(disabled: true) }
            if cfg.audioEnabled {
                try configureAudioSession()
                installAudioObservers()
            }
            if cfg.videoEnabled {
                let capture = try ensureCamera(width: cfg.width, height: cfg.height, frameRate: cfg.frameRate, orientation: cfg.orientation)
                if let id = cfg.cameraId, capture.device?.uniqueID != id, let device = CameraCatalog.device(id: id) {
                    try capture.switchTo(device: device)
                }
            }
            if cfg.audioEnabled {
                let mic = MicrophoneCapture()
                mic.isMuted = muted
                try await mic.start()
                microphone = mic
            }
            try await connectOnce(cfg)
        } catch {
            await teardown()
            setState("error", error: error.localizedDescription)
            throw error
        }
        let gen = generation
        superviseTask = Task { [weak self] in await self?.supervise(generation: gen) }
        return status()
    }

    private func videoConfig(_ cfg: BroadcastConfig) -> VideoEncoderConfig {
        VideoEncoderConfig(
            codec: cfg.videoCodec == "h265" ? .h265 : .h264,
            width: cfg.width,
            height: cfg.height,
            bitrate: cfg.videoBitrate,
            keyframeInterval: cfg.keyframeInterval,
            maxFrameRate: cfg.frameRate
        )
    }

    private func audioConfig(_ cfg: BroadcastConfig) throws -> AudioEncoderConfig {
        var audio = AudioEncoderConfig(
            codec: cfg.audioCodec == "aac" ? .aac : .opus,
            sampleRate: cfg.sampleRate,
            channels: cfg.channels,
            bitrate: cfg.audioBitrate
        )
        if !audio.isSupported, cfg.audioCodec == nil {
            audio.codec = .aac
        }
        if let reason = audio.unsupportedReason { throw BroadcastError.unavailable(reason) }
        return audio
    }

    private func connectOnce(_ cfg: BroadcastConfig) async throws {
        let newSession = Session(url: cfg.relayUrl)
        session = newSession
        try await newSession.connect()
        let newPublisher = try Publisher()
        trackStates = [:]
        if cfg.videoEnabled, let camera {
            let video = videoConfig(cfg)
            if let reason = video.unsupportedReason { throw BroadcastError.unavailable(reason) }
            let track = try newPublisher.addVideoTrack(name: "video", source: camera, config: video)
            videoTrack = track
            observe(track: track, name: "video")
        }
        if cfg.audioEnabled, let microphone {
            let track = try newPublisher.addAudioTrack(name: "audio", source: microphone, config: try audioConfig(cfg))
            audioTrack = track
            observe(track: track, name: "audio")
        }
        try await newSession.publish(path: cfg.path, publisher: newPublisher)
        publisher = newPublisher
        try await newPublisher.start()
        let events = newPublisher.events
        let onError = self.onError
        Task {
            for await event in events {
                if case .error(let name, let message) = event { onError("\(name): \(message)", true) }
            }
        }
        setState("live")
    }

    private func observe(track: PublishedMediaTrack, name: String) {
        let stream = track.state
        Task { [weak self] in
            for await value in stream {
                let label: String
                switch value {
                case .idle: label = "idle"
                case .disabled: label = "disabled"
                case .failed: label = "failed"
                case .starting: label = "starting"
                case .active: label = "active"
                case .stopped: label = "stopped"
                }
                await self?.setTrackState(name, label)
            }
        }
    }

    private func setTrackState(_ name: String, _ value: String) {
        trackStates[name] = value
    }

    /// Wait for the relay session to fail, then reconnect with backoff while capture runs.
    private func supervise(generation gen: Int) async {
        var backoff: UInt64 = 1_000_000_000
        while !Task.isCancelled, generation == gen, let cfg = config, let current = session {
            var reason = "Relay connection closed"
            for await value in current.state {
                if case .error(let error) = value {
                    reason = String(describing: error)
                    break
                }
                if case .closed = value { break }
            }
            guard !Task.isCancelled, generation == gen else { return }
            await closeConnection()
            if !cfg.reconnect {
                onError(reason, false)
                await teardown()
                setState("error", error: reason)
                return
            }
            onError(reason, true)
            while !Task.isCancelled, generation == gen {
                setState("reconnecting", error: reason)
                try? await Task.sleep(nanoseconds: backoff)
                guard !Task.isCancelled, generation == gen else { return }
                do {
                    try await connectOnce(cfg)
                    reconnects += 1
                    backoff = 1_000_000_000
                    break
                } catch {
                    await closeConnection()
                    onError(error.localizedDescription, true)
                    backoff = min(backoff * 2, 10_000_000_000)
                }
            }
        }
    }

    private func closeConnection() async {
        await publisher?.stop()
        publisher = nil
        videoTrack = nil
        audioTrack = nil
        trackStates = [:]
        await session?.close()
        session = nil
    }

    func stop() async {
        generation += 1
        superviseTask?.cancel()
        superviseTask = nil
        await teardown()
        setState("idle")
    }

    private func teardown() async {
        let hadConfig = config != nil
        await closeConnection()
        await microphone?.close()
        microphone = nil
        removeAudioObservers()
        let keepAwake = config?.keepAwake == true
        config = nil
        releaseCameraIfUnused()
        if hadConfig {
            if keepAwake { await setIdleTimer(disabled: false) }
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    func setMuted(_ value: Bool) {
        muted = value
        microphone?.isMuted = value
        onStatus(status())
    }

    // MARK: Audio session

    private func installAudioObservers() {
        audio.install(
            onInterruptionBegan: { [weak self] in Task { await self?.audioInterrupted() } },
            onResume: { [weak self] reason in Task { await self?.resumeAudio(reason: reason) } }
        )
    }

    private func removeAudioObservers() {
        audio.remove()
    }

    private func configureAudioSession() throws {
        try AudioSessionController.configure()
    }

    private func audioInterrupted() {
        guard config?.audioEnabled == true else { return }
        onError("Audio interrupted (phone call, Siri or another app)", true)
    }

    private func resumeAudio(reason: String?) async {
        guard config?.audioEnabled == true else { return }
        if let reason { onError(reason, true) }
        do {
            try AudioSessionController.configure()
            if let microphone {
                await microphone.stop()
                try await microphone.start()
                microphone.isMuted = muted
            }
        } catch {
            onError("Could not resume microphone: \(error.localizedDescription)", true)
        }
    }

    @MainActor
    private func setIdleTimer(disabled: Bool) {
        UIApplication.shared.isIdleTimerDisabled = disabled
    }
}
#endif
