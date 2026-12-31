package app.capgo.moq

import android.Manifest
import android.annotation.SuppressLint
import com.getcapacitor.JSObject
import com.getcapacitor.PermissionState
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@CapacitorPlugin(
    name = "MoqBroadcaster",
    permissions = [
        Permission(strings = [Manifest.permission.CAMERA], alias = MoqBroadcasterPlugin.CAMERA),
        Permission(strings = [Manifest.permission.RECORD_AUDIO], alias = MoqBroadcasterPlugin.MICROPHONE),
    ],
)
class MoqBroadcasterPlugin : Plugin(), BroadcasterListener {
    companion object {
        const val CAMERA = "camera"
        const val MICROPHONE = "microphone"
        const val PLUGIN_VERSION = "9.0.0"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var broadcaster: MoqBroadcaster

    override fun load() {
        broadcaster = MoqBroadcaster(context, this)
        broadcaster.activity = activity
    }

    override fun handleOnDestroy() {
        broadcaster.destroy()
        scope.cancel()
        super.handleOnDestroy()
    }

    override fun onStatus(status: JSObject) {
        notifyListeners("statusChange", status)
    }

    override fun onError(message: String, recoverable: Boolean) {
        notifyListeners(
            "error",
            JSObject().apply {
                put("message", message)
                put("recoverable", recoverable)
            },
        )
    }

    private fun launch(call: PluginCall, block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                call.reject(e.message ?: e.toString(), e)
            }
        }
    }

    @PluginMethod
    fun listCameras(call: PluginCall) {
        launch(call) {
            val cameras = CameraCatalog.list(context)
            call.resolve(JSObject().apply { put("cameras", CameraCatalog.toJS(cameras)) })
        }
    }

    @PluginMethod
    fun setCamera(call: PluginCall) {
        val id = call.getString("deviceId") ?: return call.reject("deviceId is required")
        launch(call) {
            broadcaster.setCamera(id)
            call.resolve()
        }
    }

    @PluginMethod
    fun setZoom(call: PluginCall) {
        val zoom = call.getFloat("zoom") ?: return call.reject("zoom is required")
        launch(call) {
            broadcaster.setZoom(zoom)
            call.resolve()
        }
    }

    @PluginMethod
    fun setTorch(call: PluginCall) {
        val enabled = call.getBoolean("enabled") ?: return call.reject("enabled is required")
        launch(call) {
            broadcaster.setTorch(enabled)
            call.resolve()
        }
    }

    @SuppressLint("MissingPermission")
    @PluginMethod
    fun startBroadcast(call: PluginCall) {
        val relayUrl = call.getString("relayUrl")?.takeIf { it.isNotBlank() } ?: return call.reject("relayUrl is required")
        val path = call.getString("path")?.trim('/')?.takeIf { it.isNotBlank() } ?: return call.reject("path is required")
        val videoDisabled = call.data.opt("video") == false
        val audioDisabled = call.data.opt("audio") == false
        if (videoDisabled && audioDisabled) return call.reject("video and audio cannot both be disabled")
        if (!videoDisabled && getPermissionState(CAMERA) != PermissionState.GRANTED) {
            return call.reject("Camera permission is not granted. Call requestPermissions() first.")
        }
        if (!audioDisabled && getPermissionState(MICROPHONE) != PermissionState.GRANTED) {
            return call.reject("Microphone permission is not granted. Call requestPermissions() first.")
        }
        val config = try {
            val video = if (videoDisabled) {
                null
            } else {
                val v = call.getObject("video") ?: JSObject()
                MoqBroadcaster.Configs.video(
                    width = v.optInt("width", 1280),
                    height = v.optInt("height", 720),
                    bitrate = v.optInt("bitrate", 2_500_000),
                    frameRate = v.optInt("frameRate", 30),
                    keyframe = v.optDouble("keyframeInterval", 2.0).toInt().coerceAtLeast(1),
                    codec = v.optString("codec").takeIf { it.isNotEmpty() },
                )
            }
            val audio = if (audioDisabled) {
                null
            } else {
                val a = call.getObject("audio") ?: JSObject()
                MoqBroadcaster.Configs.audio(
                    codec = a.optString("codec").takeIf { it.isNotEmpty() },
                    bitrate = a.optInt("bitrate", 128_000),
                    sampleRate = a.optInt("sampleRate", 48_000),
                    channels = a.optInt("channels", 1),
                )
            }
            val notification = call.getObject("notification") ?: JSObject()
            BroadcastConfig(
                relayUrl = relayUrl,
                path = path,
                cameraId = call.getString("cameraId"),
                video = video,
                audio = audio,
                muted = call.getBoolean("muted", false) ?: false,
                reconnect = call.getBoolean("reconnect", true) ?: true,
                keepAwake = call.getBoolean("keepAwake", true) ?: true,
                notificationTitle = notification.optString("title").ifEmpty { "Live broadcast" },
                notificationText = notification.optString("text").ifEmpty { "Streaming camera and microphone" },
            )
        } catch (e: Exception) {
            return call.reject(e.message ?: e.toString())
        }
        broadcaster.activity = activity
        launch(call) { call.resolve(broadcaster.start(config)) }
    }

    @PluginMethod
    fun stopBroadcast(call: PluginCall) {
        launch(call) {
            broadcaster.stop()
            call.resolve()
        }
    }

    @PluginMethod
    fun setMuted(call: PluginCall) {
        val muted = call.getBoolean("muted") ?: return call.reject("muted is required")
        broadcaster.setMuted(muted)
        call.resolve()
    }

    @PluginMethod
    fun getStatus(call: PluginCall) {
        call.resolve(broadcaster.status())
    }

    @PluginMethod
    fun getStats(call: PluginCall) {
        call.resolve(broadcaster.stats())
    }

    @PluginMethod
    fun showPreview(call: PluginCall) {
        if (getPermissionState(CAMERA) != PermissionState.GRANTED) {
            return call.reject("Camera permission is not granted. Call requestPermissions() first.")
        }
        val x = call.getDouble("x") ?: return call.reject("x is required")
        val y = call.getDouble("y") ?: return call.reject("y is required")
        val width = call.getDouble("width") ?: return call.reject("width is required")
        val height = call.getDouble("height") ?: return call.reject("height is required")
        val radius = call.getDouble("cornerRadius") ?: 0.0
        launch(call) {
            val controller = broadcaster.previewController ?: PreviewController(bridge.webView)
            controller.show(x, y, width, height, radius)
            broadcaster.showPreview(controller)
            call.resolve()
        }
    }

    @PluginMethod
    fun hidePreview(call: PluginCall) {
        launch(call) {
            broadcaster.hidePreview()
            call.resolve()
        }
    }

    @PluginMethod
    override fun checkPermissions(call: PluginCall) {
        call.resolve(permissionResult())
    }

    @PluginMethod
    override fun requestPermissions(call: PluginCall) {
        val list = call.getArray("permissions")?.toList<String>()?.filter { it == CAMERA || it == MICROPHONE }
        val aliases = if (list.isNullOrEmpty()) arrayOf(CAMERA, MICROPHONE) else list.toTypedArray()
        val missing = aliases.filter { getPermissionState(it) != PermissionState.GRANTED }
        if (missing.isEmpty()) {
            call.resolve(permissionResult())
            return
        }
        requestPermissionForAliases(missing.toTypedArray(), call, "permissionsCallback")
    }

    @PermissionCallback
    private fun permissionsCallback(call: PluginCall) {
        call.resolve(permissionResult())
    }

    private fun permissionResult(): JSObject = JSObject().apply {
        put(CAMERA, getPermissionState(CAMERA).toString())
        put(MICROPHONE, getPermissionState(MICROPHONE).toString())
    }

    @PluginMethod
    fun getPluginVersion(call: PluginCall) {
        call.resolve(JSObject().apply { put("version", PLUGIN_VERSION) })
    }
}
