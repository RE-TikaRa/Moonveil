package com.tikara.moonveil.core.engine

import android.net.ConnectivityManager
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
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
                    if (client.peerCredentials.uid != Process.myUid()) return@use
                    try {
                        handle(client)
                    } catch (error: IOException) {
                        if (!closed) RuntimeLog.append("warning", error.message.orEmpty())
                    }
                }
            } catch (error: IOException) {
                if (!closed) RuntimeLog.append("error", error.message.orEmpty())
            }
        }
    }

    private fun handle(client: LocalSocket) {
        client.soTimeout = 5000
        val input = DataInputStream(client.inputStream)
        when (val operation = input.read()) {
            1 -> {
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
            OsConstants.IPPROTO_TCP, OsConstants.IPPROTO_UDP -> {
                fun endpoint() = InetSocketAddress(
                    InetAddress.getByAddress(ByteArray(16).also(input::readFully)), input.readUnsignedShort(),
                )
                val uid = try {
                    service.getSystemService(ConnectivityManager::class.java).getConnectionOwnerUid(operation, endpoint(), endpoint())
                } catch (_: SecurityException) {
                    return // VPN authorization can be revoked during lookup.
                }
                if (uid != Process.INVALID_UID) {
                    service.packageManager.getPackagesForUid(uid)?.firstOrNull()?.let { client.outputStream.write(it.encodeToByteArray()) }
                }
            }
        }
    }

    override fun close() {
        closed = true
        server.close()
    }
}
