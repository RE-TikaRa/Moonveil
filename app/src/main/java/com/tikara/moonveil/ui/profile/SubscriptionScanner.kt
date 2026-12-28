package com.tikara.moonveil.ui.profile

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlin.math.abs

internal fun decodeFrame(data: ByteArray, width: Int, height: Int, stride: Int): String? {
    val source = PlanarYUVLuminanceSource(data, stride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    }
}

@Composable
internal fun SubscriptionScanner(onError: () -> Unit, onResult: (String) -> Unit) {
    val context = LocalContext.current
    val read by rememberUpdatedState(onResult)
    val fail by rememberUpdatedState(onError)
    val view = remember(context) { SurfaceView(context) }
    var ratio by remember { mutableFloatStateOf(0.75f) }
    AndroidView(factory = { view }, modifier = Modifier.heightIn(max = 320.dp).aspectRatio(ratio))
    LifecycleResumeEffect(view) {
        val callback = object : SurfaceHolder.Callback {
            private var scanner: CameraScan? = null

            override fun surfaceCreated(holder: SurfaceHolder) {
                scanner = CameraScan(context, { fail() }, { read(it) }).also { scan ->
                    scan.open(holder) { ratio = it }
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                scanner?.close()
                scanner = null
            }
        }
        view.holder.addCallback(callback)
        if (view.holder.surface.isValid) callback.surfaceCreated(view.holder)
        onPauseOrDispose {
            view.holder.removeCallback(callback)
            callback.surfaceDestroyed(view.holder)
        }
    }
}

private class CameraScan(val context: Context, val fail: () -> Unit, val read: (String) -> Unit) {
    private val worker = HandlerThread("QR").apply { start() }
    private val handler = Handler(worker.looper)
    private var camera: CameraDevice? = null
    private var reader: ImageReader? = null
    private var closed = false

    fun close() {
        if (closed) return
        closed = true
        camera?.close()
        reader?.setOnImageAvailableListener(null, null)
        handler.post { reader?.close() }
        worker.quitSafely()
    }

    private fun error() {
        if (!closed) {
            close()
            fail()
        }
    }

    fun open(holder: SurfaceHolder, resize: (Float) -> Unit) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return error()
        try {
            val manager = context.getSystemService(CameraManager::class.java)
            val ids = manager.cameraIdList
            val id = ids.firstOrNull {
                manager.getCameraCharacteristics(it)[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.first()
            val info = manager.getCameraCharacteristics(id)
            val streams = requireNotNull(info[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP])
            val sizes = streams.getOutputSizes(SurfaceHolder::class.java).toSet()
            val size = streams.getOutputSizes(ImageFormat.YUV_420_888).filter { it in sizes }
                .minBy { abs(it.width * it.height - 1280 * 720) }
            val angle = requireNotNull(info[CameraCharacteristics.SENSOR_ORIENTATION]) - context.display.rotation * 90
            val ratio = size.width.toFloat() / size.height
            resize(if (angle % 180 == 0) ratio else 1 / ratio)
            holder.setFixedSize(size.width, size.height)
            val frames = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            var data = ByteArray(0)
            reader = frames
            frames.setOnImageAvailableListener({ source ->
                source.acquireLatestImage()?.use { frame ->
                    val plane = frame.planes[0]
                    val buffer = plane.buffer
                    if (data.size != buffer.remaining()) data = ByteArray(buffer.remaining())
                    buffer.get(data)
                    val text = decodeFrame(data, frame.width, frame.height, plane.rowStride) ?: return@use
                    context.mainExecutor.execute {
                        if (!closed) {
                            close()
                            read(text)
                        }
                    }
                }
            }, handler)
            manager.openCamera(id, context.mainExecutor, object : CameraDevice.StateCallback() {
                override fun onDisconnected(device: CameraDevice) { device.close(); error() }
                override fun onError(device: CameraDevice, code: Int) { device.close(); error() }
                override fun onOpened(device: CameraDevice) {
                    if (closed) return device.close()
                    camera = device
                    val surfaces = listOf(holder.surface, frames.surface)
                    val callback = object : CameraCaptureSession.StateCallback() {
                        override fun onConfigureFailed(session: CameraCaptureSession) = error()
                        override fun onConfigured(session: CameraCaptureSession) {
                            if (closed) return session.close()
                            try {
                                val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                surfaces.forEach(request::addTarget)
                                session.setRepeatingRequest(request.build(), null, null)
                            } catch (_: Exception) { error() }
                        }
                    }
                    try {
                        device.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                            surfaces.map(::OutputConfiguration), context.mainExecutor, callback))
                    } catch (_: Exception) { error() }
                }
            })
        } catch (_: Exception) { error() }
    }
}
