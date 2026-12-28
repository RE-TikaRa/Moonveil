package com.tikara.moonveil.ui.profile

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.tikara.moonveil.core.model.CoreType
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionCodeTest {
    @Test
    fun decodedLinksKeepTheSubscriptionUrlAndCore() {
        val url = "https://example.org/config?x=a+b&v=甜%20茶&z=a%26b#note"
        val name = "配置 A & B + 🌙"
        fun decode(matrix: com.google.zxing.common.BitMatrix): String {
            val pixels = IntArray(matrix.width * matrix.height) {
                if (matrix[it % matrix.width, it / matrix.width]) 0xff000000.toInt() else -1
            }
            val image = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))
            return QRCodeReader().decode(image).text
        }
        for (core in CoreType.entries) {
            assertEquals(url, decode(subscriptionCode(name, url, core.directoryName, raw = true)))
            val link = URI(decode(subscriptionCode(name, url, core.directoryName)))
            assertEquals("clash", link.scheme)
            assertEquals("install-config", link.host)
            val query = link.rawQuery.split("&").associate {
                it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
            }
            assertEquals(mapOf("url" to url, "core" to core.directoryName, "name" to name), query)
        }
    }
}
