package com.tikara.moonveil.ui.profile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.net.Uri
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.tikara.moonveil.R
import com.tikara.moonveil.core.config.ConfigDocument
import com.tikara.moonveil.core.config.ConfigSource
import com.tikara.moonveil.core.model.CoreType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val providerActions = listOf("com.github.metacubex.clash.meta", "com.github.metacubex.clash.alpha",
    "com.github.metacubex.clash").map { "$it.action.PROVIDE_URL" }

internal fun Uri.subscription(name: String? = null): ConfigDocument? {
    val link = scheme in setOf("clash", "clashmeta") && host == "install-config"
    val url = if (link) getQueryParameter("url") ?: getQueryParameter("src") ?: return null else toString()
    val interval = if (link) getQueryParameter("update-interval") else null
    val minutes = interval.orEmpty().minutesOrNull() ?: return null
    if (link && getQueryParameter("type")?.lowercase() !in setOf(null, "url", "file")) return null
    val address = url.toUri()
    val file = link && getQueryParameter("type").equals("file", true)
    if (file) {
        if (address.scheme != "content" || address.authority.isNullOrBlank()) return null
    } else if (address.scheme !in setOf("https", "http") || address.host.isNullOrBlank()) return null
    val title = if (link) getQueryParameter("name") else name
    val type = if (link) getQueryParameter("core") else null
    val core = if (type == null) CoreType.Mihomo else CoreType.entries.find { it.directoryName == type } ?: return null
    return ConfigDocument(name = title?.takeIf(String::isNotBlank) ?: address.host.orEmpty(),
        targetCore = core, source = ConfigSource(if (file) "" else url, minutes, useServerInterval = interval == null))
}

internal fun Context.decodeCode(uri: Uri): ConfigDocument? {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val size = maxOf(info.size.width, info.size.height)
        if (size > 2048) decoder.setTargetSampleSize((size + 2047) / 2048)
    }
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
    return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text.trim().toUri().subscription()
}

@Composable
internal fun SubscriptionImport(onResult: (ConfigDocument) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by rememberSaveable { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<Int?>(null) }
    var reading by remember { mutableStateOf(false) }
    var invalid by rememberSaveable { mutableStateOf(false) }

    fun accept(document: ConfigDocument?) {
        invalid = document == null
        if (document != null) onResult(document)
    }

    fun read(uri: Uri) {
        reading = true
        invalid = false
        scope.launch {
            try {
                accept(withContext(Dispatchers.IO) { context.decodeCode(uri) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                invalid = true
            } finally {
                reading = false
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        scanning = allowed
        if (!allowed) cameraError = R.string.qr_denied
    }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) read(uri)
    }
    val provider = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            accept(result.data?.data?.subscription(result.data?.getStringExtra("name")))
        }
    }
    val pm = context.packageManager
    val camera = remember(pm) { pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    val providers = remember(pm) {
        providerActions.flatMap { action ->
            pm.queryIntentActivities(Intent(action), 0).filter { it.activityInfo.exported }.map { entry ->
                val intent = Intent(action).setClassName(entry.activityInfo.packageName, entry.activityInfo.name)
                entry.loadLabel(pm).toString() to intent
            }
        }.distinctBy { it.second.component }
    }
    if (scanning) {
        SubscriptionScanner(onDismiss = { scanning = false }, onError = {
            scanning = false
            cameraError = R.string.qr_camera_error
        }) { text ->
            scanning = false
            accept(text.trim().toUri().subscription())
        }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (camera) TextButton(enabled = !reading, onClick = {
            cameraError = null
            invalid = false
            permission.launch(android.Manifest.permission.CAMERA)
        }) { Text(stringResource(R.string.qr_camera)) }
        TextButton(enabled = !reading, onClick = { cameraError = null; image.launch(arrayOf("image/*")) }) {
            Text(stringResource(R.string.qr_image))
        }
        for ((title, intent) in providers) Row {
            TextButton(enabled = !reading, onClick = {
                try {
                    provider.launch(intent)
                } catch (_: android.content.ActivityNotFoundException) {
                    invalid = true
                } catch (_: SecurityException) {
                    invalid = true
                }
            }) { Text(title) }
            IconButton(onClick = {
                val target = Uri.fromParts("package", requireNotNull(intent.component).packageName, null)
                context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target))
            }) {
                Icon(Icons.Filled.Info, stringResource(R.string.provider_details, title))
            }
        }
    }
    if (reading) LinearProgressIndicator()
    cameraError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
    if (invalid) Text(stringResource(R.string.qr_invalid), color = MaterialTheme.colorScheme.error)
}
