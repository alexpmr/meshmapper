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
        hop_start = 3
        hop_limit = 3
        relay_node = 0x22
        transport_mechanism = TransportMechanism.TRANSPORT_LORA
        change()
    }.build()

    private fun reading(packet: MeshPacket, fix: Fix? = FIX) = readingOf(packet, OWN, 11, fix, NOW)
    private fun sample(packet: MeshPacket) = (reading(packet) as? Reading.Placed)?.sample

    @Test
    fun `a live packet becomes a sample at the phone's position`() {
        assertEquals(Sample(NOW, FIX.lat, FIX.lon, 8f, -97, 5.25f, 22.75f), sample(packet()))
    }

    @Test
    fun `packets that say nothing about coverage here are left out`() {
        assertEquals(Reading.NotHeard, reading(packet { from = OWN }))
        assertEquals(Reading.FromInternet, reading(packet { via_mqtt = true }))
        assertEquals(Reading.FromInternet, reading(packet { transport_mechanism = TransportMechanism.TRANSPORT_MQTT }))
        assertEquals(Reading.NotHeard, reading(packet { transport_mechanism = TransportMechanism.TRANSPORT_MULTICAST_UDP }))
        assertEquals(Reading.NotHeard, reading(packet { rx_rssi = null }))
        assertEquals(Reading.NotHeard, reading(packet { rx_rssi = 0 }))
        assertEquals(Reading.Old, reading(packet { rx_time = (NOW_S - 31).toInt() }))
        assertEquals(Reading.Old, reading(packet { rx_time = (NOW_S + 6).toInt() }))
    }

    @Test
    fun `only what the sender itself transmitted counts`() {
        assertEquals("repeated", Reading.Relayed, reading(packet { hop_limit = 2 }))
        assertEquals("another node's byte", Reading.Relayed, reading(packet { relay_node = 0x23 }))
        assertEquals("no hop start", Reading.Relayed, reading(packet { hop_start = 0; hop_limit = 0 }))
        assertNotNull("no relay byte", sample(packet { relay_node = 0 }))
        assertNotNull("sender ending in 00", sample(packet { from = 0x22222200; relay_node = 0xff }))
    }

    @Test
    fun `old firmware and a radio whose clock is unset or slightly fast still count`() {
        assertNotNull(sample(packet { rx_time = null }))
        assertNotNull(sample(packet { transport_mechanism = TransportMechanism.TRANSPORT_INTERNAL }))
        assertNotNull(sample(packet { rx_time = (NOW_S + 5).toInt() }))
    }

    @Test
    fun `a missing, old or vague fix gives no sample`() {
        assertEquals(Reading.NoPosition, reading(packet(), null))
        assertEquals(Reading.NoPosition, reading(packet(), FIX.copy(timeMillis = NOW - 15_001)))
        assertEquals(Reading.VaguePosition, reading(packet(), FIX.copy(accuracyM = 51f)))
    }

    @Test
    fun `a reception in the radio's log becomes a sample`() {
        val line = "Lora RX (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff, transport = 1, WantAck=0, HopLim=3 Ch=8 " +
            "encrypted len=53 rxtime=1782500000 rxSNR=-7.25 rxRSSI=-104 hopStart=3 relay=0x54)\n"
        val packet = receptionIn(line, NOW)!!
        assertEquals(0xda639b54.toInt(), packet.from)
        val sample = sample(packet)!!
        assertEquals(-104, sample.rssi)
        assertEquals(-7.25f, sample.snr)

        // The firmware leaves out an SNR of exactly 0.
        assertEquals(0f, receptionIn(line.replace(" rxSNR=-7.25", ""), NOW)!!.rx_snr)
        assertNull(sample(receptionIn(line.replace(" hopStart", " via MQTT hopStart"), NOW)!!))
        assertEquals(Reading.Relayed, reading(receptionIn(line.replace("HopLim=3", "HopLim=2"), NOW)!!))
        assertEquals(Reading.Relayed, reading(receptionIn(line.replace("relay=0x54", "relay=0x55"), NOW)!!))
        assertEquals(Reading.Relayed, reading(receptionIn(line.replace(" hopStart=3", ""), NOW)!!))
        assertNull(sample(receptionIn(line.replace("da639b54", "%08x".format(OWN)), NOW)!!))
    }

    @Test
    fun `other log lines report no reception`() {
        assertNull(receptionIn("Started Tx (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff rxSNR=5 rxRSSI=-90)", NOW))
        assertNull(receptionIn("Received text msg from=0xda639b54, msg=Lora RX (id=0x1 fr=0xda639b54 rxRSSI=-1)", NOW))
        assertNull(receptionIn("Lora RX (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff, encrypted len=53)", NOW))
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
    fun `nearby readings share a spot where the clearest was heard`() {
        val grid = CoverageGrid()
        grid.add(-15.79390, -47.88280, 2f)
        grid.add(-15.79391, -47.88281, 20f)
        grid.add(-15.79392, -47.88282, 6f)
        assertEquals(1, grid.size)
        assertTrue(grid.toGeoJson().contains("\"STRONG\""))
        assertTrue(grid.toGeoJson().contains("[-47.882810,-15.793910]"))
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
