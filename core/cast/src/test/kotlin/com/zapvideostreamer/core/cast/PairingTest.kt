package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.IOException

class PairingTest {
    private class FakePersistence : PairingPersistence {
        var devices: List<PairingManager.PairedDevice> = emptyList()
        val saves = mutableListOf<List<PairingManager.PairedDevice>>()

        override fun loadDevices(): List<PairingManager.PairedDevice> = devices

        override fun saveDevices(devices: List<PairingManager.PairedDevice>) {
            this.devices = devices
            saves += devices
        }
    }

    @Test
    fun payloadRoundTripsUriAndJson() {
        val payload =
            PairingPayload(
                receiverId = "tv-1",
                receiverName = "Living Room & TV",
                host = "192.168.1.20",
                port = 8765,
                pairingToken = "token+/=",
                expiresAtMillis = 123_456L,
            )

        val uri = payload.toUri()
        assertThat(uri).startsWith("wvc-pair://v1?")
        assertThat(PairingPayload.parse(uri)).isEqualTo(payload)
        assertThat(PairingPayload.parse(payload.toJson())).isEqualTo(payload)
        assertThat(
            PairingPayload.parse("""{"receiverId":"tv","name":"TV","host":"1.2.3.4","port":9000,"token":"abc"}"""),
        )
            .isEqualTo(
                PairingPayload(
                    receiverId = "tv",
                    receiverName = "TV",
                    host = "1.2.3.4",
                    port = 9000,
                    pairingToken = "abc",
                ),
            )
    }

    @Test
    fun payloadRejectsInvalidValues() {
        assertThat(PairingPayload.parse(null)).isNull()
        assertThat(PairingPayload.parse("not-a-payload")).isNull()
        assertThat(PairingPayload.parse("wvc-pair://v1?receiverId=tv&host=1.2.3.4&port=99999&token=x")).isNull()
        assertThat(PairingPayload.parse("wvc-pair://v1?receiverId=tv&host=1.2.3.4&port=8765")).isNull()
        assertThat(PairingPayload.parse("""{"host":"1.2.3.4","port":8765,"token":"x","protocolVersion":99}""")).isNull()
    }

    @Test
    fun pairingManagerIssuesSingleUseTicketsAndPersistsDevices() {
        var now = 1_000L
        var tokenCounter = 0
        val persistence = FakePersistence()
        val manager =
            PairingManager(
                receiverId = "tv-1",
                receiverName = "Living Room TV",
                clock = { now },
                tokenGenerator = { "token-${++tokenCounter}" },
                ticketTtlMillis = 5_000L,
                persistence = persistence,
            )
        val ticket = manager.createTicket()
        assertThat(ticket.receiverId).isEqualTo("tv-1")
        assertThat(ticket.expiresAtMillis).isEqualTo(6_000L)
        assertThat(manager.isTicketActive(ticket.token)).isTrue()

        val outcome = manager.claim(PairingClaimRequest(ticket.token, " phone-1 ", "My Phone"))
        assertThat(outcome.success).isTrue()
        val response = outcome.response!!
        assertThat(response.deviceId).isEqualTo("phone-1")
        assertThat(response.deviceToken).isEqualTo("token-2")
        assertThat(response.receiverName).isEqualTo("Living Room TV")
        assertThat(response.receiverId).isEqualTo("tv-1")
        assertThat(manager.isValidToken("token-2")).isTrue()
        assertThat(manager.isValidToken("token-1")).isFalse()
        assertThat(manager.isTicketActive(ticket.token)).isFalse()
        assertThat(manager.claim(PairingClaimRequest(ticket.token, "phone-2", "Other")).success).isFalse()
        assertThat(persistence.saves).hasSize(1)

        now = 2_000L
        val seen = manager.markDeviceSeen("phone-1")
        assertThat(seen?.lastSeenMillis).isEqualTo(2_000L)
        assertThat(manager.revokeDevice("phone-1")).isTrue()
        assertThat(manager.pairedDevices()).isEmpty()
        assertThat(manager.isValidToken("token-2")).isFalse()
    }

    @Test
    fun expiredTicketsAreRejectedAndLoadedDevicesAreRestored() {
        var now = 1_000L
        val persistence = FakePersistence()
        persistence.devices =
            listOf(
                PairingManager.PairedDevice(
                    deviceId = "existing",
                    deviceName = "Existing Phone",
                    deviceToken = "existing-token",
                    pairedAtMillis = 100L,
                    lastSeenMillis = 200L,
                ),
            )
        val manager =
            PairingManager(
                clock = { now },
                tokenGenerator = { "new-token" },
                ticketTtlMillis = 1_000L,
                persistence = persistence,
            )
        assertThat(manager.isValidToken("existing-token")).isTrue()
        val ticket = manager.createTicket()
        now = 2_001L
        assertThat(manager.isTicketActive(ticket.token)).isFalse()
        val outcome = manager.claim(PairingClaimRequest(ticket.token, "device", "Device"))
        assertThat(outcome.success).isFalse()
        assertThat(outcome.error).contains("expired")
    }

