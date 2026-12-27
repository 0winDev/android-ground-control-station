package com.owindev.gcs.core.transport

import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Real sockets on the loopback interface. */
@Tag("REQ-070")
class UdpSenderTest {

    private val receiver = DatagramSocket(0, InetAddress.getLoopbackAddress()).apply { soTimeout = TIMEOUT_MS }
    private val destination = InetSocketAddress(receiver.localAddress, receiver.localPort)
    private val opened = mutableListOf<DatagramSocket>()

    private var newSocket: () -> DatagramSocket = ::DatagramSocket

    private lateinit var sender: UdpSender

    @BeforeEach
    fun setUp() {
        sender = UdpSender(socketFactory = { newSocket().also(opened::add) })
    }

    @AfterEach
    fun tearDown() {
        sender.close()
        receiver.close()
    }

    @Test
    fun `GIVEN a payload WHEN sending it THEN arrives as one datagram`() = runTest {
        val packet = DatagramPacket(ByteArray(PAYLOAD.size + 1), PAYLOAD.size + 1)

        val result = sender.send(PAYLOAD, destination)
        receiver.receive(packet)

        result shouldBeEqualTo SendResult.Sent
        packet.data.copyOf(packet.length) shouldBeEqualTo PAYLOAD
    }

    @Test
    fun `GIVEN two payloads WHEN sending them THEN share one socket with broadcast off`() = runTest {
        sender.send(PAYLOAD, destination)

        val result = sender.send(PAYLOAD, destination)

        result shouldBeEqualTo SendResult.Sent
        opened.map { it.broadcast } shouldBeEqualTo listOf(false)
    }

    @Test
    fun `GIVEN a socket that fails WHEN sending again THEN the failure is a value and a new socket sends`() = runTest {
        newSocket = { FailingSocket() }
        val failed = sender.send(PAYLOAD, destination)
        newSocket = ::DatagramSocket

        val result = sender.send(PAYLOAD, destination)

        failed shouldBeInstanceOf SendResult.Failed::class
        result shouldBeEqualTo SendResult.Sent
        opened.map { it.isClosed } shouldBeEqualTo listOf(true, false)
    }

    @Test
    fun `GIVEN a system with no socket to give WHEN sending THEN the failure is a value`() = runTest {
        newSocket = { throw SocketException("Too many open files") }

        val result = sender.send(PAYLOAD, destination)

        result shouldBeInstanceOf SendResult.Failed::class
    }

    @Test
    fun `GIVEN an unresolved destination WHEN sending THEN fails and opens no socket`() = runTest {
        val unresolved = InetSocketAddress.createUnresolved("atak.local", 4242)

        val result = sender.send(PAYLOAD, unresolved)

        result shouldBeInstanceOf SendResult.Failed::class
        opened.size shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN a sender that sent WHEN closing it THEN its socket closes`() = runTest {
        sender.send(PAYLOAD, destination)

        sender.close()
        val result = opened.map { it.isClosed }

        result shouldBeEqualTo listOf(true)
    }

    private class FailingSocket : DatagramSocket() {
        override fun send(packet: DatagramPacket): Unit = throw IOException("Network is unreachable")
    }

    private companion object {
        const val TIMEOUT_MS = 2_000
        val PAYLOAD = "<event/>".toByteArray()
    }
}
