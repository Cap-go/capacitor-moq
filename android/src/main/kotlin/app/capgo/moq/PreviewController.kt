package app.capgo.moq

import android.graphics.Outline
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.webkit.WebView
import android.widget.FrameLayout
import app.capgo.moq.moqkit.publish.source.CameraCapture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Native camera preview drawn above the WebView at a rectangle given in CSS pixels. */
class PreviewController(private val webView: WebView) {
    private var surfaceView: SurfaceView? = null
    private var capture: CameraCapture? = null
    private var surfaceReady = false

    val isShowing: Boolean get() = surfaceView != null

    suspend fun show(x: Double, y: Double, width: Double, height: Double, cornerRadius: Double) =
        withContext(Dispatchers.Main) {
            val density = webView.resources.displayMetrics.density
            val parent = webView.parent as? ViewGroup ?: error("WebView has no parent view")
            val view = surfaceView ?: SurfaceView(webView.context).also { sv ->
                sv.setZOrderMediaOverlay(true)
                sv.holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceReady = true
                            runCatching { capture?.setPreviewSurface(holder.surface) }
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceReady = false
                            runCatching { capture?.setPreviewSurface(null) }
                        }
                    },
                )
                surfaceView = sv
            }
            val params = FrameLayout.LayoutParams((width * density).toInt(), (height * density).toInt())
            val left = (webView.left + x * density).toInt()
            val top = (webView.top + y * density).toInt()
            if (view.parent == null) parent.addView(view, params) else view.layoutParams = params
            view.x = left.toFloat()
            view.y = top.toFloat()
            val radius = (cornerRadius * density).toFloat()
            if (radius > 0f) {
                view.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, outline: Outline) {
                        outline.setRoundRect(0, 0, v.width, v.height, radius)
                    }
                }
                view.clipToOutline = true
            } else {
                view.clipToOutline = false
            }
        }

    suspend fun attach(camera: CameraCapture) = withContext(Dispatchers.Main) {
        capture = camera
        val sv = surfaceView ?: return@withContext
        if (surfaceReady) camera.setPreviewSurface(sv.holder.surface)
    }

    suspend fun detach() = withContext(Dispatchers.Main) {
        runCatching { capture?.setPreviewSurface(null) }
        capture = null
    }

    suspend fun remove() = withContext(Dispatchers.Main) {
        runCatching { capture?.setPreviewSurface(null) }
        capture = null
        surfaceView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        surfaceView = null
        surfaceReady = false
    }
}
