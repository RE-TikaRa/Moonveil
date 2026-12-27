package com.tikara.moonveil.core.config

import com.tikara.moonveil.core.clash.NativeCore
import java.io.OutputStream

internal fun String.isAgeConfig() = startsWith("age-encryption.org/v1") || startsWith("-----BEGIN AGE ENCRYPTED FILE-----")

internal object Age {
    private const val ENCRYPT = 0
    private const val DECRYPT = 1
    private const val DERIVE = 2
    private const val VALIDATE = 3

    private external fun transform(data: ByteArray, key: ByteArray, operation: Int): ByteArray?
    private external fun generateKeyPairNative(hybrid: Boolean): ByteArray?

    fun generate(output: OutputStream): String {
        val identity = requireNotNull(NativeCore.call { generateKeyPairNative(true) }) { "无法生成 age 密钥" }
        try {
            output.write(identity)
            val end = identity.indexOf('\n'.code.toByte())
            return identity.decodeToString(0, end).removePrefix("# public key: ")
        } finally {
            identity.fill(0)
        }
    }

    fun encrypt(data: ByteArray, recipient: ByteArray): ByteArray = try {
        requireNotNull(NativeCore.call { transform(data, recipient, ENCRYPT) }) { "无法加密配置，请检查 age 公钥文件" }
    } finally {
        data.fill(0)
        recipient.fill(0)
    }

    fun decrypt(data: ByteArray, identity: ByteArray): String = try {
        val plain = requireNotNull(NativeCore.call { transform(data, identity, DECRYPT) }) { "解密失败，请检查 age 私钥和配置文件" }
        try {
            plain.decodeToString(throwOnInvalidSequence = true)
        } finally {
            plain.fill(0)
        }
    } finally {
        identity.fill(0)
    }

    fun generateKeyPair(hybrid: Boolean): Pair<String, String> {
        val value = requireNotNull(NativeCore.call { generateKeyPairNative(hybrid) }) { "无法生成 age 密钥" }
        try {
            val lines = value.decodeToString().trimEnd().lines()
            return lines[1] to lines[0].removePrefix("# public key: ")
        } finally {
            value.fill(0)
        }
    }

    fun publicKeys(identity: String): String? = inspect(identity, DERIVE)

    fun validRecipients(recipients: String): Boolean = inspect(recipients, VALIDATE) != null

    private fun inspect(text: String, operation: Int): String? {
        val key = text.trim().encodeToByteArray()
        return try {
            NativeCore.call { transform(byteArrayOf(), key, operation) }?.decodeToString()
        } finally {
            key.fill(0)
        }
    }
}
