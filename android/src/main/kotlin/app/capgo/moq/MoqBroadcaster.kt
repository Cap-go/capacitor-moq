package app.capgo.moq

import android.Manifest
import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.annotation.RequiresPermission
import app.capgo.moq.moqkit.Session
import app.capgo.moq.moqkit.publish.PublishedMediaTrack
import app.capgo.moq.moqkit.publish.PublishedTrackState
import app.capgo.moq.moqkit.publish.Publisher
import app.capgo.moq.moqkit.publish.PublisherEvent
import app.capgo.moq.moqkit.publish.encoder.AudioCodec
import app.capgo.moq.moqkit.publish.encoder.AudioEncoderConfig
import app.capgo.moq.moqkit.publish.encoder.VideoCodec
import app.capgo.moq.moqkit.publish.encoder.VideoEncoderConfig
import app.capgo.moq.moqkit.publish.source.CameraCapture
import app.capgo.moq.moqkit.publish.source.CameraPosition
import app.capgo.moq.moqkit.publish.source.MicrophoneCapture
import com.getcapacitor.JSObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Settings resolved from `startBroadcast()` options. */
data class BroadcastConfig(
    val relayUrl: String,
    val path: String,
    val cameraId: String?,
    val video: VideoEncoderConfig?,
    val audio: AudioEncoderConfig?,
    val muted: Boolean,
    val reconnect: Boolean,
    val keepAwake: Boolean,
    val notificationTitle: String,
    val notificationText: String,
)

/** Receives broadcaster events for the Capacitor bridge. */
interface BroadcasterListener {
    fun onStatus(status: JSObject)

    fun onError(message: String, recoverable: Boolean)
}

/**
 * Owns camera + microphone capture, the relay session and the publisher, and keeps them
 * alive across relay reconnects.
 */
