package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.clash.NativeCore
import java.io.OutputStream

internal fun String.isAgeConfig() = startsWith("age-encryption.org/v1") || startsWith("-----BEGIN AGE ENCRYPTED FILE-----")

internal object Age {
    private external fun transform(data: ByteArray, key: ByteArray?, decrypt: Boolean): ByteArray?

    fun generate(output: OutputStream): String {
        val identity = requireNotNull(NativeCore.call { transform(byteArrayOf(), null, false) }) { "无法生成 age 密钥" }
        try {
            output.write(identity)
            val end = identity.indexOf('\n'.code.toByte())
            return identity.decodeToString(0, end).removePrefix("# public key: ")
        } finally {
            identity.fill(0)
        }
    }

    fun encrypt(data: ByteArray, recipient: ByteArray): ByteArray = try {
        requireNotNull(NativeCore.call { transform(data, recipient, false) }) { "无法加密配置，请检查 age 公钥文件" }
    } finally {
        data.fill(0)
        recipient.fill(0)
    }

    fun decrypt(data: ByteArray, identity: ByteArray): String = try {
        val plain = requireNotNull(NativeCore.call { transform(data, identity, true) }) { "解密失败，请检查 age 私钥和配置文件" }
        try {
            plain.decodeToString(throwOnInvalidSequence = true)
        } finally {
            plain.fill(0)
        }
    } finally {
        identity.fill(0)
    }
}
