package com.tikara.moonveil.core.clash

object NativeCore {
    init {
        System.loadLibrary("moonveil_jni")
    }

    external fun nativeStart(home: String, configuration: String): Int

    external fun nativeSetMode(mode: String): Boolean

    external fun nativeStop()

    external fun nativeStartTun(fd: Int, stack: String, gateway: String, dns: String): Int
}