class MoqBroadcaster(private val context: Context, private val listener: BroadcasterListener) {
    companion object {
        private const val MAX_BACKOFF_MS = 10_000L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    // Capture (shared by preview and broadcast)
    private var camera: CameraCapture? = null
    private var cameraSize: Pair<Int, Int>? = null
    private var cameraFrameRate = 30
    private var lifecycleOwner: BroadcastLifecycleOwner? = null
    private var microphone: MicrophoneCapture? = null
    private var selectedCameraId: String? = null
    private var pendingZoom: Float? = null
    private var pendingTorch = false

    // Broadcast
    private var config: BroadcastConfig? = null
    private var session: Session? = null
    private var publisher: Publisher? = null
    private var videoTrack: PublishedMediaTrack? = null
    private var audioTrack: PublishedMediaTrack? = null
    private var runJob: Job? = null
    private var state = "idle"
    private var lastError: String? = null
    private var muted = false
    private var liveSince = 0L
    private var reconnects = 0

    // Preview
    var previewController: PreviewController? = null
    var activity: Activity? = null

    val currentCameraId: String? get() = camera?.selectedCameraId ?: selectedCameraId

    fun status(): JSObject = JSObject().apply {
        put("state", state)
        config?.let {
            put("relayUrl", it.relayUrl)
            put("path", it.path)
        }
        currentCameraId?.let { put("cameraId", it) }
        put("muted", muted)
        lastError?.let { put("error", it) }
    }

    fun stats(): JSObject = JSObject().apply {
        put("state", state)
        put("durationMs", if (state == "live" && liveSince > 0) System.currentTimeMillis() - liveSince else 0L)
        put("video", trackState(videoTrack, config?.video != null))
        put("audio", trackState(audioTrack, config?.audio != null))
        put("reconnects", reconnects)
        session?.connectionStats()?.let { s ->
            s.roundTripTime?.let { put("rttMs", it.toNanos() / 1_000_000.0) }
            s.estimatedSendRateBps?.let { put("sendBitrate", it.toLong()) }
            s.bytesSent?.let { put("bytesSent", it.toLong()) }
            s.bytesLost?.let { put("bytesLost", it.toLong()) }
            s.packetsSent?.let { put("packetsSent", it.toLong()) }
            s.packetsLost?.let { put("packetsLost", it.toLong()) }
        }
    }

    private fun trackState(track: PublishedMediaTrack?, configured: Boolean): String {
        if (!configured) return "none"
        return when (val s = track?.state?.value) {
            null -> "idle"
            PublishedTrackState.Idle -> "idle"
            PublishedTrackState.Disabled -> "disabled"
            PublishedTrackState.Starting -> "starting"
            PublishedTrackState.Active -> "active"
            is PublishedTrackState.Failed -> "failed"
            PublishedTrackState.Stopped -> "stopped"
            else -> s.toString()
        }
    }

    private fun setState(newState: String, error: String? = null) {
        state = newState
        lastError = error
        if (newState == "live" && liveSince == 0L) liveSince = System.currentTimeMillis()
        if (newState == "idle" || newState == "error") liveSince = 0L
        listener.onStatus(status())
    }

    // region Camera control

    suspend fun setCamera(deviceId: String) = mutex.withLock {
        val info = CameraCatalog.find(context, deviceId) ?: throw IllegalArgumentException("Unknown camera '$deviceId'")
        selectedCameraId = info.deviceId
        pendingZoom = null
        pendingTorch = false
        val position = if (info.position == "front") CameraPosition.Front else CameraPosition.Back
        camera?.selectCamera(info.deviceId, position)
        listener.onStatus(status())
    }

    suspend fun setZoom(zoom: Float) {
        pendingZoom = zoom
        camera?.setZoomRatio(zoom)
    }

    suspend fun setTorch(enabled: Boolean) {
        pendingTorch = enabled
        camera?.setTorch(enabled)
    }

    /** Make sure the camera runs at the requested size, (re)creating it when needed. */
    private suspend fun ensureCamera(width: Int, height: Int, frameRate: Int): CameraCapture {
        val existing = camera
        if (existing != null && cameraSize == width to height && cameraFrameRate == frameRate) return existing
        existing?.let {
            previewController?.detach()
            it.close()
        }
        val id = selectedCameraId
        val position = if (id != null && CameraCatalog.find(context, id)?.position == "front") {
            CameraPosition.Front
        } else {
            CameraPosition.Back
        }
        val capture = CameraCapture(cameraId = id, position = position, width = width, height = height, frameRate = frameRate)
        val owner = lifecycleOwner ?: withContext(Dispatchers.Main) {
            BroadcastLifecycleOwner().also { it.resume() }
        }.also { lifecycleOwner = it }
        capture.start(context, owner)
        camera = capture
        cameraSize = width to height
        cameraFrameRate = frameRate
        pendingZoom?.let { capture.setZoomRatio(it) }
        if (pendingTorch) capture.setTorch(true)
        previewController?.attach(capture)
        return capture
    }

    private suspend fun releaseCameraIfUnused() {
        if (config?.video != null) return
        if (previewController?.isShowing == true) return
        camera?.close()
        camera = null
        cameraSize = null
        lifecycleOwner?.let { owner -> withContext(Dispatchers.Main) { owner.destroy() } }
        lifecycleOwner = null
    }

    // endregion

    // region Preview

    suspend fun showPreview(controller: PreviewController) = mutex.withLock {
        previewController = controller
        val size = cameraSize ?: (config?.video?.let { it.width to it.height } ?: (1280 to 720))
        val capture = ensureCamera(size.first, size.second, cameraFrameRate)
        controller.attach(capture)
    }

    suspend fun hidePreview() = mutex.withLock {
        previewController?.detach()
        previewController?.remove()
        previewController = null
        releaseCameraIfUnused()
    }

    // endregion

    // region Broadcast

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    suspend fun start(cfg: BroadcastConfig): JSObject {
        mutex.withLock {
            check(config == null) { "A broadcast is already running. Call stopBroadcast() first." }
            config = cfg
            muted = cfg.muted
            reconnects = 0
            lastError = null
            cfg.cameraId?.let { selectedCameraId = it }
            try {
                setState("connecting")
                BroadcastService.start(
                    context,
                    cfg.notificationTitle,
                    cfg.notificationText,
                    camera = cfg.video != null,
                    microphone = cfg.audio != null,
                )
                if (cfg.keepAwake) setKeepAwake(true)
                cfg.video?.let { v ->
                    val capture = ensureCamera(v.width, v.height, v.frameRate)
                    if (cfg.cameraId != null && capture.selectedCameraId != cfg.cameraId) {
                        val front = CameraCatalog.find(context, cfg.cameraId)?.position == "front"
                        capture.selectCamera(cfg.cameraId, if (front) CameraPosition.Front else CameraPosition.Back)
                    }
                }
                cfg.audio?.let { a ->
                    val mic = MicrophoneCapture(sampleRate = a.sampleRate, channels = a.channels)
                    mic.isMuted = muted
                    mic.start()
                    microphone = mic
                }
                connectOnce(cfg)
            } catch (e: Exception) {
                teardownLocked()
                setState("error", e.message ?: e.toString())
                throw e
            }
        }
        runJob = scope.launch { superviseConnection() }
        return status()
    }

    /** Open a session, register a fresh publisher and start it. */
    private suspend fun connectOnce(cfg: BroadcastConfig) {
        val newSession = Session(url = cfg.relayUrl, parentScope = scope)
        session = newSession
        newSession.connect()
        val newPublisher = Publisher()
        cfg.video?.let { v ->
            val capture = checkNotNull(camera) { "Camera is not running" }
            videoTrack = newPublisher.addVideoTrack(name = "video", source = capture, config = v)
        }
        cfg.audio?.let { a ->
            val mic = checkNotNull(microphone) { "Microphone is not running" }
            audioTrack = newPublisher.addAudioTrack(name = "audio", source = mic, config = a)
        }
        newSession.publish(cfg.path, newPublisher)
        publisher = newPublisher
        newPublisher.start()
        scope.launch {
            newPublisher.events.collect { event ->
                if (event is PublisherEvent.TrackError) listener.onError("${event.name}: ${event.message}", true)
            }
        }
        setState("live")
    }

    /** Wait for the session to fail, then reconnect with backoff while capture keeps running. */
    private suspend fun superviseConnection() {
        var backoff = 1_000L
        while (true) {
            val current = session ?: return
            val ended = current.state.first { it is Session.State.Error || it is Session.State.Closed }
            val cfg = config ?: return
            val reason = (ended as? Session.State.Error)?.message ?: "Relay connection closed"
            mutex.withLock { closeConnectionLocked() }
            if (!cfg.reconnect) {
                listener.onError(reason, false)
                mutex.withLock { teardownLocked() }
                setState("error", reason)
                return
            }
            listener.onError(reason, true)
            while (config === cfg) {
                setState("reconnecting", reason)
                delay(backoff)
                if (config !== cfg) return
                try {
                    mutex.withLock { if (config === cfg) connectOnce(cfg) }
                    reconnects += 1
                    backoff = 1_000L
                    break
                } catch (e: Exception) {
                    mutex.withLock { closeConnectionLocked() }
                    listener.onError(e.message ?: e.toString(), true)
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
            }
        }
    }

    private suspend fun closeConnectionLocked() = withContext(NonCancellable) {
        try {
            publisher?.stop()
        } catch (_: Exception) {}
        publisher = null
        videoTrack = null
        audioTrack = null
        try {
            session?.close()
        } catch (_: Exception) {}
        session = null
    }

    suspend fun stop() {
        runJob?.cancel()
        runJob = null
        mutex.withLock { teardownLocked() }
        setState("idle")
    }

    private suspend fun teardownLocked() = withContext(NonCancellable) {
        val hadConfig = config != null
        closeConnectionLocked()
        try {
            microphone?.close()
        } catch (_: Exception) {}
        microphone = null
        config = null
        releaseCameraIfUnused()
        if (hadConfig) {
            BroadcastService.stop(context)
            setKeepAwake(false)
        }
    }

    fun setMuted(value: Boolean) {
        muted = value
        microphone?.isMuted = value
        listener.onStatus(status())
    }

    private suspend fun setKeepAwake(enabled: Boolean) = withContext(Dispatchers.Main) {
        val window = activity?.window ?: return@withContext
        if (enabled) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    fun destroy() {
        scope.launch {
            stop()
            mutex.withLock {
                previewController?.remove()
                previewController = null
                camera?.close()
                camera = null
                lifecycleOwner?.let { owner -> withContext(Dispatchers.Main) { owner.destroy() } }
                lifecycleOwner = null
            }
        }
    }

    // endregion

    /** Build encoder configs from JS options. */
    object Configs {
        fun video(width: Int, height: Int, bitrate: Int, frameRate: Int, keyframe: Int, codec: String?): VideoEncoderConfig {
            val c = if (codec == "h265") VideoCodec.H265 else VideoCodec.H264
            val cfg = VideoEncoderConfig(
                codec = c,
                width = width,
                height = height,
                bitrate = bitrate,
                keyframeIntervalSeconds = keyframe,
                frameRate = frameRate,
            )
            if (!cfg.isSupported) {
                throw IllegalArgumentException(cfg.unsupportedReason ?: "Video encoder configuration not supported")
            }
            return cfg
        }

        fun audio(codec: String?, bitrate: Int, sampleRate: Int, channels: Int): AudioEncoderConfig {
            val wanted = if (codec == "aac") AudioCodec.AAC else AudioCodec.OPUS
            val cfg = AudioEncoderConfig(codec = wanted, sampleRate = sampleRate, channels = channels, bitrate = bitrate)
            if (cfg.isSupported) return cfg
            // Some devices cannot encode Opus: fall back to AAC, which @moq/watch also plays.
            val fallback = cfg.copy(codec = AudioCodec.AAC)
            if (codec == null && fallback.isSupported) return fallback
            throw IllegalArgumentException("Audio encoder configuration not supported")
        }
    }
}
