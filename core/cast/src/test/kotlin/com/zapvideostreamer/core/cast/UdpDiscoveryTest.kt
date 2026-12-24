package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class UdpDiscoveryTest {
    @Test
    fun responderAnnouncesReceiverToDiscoveryClient() {
        val responder =
            UdpDiscoveryResponder(
                receiverId = "tv-udp",
                receiverName = "UDP TV",
                controlPort = 8765,
                discoveryPort = 0,
                bindAddress = "127.0.0.1",
            ).start()
        try {
            val client =
                UdpDiscoveryClient(
                    discoveryPort = responder.port,
                    timeoutMillis = 500L,
                    targetAddressesProvider = { listOf(InetAddress.getLoopbackAddress()) },
                )
            val receivers = client.discover()

            assertThat(receivers).hasSize(1)
            val receiver = receivers.single()
            assertThat(receiver.id).isEqualTo("tv-udp")
            assertThat(receiver.name).isEqualTo("UDP TV")
            assertThat(receiver.host).isEqualTo("127.0.0.1")
            assertThat(receiver.port).isEqualTo(8765)
            assertThat(receiver.protocolVersion).isEqualTo(CastProtocol.VERSION)
            assertThat(receiver.pairingRequired).isTrue()
            assertThat(receiver.source).isEqualTo(DiscoverySource.UDP)
        } finally {
            responder.close()
        }
    }

    @Test
    fun responderIncludesAdvertisedHostAndIgnoresInvalidPackets() {
        val responder =
            UdpDiscoveryResponder(
                receiverId = "tv-2",
                receiverName = "Bedroom TV",
                controlPort = 9000,
                discoveryPort = 0,
                bindAddress = "127.0.0.1",
                advertisedHost = "192.168.1.50",
                pairingRequired = false,
            ).start()
        try {
            val noise = DatagramSocket()
            noise.use {
                val junk = "not-json".toByteArray()
                it.send(
                    DatagramPacket(
                        junk,
                        junk.size,
                        InetAddress.getLoopbackAddress(),
                        responder.port,
                    ),
                )
            }
            val client =
                UdpDiscoveryClient(
                    discoveryPort = responder.port,
                    timeoutMillis = 400L,
                    targetAddressesProvider = { listOf(InetAddress.getLoopbackAddress()) },
                )
            val receiver = client.discover().single()
            assertThat(receiver.host).isEqualTo("192.168.1.50")
            assertThat(receiver.port).isEqualTo(9000)
            assertThat(receiver.pairingRequired).isFalse()
        } finally {
            responder.close()
        }
    }

    @Test
    fun clientReturnsEmptyWhenNoResponderAnswers() {
        val reserved = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val port = reserved.localPort
        reserved.close()
        val client =
            UdpDiscoveryClient(
                discoveryPort = port,
                timeoutMillis = 150L,
                targetAddressesProvider = { listOf(InetAddress.getLoopbackAddress()) },
            )
        assertThat(client.discover()).isEmpty()
    }
}
