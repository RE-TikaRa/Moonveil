package com.tikara.moonveil.core.clash

import java.util.TimeZone
import java.util.concurrent.Executors

object NativeCore {
    init {
        System.loadLibrary("moonveil_jni")
    }

    // Both Go runtimes use Android's TLS_SLOT_APP. Keep this library off libbox threads.
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Mihomo JNI") }

    internal fun <T> call(action: () -> T): T = worker.submit<T>(action).get()

    fun start(storage: String, configuration: String, protector: String, identity: ByteArray?) =
        call { nativeStart(storage, configuration, protector, identity) }
    fun convert(links: ByteArray) = call { nativeConvert(links) }
    fun verifyGeo(path: String, kind: String) = call { nativeVerifyGeo(path, kind) }
    fun systemDns(servers: String) = worker.execute { nativeSystemDns(servers) }
    fun timeZone(zone: TimeZone = TimeZone.getDefault()) = worker.submit {
        nativeTimeZone(zone.id, zone.getOffset(System.currentTimeMillis()) / 1000)
    }
    fun systemProxy(enabled: Boolean) = call { nativeSystemProxy(enabled) }
    fun setMode(mode: String) = call { nativeSetMode(mode) }
    fun stop() = call { nativeStop() }
    fun startTun(fd: Int, stack: String, gateway: String, dns: String) = call { nativeStartTun(fd, stack, gateway, dns) }

    private external fun nativeStart(storage: String, configuration: String, protector: String, identity: ByteArray?): Int

    private external fun nativeConvert(links: ByteArray): ByteArray?

    private external fun nativeVerifyGeo(path: String, kind: String): Boolean

    private external fun nativeSystemDns(servers: String)

    private external fun nativeTimeZone(zone: String, offset: Int)

    private external fun nativeSystemProxy(enabled: Boolean): Int

    private external fun nativeSetMode(mode: String): Boolean

    private external fun nativeStop()

    private external fun nativeStartTun(fd: Int, stack: String, gateway: String, dns: String): Int
}