    @Test
    fun pairsOverHttpAndUsesDeviceTokenForCastSession() {
        val pairingManager =
            PairingManager(
                receiverId = "tv-1",
                receiverName = "Living Room TV",
                tokenGenerator = sequenceGenerator("ticket-1", "device-token-1"),
            )
        val server =
            CastControlServer(
                authToken = "master-token",
                bindAddress = "127.0.0.1",
                pairingManager = pairingManager,
            ).start()
        try {
            val payload = pairingManager.createPayload("127.0.0.1", server.actualPort)
            val paired = PairingClient.pair(payload, deviceId = "phone-1", deviceName = "My Phone", clock = { 5_000L })

            assertThat(paired.id).isEqualTo("tv-1")
            assertThat(paired.name).isEqualTo("Living Room TV")
            assertThat(paired.host).isEqualTo("127.0.0.1")
            assertThat(paired.port).isEqualTo(server.actualPort)
            assertThat(paired.deviceToken).isNotEmpty()
            assertThat(paired.pairedAtMillis).isEqualTo(5_000L)
            assertThat(pairingManager.isValidToken(paired.deviceToken)).isTrue()

            val secondClaim = runCatching { PairingClient.claim(payload, "phone-2", "Other") }
            assertThat(secondClaim.exceptionOrNull()).isInstanceOf(IOException::class.java)

            val ping = ReceiverProbe.ping("127.0.0.1", server.actualPort)
            assertThat(ping?.receiverId).isEqualTo("tv-1")
            assertThat(ping?.receiverName).isEqualTo("Living Room TV")

            val castClient = CastControlClient(server.baseUrl, paired.deviceToken)
            try {
                val accepted =
                    castClient.createSession(
                        CastSessionRequest(
                            sessionId = "paired-session",
                            media = CastQueueItem("item", "Stream", "https://cdn.example/live.m3u8"),
                            handoffMode = HandoffMode.DIRECT,
                        ),
                    )
                assertThat(accepted.sessionId).isEqualTo("paired-session")
                assertThat(server.sessionSnapshot("paired-session")).isNotNull()
            } finally {
                castClient.close()
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun pairingServerRejectsUnknownTicketsAndDisabledPairing() {
        val pairingManager = PairingManager(receiverId = "tv-1")
        val server =
            CastControlServer(
                authToken = "master",
                bindAddress = "127.0.0.1",
                pairingManager = pairingManager,
            ).start()
        val noPairingServer =
            CastControlServer(authToken = "master", bindAddress = "127.0.0.1").start()
        try {
            val badPayload =
                PairingPayload(
                    receiverId = "tv-1",
                    receiverName = "TV",
                    host = "127.0.0.1",
                    port = server.actualPort,
                    pairingToken = "unknown-token",
                )
            val result = runCatching { PairingClient.claim(badPayload, "phone", "Phone") }
            assertThat(result.exceptionOrNull()?.message).contains("HTTP 401")

            val disabledPayload = badPayload.copy(port = noPairingServer.actualPort)
            val disabled = runCatching { PairingClient.claim(disabledPayload, "phone", "Phone") }
            assertThat(disabled.exceptionOrNull()?.message).contains("HTTP 404")
        } finally {
            server.close()
            noPairingServer.close()
        }
    }

    @Test
    fun pingResponseRoundTripsAndProbeReturnsNullWhenOffline() {
        val response = CastPingResponse("tv-1", "TV", CastProtocol.VERSION, pairingRequired = true)
        assertThat(CastJson.decodePingResponse(CastJson.encodePingResponse(response))).isEqualTo(response)
        assertThat(ReceiverProbe.ping("127.0.0.1", 1, timeoutMillis = 100)).isNull()
    }

    private fun sequenceGenerator(vararg values: String): () -> String {
        val iterator = values.iterator()
        return { iterator.next() }
    }

    @Test
    fun resolveOverridesScannedHostAndAcceptsTokenWithManualAddress() {
        val payload =
            PairingPayload(
                receiverId = "tv-1",
                receiverName = "Living Room TV",
                host = "10.0.2.15",
                port = 8765,
                pairingToken = "ticket-token",
            )
        val uri = payload.toUri()
        val overridden = PairingPayload.resolve(uri, hostOverride = "192.168.1.20", portOverride = 9000)
        assertThat(overridden?.host).isEqualTo("192.168.1.20")
        assertThat(overridden?.port).isEqualTo(9000)
        assertThat(overridden?.pairingToken).isEqualTo("ticket-token")

        val tokenOnly = PairingPayload.resolve("ticket-token", hostOverride = "192.168.1.20", portOverride = 8765)
        assertThat(tokenOnly?.host).isEqualTo("192.168.1.20")
        assertThat(tokenOnly?.port).isEqualTo(8765)
        assertThat(tokenOnly?.pairingToken).isEqualTo("ticket-token")

        assertThat(PairingPayload.resolve("ticket-token")).isNull()
        assertThat(PairingPayload.resolve("wvc-pair://v1?host=bad", hostOverride = "1.2.3.4", portOverride = 8765))
            .isNull()
    }
}
