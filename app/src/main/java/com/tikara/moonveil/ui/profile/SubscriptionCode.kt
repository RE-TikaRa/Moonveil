package com.tikara.moonveil.ui.profile

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun subscriptionCode(name: String, url: String, core: String, raw: Boolean = false): com.google.zxing.common.BitMatrix {
    fun encode(value: String) = java.net.URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
    val link = if (raw) url else "clash://install-config?url=${encode(url)}&name=${encode(name)}&core=${encode(core)}"
    return QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 768, 768, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
}

@Composable
internal fun SubscriptionCode(profile: ConfigDocument, onDismiss: () -> Unit) {
    val source = requireNotNull(profile.source)
    var raw by rememberSaveable(profile.id) { mutableStateOf(false) }
    val image by produceState<Result<Bitmap>?>(null, profile, raw) {
        value = null
        value = withContext(Dispatchers.Default) {
            runCatching {
                val matrix = subscriptionCode(profile.name, source.location, profile.targetCore.directoryName, raw)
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
            Column {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(R.string.qr_import, R.string.qr_raw).forEachIndexed { index, label ->
                        SegmentedButton(selected = raw == (index == 1), onClick = { raw = index == 1 },
                            shape = SegmentedButtonDefaults.itemShape(index, 2)) { Text(stringResource(label)) }
                    }
                }
                image?.fold(
                    onSuccess = { Image(it.asImageBitmap(), stringResource(R.string.share_qr), Modifier.fillMaxWidth()) },
                    onFailure = { Text(stringResource(R.string.qr_too_long)) },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_editor_close)) } },
    )
}
