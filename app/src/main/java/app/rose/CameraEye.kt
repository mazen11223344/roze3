package app.rose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.max

/** "عين" روز: تلتقط صورة (أمامية/خلفية) مع معاينة حية اختيارية. */
class CameraEye(private val ctx: Context, private val owner: LifecycleOwner) {
    private val bg = Executors.newSingleThreadExecutor()
    var previewView: PreviewView? = null
    var onVisibility: ((Boolean) -> Unit)? = null

    private fun selector() = if (Prefs.bool("cam_front", false)) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    private suspend fun provider(): ProcessCameraProvider? = suspendCancellableCoroutine { c ->
        val f = ProcessCameraProvider.getInstance(ctx)
        f.addListener({ c.resume(try { f.get() } catch (e: Exception) { null }) }, ContextCompat.getMainExecutor(ctx))
    }

    @Suppress("DEPRECATION")
    private suspend fun bind(p: ProcessCameraProvider, capture: Boolean): ImageCapture? = withContext(Dispatchers.Main) {
        p.unbindAll()
        val uses = mutableListOf<UseCase>()
        previewView?.let { pv ->
            onVisibility?.invoke(true)
            uses += Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
        }
        var ic: ImageCapture? = null
        if (capture) {
            ic = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setTargetResolution(Size(1280, 960)).build()
            uses += ic
        }
        if (uses.isNotEmpty()) p.bindToLifecycle(owner, selector(), *uses.toTypedArray())
        ic
    }

    private suspend fun release(p: ProcessCameraProvider) = withContext(NonCancellable + Dispatchers.Main) {
        try { p.unbindAll() } catch (e: Exception) { }
        onVisibility?.invoke(false)
    }

    /** يلتقط صورة ويعيدها Base64 JPEG (المعاينة تظهر أثناء الالتقاط) */
    suspend fun capture(): String? {
        val p = provider() ?: return null
        return try {
            val ic = bind(p, true) ?: return null
            delay(if (previewView != null) 1400 else 900)   // ضبط الإضاءة والتركيز
            suspendCancellableCoroutine<String?> { c ->
                ic.takePicture(bg, object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val buf = image.planes[0].buffer
                        val bytes = ByteArray(buf.remaining()); buf.get(bytes)
                        val rot = image.imageInfo.rotationDegrees
                        image.close()
                        c.resume(process(bytes, rot))
                    }
                    override fun onError(e: ImageCaptureException) { c.resume(null) }
                })
            }
        } catch (e: Exception) { null } finally { release(p) }
    }

    /** معاينة حية فقط لمدة محددة (مثلاً بعد تبديل الكاميرا) */
    suspend fun preview(ms: Long) {
        if (previewView == null) return
        val p = provider() ?: return
        try { bind(p, false); delay(ms) } catch (e: Exception) { } finally { release(p) }
    }

    private fun process(jpeg: ByteArray, rot: Int): String? {
        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
        var bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return null
        val scale = 896f / max(bmp.width, bmp.height)
        val m = Matrix().apply { postRotate(rot.toFloat()); if (scale < 1f) postScale(scale, scale) }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val o = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }
}
