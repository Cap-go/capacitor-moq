package app.capgo.moq

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import kotlin.math.hypot

/** One camera the broadcaster can open. */
data class CameraInfo(
    val deviceId: String,
    val label: String,
    val position: String,
    val lens: String,
    val focalLength35mm: Double?,
    val minZoom: Double,
    val maxZoom: Double,
    val hasTorch: Boolean,
) {
    fun toJS(): JSObject = JSObject().apply {
        put("deviceId", deviceId)
        put("label", label)
        put("position", position)
        put("lens", lens)
        focalLength35mm?.let { put("focalLength35mm", it) }
        put("minZoom", minZoom)
        put("maxZoom", maxZoom)
        put("hasTorch", hasTorch)
    }
}

/** Lists Camera2 cameras and classifies their lens from the 35 mm equivalent focal length. */
object CameraCatalog {
    private const val FULL_FRAME_DIAGONAL_MM = 43.27

    fun list(context: Context): List<CameraInfo> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ids = manager.cameraIdList.toMutableList()
        val result = mutableListOf<CameraInfo>()
        for (id in ids) {
            val info = try {
                describe(id, manager.getCameraCharacteristics(id))
            } catch (_: Exception) {
                null
            }
            if (info != null) result.add(info)
        }
        // Main back camera first, then the rest by position and focal length.
        return result.sortedWith(
            compareBy<CameraInfo>({ positionRank(it.position) }, { lensRank(it.lens) }, { it.focalLength35mm ?: 0.0 }),
        )
    }

    fun toJS(cameras: List<CameraInfo>): JSArray = JSArray().apply { cameras.forEach { put(it.toJS()) } }

    fun find(context: Context, deviceId: String): CameraInfo? = list(context).firstOrNull { it.deviceId == deviceId }

    private fun describe(id: String, c: CameraCharacteristics): CameraInfo? {
        val capabilities = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        if (!capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)) return null

        val position = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            CameraCharacteristics.LENS_FACING_BACK -> "back"
            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
            else -> "unknown"
        }
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val focal35 = if (focal != null && sensor != null && sensor.width > 0f) {
            val diagonal = hypot(sensor.width.toDouble(), sensor.height.toDouble())
            Math.round(focal * FULL_FRAME_DIAGONAL_MM / diagonal * 10.0) / 10.0
        } else {
            null
        }

        val isLogicalMulti = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)

        var minZoom = 1.0
        var maxZoom = (c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).toDouble()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                minZoom = it.lower.toDouble()
                maxZoom = it.upper.toDouble()
            }
        }

        val lens = when {
            isLogicalMulti || minZoom < 1.0 -> "multi"
            focal35 == null -> "unknown"
            focal35 < 20.0 -> "ultraWide"
            focal35 > 40.0 -> "telephoto"
            else -> "wide"
        }
        val torch = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val lensLabel = when (lens) {
            "ultraWide" -> "Ultra Wide"
            "telephoto" -> "Telephoto"
            "multi" -> "Multi-lens"
            "wide" -> "Wide"
            else -> "Camera"
        }
        val positionLabel = position.replaceFirstChar { it.uppercase() }
        val focalLabel = focal35?.let { " (${it.toInt()} mm)" } ?: ""
        return CameraInfo(
            deviceId = id,
            label = "$positionLabel $lensLabel$focalLabel",
            position = position,
            lens = lens,
            focalLength35mm = focal35,
            minZoom = minZoom,
            maxZoom = maxZoom,
            hasTorch = torch,
        )
    }

    private fun positionRank(position: String) = when (position) {
        "back" -> 0
        "front" -> 1
        "external" -> 2
        else -> 3
    }

    private fun lensRank(lens: String) = when (lens) {
        "multi" -> 0
        "wide" -> 1
        "ultraWide" -> 2
        "telephoto" -> 3
        else -> 4
    }
}
