package com.tikara.moonveil.core.engine

import android.net.LocalServerSocket
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import com.tikara.moonveil.core.runtime.RuntimeLog
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import kotlin.concurrent.thread

internal class SocketProtector(private val service: VpnService) : Closeable {
    val name = "moonveil-protect-${UUID.randomUUID()}"
    private val server = LocalServerSocket(name)
    @Volatile private var closed = false

    init {
        thread(isDaemon = true, name = "VPN socket protection") {
            try {
                while (!closed) server.accept().use { client ->
                    check(client.peerCredentials.uid == Process.myUid())
                    client.soTimeout = 5000
                    check(client.inputStream.read() == 1)
                    val descriptors = client.ancillaryFileDescriptors.orEmpty()
                    var protected = false
                    try {
                        if (descriptors.size == 1) ParcelFileDescriptor.dup(descriptors.single()).use {
                            protected = service.protect(it.fd)
                        }
                    } finally {
                        descriptors.forEach(Os::close)
                    }
                    client.outputStream.write(if (protected) 1 else 0)
                }
            } catch (error: IOException) {
                if (!closed) RuntimeLog.append("error", error.message.orEmpty())
            }
        }
    }

    override fun close() {
        closed = true
        server.close()
    }
}
