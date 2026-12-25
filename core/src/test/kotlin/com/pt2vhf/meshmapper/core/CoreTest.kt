package com.pt2vhf.meshmapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MeshPacket.TransportMechanism

private const val NOW_S = 1_800_000_000L
private const val NOW = NOW_S * 1000
private const val OWN = 0x11111111
private val FIX = Fix(-15.793889, -47.882778, 8f, NOW - 1000)

class CoreTest {
    private fun packet(change: MeshPacket.Builder.() -> Unit = {}) = MeshPacket.Builder().apply {
        from = 0x22222222
        rx_time = (NOW_S - 1).toInt()
        rx_rssi = -97
        rx_snr = 5.25f
        transport_mechanism = TransportMechanism.TRANSPORT_LORA
        change()
    }.build()

    private fun sample(packet: MeshPacket, fix: Fix? = FIX) = sampleOf(packet, OWN, 11, fix, NOW)

    @Test
    fun `a live packet becomes a sample at the phone's position`() {
        assertEquals(Sample(NOW, FIX.lat, FIX.lon, 8f, -97, 5.25f, 22.75f), sample(packet()))
    }

    @Test
    fun `packets that say nothing about coverage here are left out`() {
        assertNull("own node", sample(packet { from = OWN }))
        assertNull("mqtt flag", sample(packet { via_mqtt = true }))
        assertNull("mqtt path", sample(packet { transport_mechanism = TransportMechanism.TRANSPORT_MQTT }))
        assertNull("no rssi", sample(packet { rx_rssi = null }))
        assertNull("rssi 0", sample(packet { rx_rssi = 0 }))
        assertNull("no time", sample(packet { rx_time = null }))
        assertNull("queued", sample(packet { rx_time = (NOW_S - 31).toInt() }))
        assertNull("clock far ahead", sample(packet { rx_time = (NOW_S + 6).toInt() }))
    }

    @Test
    fun `old firmware and a slightly fast radio clock still count`() {
        assertNotNull(sample(packet { transport_mechanism = TransportMechanism.TRANSPORT_INTERNAL }))
        assertNotNull(sample(packet { rx_time = (NOW_S + 5).toInt() }))
    }

    @Test
    fun `a missing, old or vague fix gives no sample`() {
        assertNull(sample(packet(), null))
        assertNull(sample(packet(), FIX.copy(timeMillis = NOW - 15_001)))
        assertNull(sample(packet(), FIX.copy(accuracyM = 51f)))
    }

    @Test
    fun `spread factor follows the preset or the custom setting`() {
        fun config(change: LoRaConfig.Builder.() -> Unit) = LoRaConfig.Builder().apply(change).build()
        assertEquals(11, null.spreadFactor())
        assertEquals(7, config { use_preset = true; modem_preset = LoRaConfig.ModemPreset.SHORT_FAST }.spreadFactor())
        assertEquals(9, config { use_preset = false; spread_factor = 9 }.spreadFactor())
        assertEquals(-17.5f, snrLimit(11), 0f)
        assertEquals(-20f, snrLimit(12), 0f)
    }

    @Test
    fun `nearby readings share a square that keeps the clearest`() {
        val grid = CoverageGrid()
        grid.add(-15.79390, -47.88280, 2f)
        grid.add(-15.79391, -47.88281, 20f)
        grid.add(-15.79392, -47.88282, 6f)
        assertEquals(1, grid.size)
        assertTrue(grid.toGeoJson().contains("\"STRONG\""))
        grid.add(-15.80000, -47.88280, 2f)
        assertEquals(2, grid.size)
        assertTrue(grid.toGeoJson().contains("\"WEAK\""))
    }

    @Test
    fun `the upload body matches the site's format`() {
        val sample = Sample(NOW + 999, -15.7938891, -47.8827784, 8.04f, -97, 5.25f, 0f)
        assertEquals(
            """{"schema":1,"install_id":"id","app_version":"0.1.0","samples":[""" +
                """{"t":1800000000,"lat":-15.79389,"lon":-47.88278,"acc":8.0,"rssi":-97,"snr":5.25}]}""",
            uploadBody("id", "0.1.0", listOf(sample)),
        )
    }

    @Test
    fun `only an acknowledged batch or a malformed one leaves the queue`() {
        assertEquals(UploadResult.ACCEPTED, uploadResult(200, """{"ok":true,"accepted":1}"""))
        assertEquals(UploadResult.RETRY, uploadResult(200, "<html>manutenção</html>"))
        assertEquals(UploadResult.REFUSED, uploadResult(400, ""))
        assertEquals(UploadResult.REFUSED, uploadResult(413, ""))
        for (status in listOf(404, 429, 500, 503)) assertEquals(UploadResult.RETRY, uploadResult(status, ""))
    }
}
