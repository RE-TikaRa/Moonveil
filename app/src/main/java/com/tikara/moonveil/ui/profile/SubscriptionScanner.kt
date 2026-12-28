package com.tikara.moonveil.ui.profile

import androidx.camera.core.CameraSelector
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.tikara.moonveil.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor

internal fun decodeFrame(data: ByteArray, width: Int, height: Int, stride: Int): String? {
    val source = PlanarYUVLuminanceSource(data, stride, height, 0, 0, width, height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    }
}

@Composable
internal fun SubscriptionScanner(onDismiss: () -> Unit, onError: () -> Unit, onResult: (String) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        val owner = LocalLifecycleOwner.current
        val read by rememberUpdatedState(onResult)
        val fail by rememberUpdatedState(onError)
        val preview = remember(context) {
            PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FIT_CENTER
            }
        }
        Surface {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                AndroidView(factory = { preview }, modifier = Modifier.fillMaxWidth().weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.profile_cancel))
                }
            }
        }
        LifecycleResumeEffect(preview, owner) {
            val controller = LifecycleCameraController(context)
            controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            var data = ByteArray(0)
            controller.setImageAnalysisAnalyzer(Dispatchers.Default.asExecutor()) { frame ->
                frame.use {
                    val plane = frame.planes[0]
                    val buffer = plane.buffer
                    if (data.size != buffer.remaining()) data = ByteArray(buffer.remaining())
                    buffer.get(data)
                    val text = decodeFrame(data, frame.width, frame.height, plane.rowStride) ?: return@use
                    context.mainExecutor.execute {
                        if (preview.controller === controller) {
                            preview.controller = null
                            read(text)
                        }
                    }
                }
            }
            preview.controller = controller
            val ready = controller.initializationFuture
            ready.addListener({
                if (preview.controller === controller) {
                    try {
                        ready.get()
                        if (!controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                            controller.cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA
                        }
                        controller.bindToLifecycle(owner)
                    } catch (_: Exception) {
                        fail()
                    }
                }
            }, context.mainExecutor)
            onPauseOrDispose {
                preview.controller = null
                controller.clearImageAnalysisAnalyzer()
                controller.unbind()
            }
        }
    }
}
