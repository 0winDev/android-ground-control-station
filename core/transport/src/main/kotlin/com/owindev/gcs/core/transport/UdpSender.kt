package com.owindev.gcs.core.transport

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Sends datagrams from a socket of its own, on a port the system picks and nobody reads, so nothing that happens to it
 * reaches the vehicle link's [UdpTransport]. Broadcast is off, which Java turns on by default: the system refuses a
 * broadcast address. For one coroutine at a time.
 */
class UdpSender(
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val socketFactory: () -> DatagramSocket = ::DatagramSocket,
) : Closeable {

    private var socket: DatagramSocket? = null

    /**
     * Sends [payload] as one datagram to [to], opening the socket if there is none. Never throws on I/O: a failure is
     * [SendResult.Failed] and closes the socket, so the next call starts with a new one.
     */
    suspend fun send(payload: ByteArray, to: InetSocketAddress): SendResult = withContext(ioDispatcher) {
        if (to.isUnresolved) return@withContext SendResult.Failed(UnknownHostException("Unresolved destination"))
        try {
            openSocket().send(DatagramPacket(payload, payload.size, to))
            SendResult.Sent
        } catch (e: IOException) {
            close()
            SendResult.Failed(e)
        }
    }

    /** Closes the socket, if any; a later [send] opens another one. */
    override fun close() {
        socket?.close()
        socket = null
    }

    private fun openSocket(): DatagramSocket = socket ?: socketFactory().also {
        socket = it
        it.broadcast = false
    }
}
