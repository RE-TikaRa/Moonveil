package com.tikara.moonveil.ui.profile

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun subscriptionCode(name: String, url: String, core: String): com.google.zxing.common.BitMatrix {
    fun encode(value: String) = java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    val link = "clash://install-config?url=${encode(url)}&name=${encode(name)}&core=${encode(core)}"
    return QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 768, 768)
}

@Composable
internal fun SubscriptionCode(profile: ConfigDocument, onDismiss: () -> Unit) {
    val source = requireNotNull(profile.source)
    val image by produceState<Result<Bitmap>?>(null, profile) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val matrix = subscriptionCode(profile.name, source.location, profile.targetCore.directoryName)
                val pixels = IntArray(matrix.width * matrix.height) {
                    if (matrix[it % matrix.width, it / matrix.width]) Color.BLACK else Color.WHITE
                }
                Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(profile.name) },
        text = {
            image?.fold(
                onSuccess = { Image(it.asImageBitmap(), stringResource(R.string.share_qr), Modifier.fillMaxWidth()) },
                onFailure = { Text(stringResource(R.string.qr_too_long)) },
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_editor_close)) } },
    )
}
