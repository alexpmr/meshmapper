package com.pt2vhf.meshmapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.LogRecord
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MeshPacket.TransportMechanism
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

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

    private fun reading(packet: MeshPacket, fix: Fix? = FIX) = readingOf(packet, OWN, LoraSettings(11, "LONG_FAST"), fix, NOW)
    private fun sample(packet: MeshPacket) = (reading(packet) as? Reading.Placed)?.sample

    @Test
    fun `a live packet becomes a sample at the phone's position`() {
        val signal = Signal(-97, 5.25f, 22.75f, hops = null)
        assertEquals(Sample(NOW, FIX.lat, FIX.lon, 8f, "LONG_FAST", signal), sample(packet()))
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
    fun `a packet that a neighbour repeated by radio counts unless it came through MQTT`() {
        val repeated: MeshPacket.Builder.() -> Unit = { hop_start = 3; hop_limit = 1; relay_node = 0x99 }
        assertNotNull(sample(packet(repeated)))
        assertEquals(Reading.FromInternet, reading(packet { repeated(); via_mqtt = true }))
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
        assertEquals(Signal(-104, -7.25f, 10.25f, hops = 0), sample.signal)

        // The firmware leaves out an SNR of exactly 0.
        assertEquals(0f, receptionIn(line.replace(" rxSNR=-7.25", ""), NOW)!!.rx_snr)
        assertNull(sample(receptionIn(line.replace(" hopStart", " via MQTT hopStart"), NOW)!!))
        assertNull(sample(receptionIn(line.replace("da639b54", "%08x".format(OWN)), NOW)!!))
    }

    @Test
    fun `other log lines report no reception`() {
        assertNull(receptionIn("Started Tx (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff rxSNR=5 rxRSSI=-90)", NOW))
        assertNull(receptionIn("Received text msg from=0xda639b54, msg=Lora RX (id=0x1 fr=0xda639b54 rxRSSI=-1)", NOW))
        assertNull(receptionIn("Lora RX (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff, encrypted len=53)", NOW))
    }

    @Test
    fun `hops tell a direct packet from a repeated one`() {
        fun hops(start: Int, limit: Int, relay: Int) =
            sample(packet { hop_start = start; hop_limit = limit; relay_node = relay })!!.signal!!.hops
        assertEquals(0, hops(3, 3, 0x22))
        assertEquals("old radio", 0, hops(3, 3, 0))
        assertEquals("repeated without losing a hop", 1, hops(3, 3, 0x99))
        assertEquals(2, hops(3, 1, 0x99))
        assertEquals("no hop start", null, hops(0, 0, 0))
    }

    @Test
    fun `LoRa settings follow the preset or the custom setting`() {
        fun config(change: LoRaConfig.Builder.() -> Unit) = LoRaConfig.Builder().apply(change).build()
        assertEquals(LoraSettings(11, null), null.settings())
        assertEquals(LoraSettings(11, "LONG_FAST"), config { use_preset = true }.settings())
        assertEquals(
            LoraSettings(9, "MEDIUM_FAST"),
            config { use_preset = true; modem_preset = LoRaConfig.ModemPreset.MEDIUM_FAST }.settings(),
        )
        assertEquals(LoraSettings(8, "CUSTOM"), config { use_preset = false; spread_factor = 8 }.settings())
        assertEquals(
            LoraSettings(9, "MEDIUM_FAST"),
            presetSetIn("Set radio: region=ANZ, name=MediumFast, config=4, ch=20, power=22\n"),
        )
        assertNull(presetSetIn("Radio freq=916.250, config.lora.frequency_offset=0.000"))
    }

    @Test
    fun `ten quiet minutes in one place are a silence`() {
        /** Feeds a fix every 10 s from [from] to [to] and returns when silences were reported, in seconds. */
        fun SilenceWatch.stay(from: Int, to: Int, listening: Boolean = true, at: Fix = FIX) =
            (from..to step 10).filter { onFix(at.copy(timeMillis = NOW + it * 1000L), listening) }

        assertEquals(listOf(600, 1200), SilenceWatch().stay(0, 1500))

        val interrupted = SilenceWatch()
        interrupted.stay(0, 500)
        interrupted.onReception()
        assertEquals(listOf(1110), interrupted.stay(510, 1200))

        val moved = SilenceWatch()
        moved.stay(0, 500)
        assertEquals(emptyList<Int>(), moved.stay(510, 1000, at = FIX.copy(lat = FIX.lat + 0.001)))

        val offline = SilenceWatch()
        offline.stay(0, 500)
        offline.stay(510, 510, listening = false)
        assertEquals(emptyList<Int>(), offline.stay(520, 1000))

        val noGps = SilenceWatch()
        noGps.stay(0, 500)
        assertEquals("gap without a fix", emptyList<Int>(), noGps.stay(600, 1100))
        assertEquals("vague fix", emptyList<Int>(), SilenceWatch().stay(0, 900, at = FIX.copy(accuracyM = 60f)))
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

        grid.add(-15.79390, -47.88280, null)
        grid.add(-15.81000, -47.88280, null)
        assertEquals(1, Regex("SILENT").findAll(grid.toGeoJson()).count())
        grid.add(-15.81000, -47.88280, -3f)
        assertEquals(0, Regex("SILENT").findAll(grid.toGeoJson()).count())
    }

    @Test
    fun `the upload body matches the site's format`() {
        val heard = Sample(NOW + 999, -15.7938891, -47.8827784, 8.04f, "LONG_FAST", Signal(-97, 5.25f, 0f, 2))
        val unknown = heard.copy(preset = null, signal = Signal(-97, 5.25f, 0f, null))
        val place = """"t":1800000000,"lat":-15.79389,"lon":-47.88278,"acc":8.0"""
        assertEquals(
            """{"schema":1,"install_id":"id","app_version":"0.1.0","samples":[""" +
                """{$place,"rssi":-97,"snr":5.25,"preset":"LONG_FAST","hops":2},""" +
                """{$place,"rssi":-97,"snr":5.25},""" +
                """{$place,"preset":"LONG_FAST","silent":true}]}""",
            uploadBody("id", "0.1.0", listOf(heard, unknown, heard.copy(signal = null))),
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

    @Test
    fun `the version on Play is told apart from a reply that does not say it`() {
        fun told(play: String) =
            playVersionIn("""{"schema":1,"product":"meshmapper","status":"unpublished","version":null$play}""")
        assertEquals(
            PlayVersion(8, "0.6.0"),
            told(""","play":{"version":"0.6.0","code":8,"url":"https://play.google.com/"}"""),
        )
        assertNull(told(""","play":{"version":"0.6.0"}"""))
        assertNull(told(""","play":{"version":null,"code":8}"""))
        assertNull(told(""","play":null"""))
        assertNull(told(""))
        assertNull(playVersionIn("""{"error":"Produto invalido"}"""))
        assertNull(playVersionIn("<html>"))
    }

    @Test
    fun `the covered area leaves out places where nothing was heard`() {
        val grid = CoverageGrid()
        grid.add(-15.0, -47.0, null)
        assertNull(grid.covered())
        grid.add(-15.8, -47.9, 3f)
        assertEquals(Area(-15.8, -47.9, -15.8, -47.9), grid.covered())
        grid.add(-15.7, -48.1, 14f)
        assertEquals(Area(-15.8, -48.1, -15.7, -47.9), grid.covered())
    }

    @Test
    fun `the public map is asked for whole blocks around what is on screen`() {
        assertEquals(
            "z=15&bbox=-47.900,-15.850,-47.850,-15.750",
            publicCoverageQuery(Area(-15.81, -47.89, -15.79, -47.87), 14.0),
        )
        assertEquals(
            publicCoverageQuery(Area(-15.81, -47.89, -15.79, -47.87), 14.0),
            publicCoverageQuery(Area(-15.812, -47.888, -15.792, -47.868), 14.2),
        )
        assertEquals("z=1&bbox=-180.000,-90.000,179.999,89.999", publicCoverageQuery(Area(-85.0, -200.0, 85.0, 200.0), 0.0))
    }

    @Test
    fun `the public coverage draws the clearest areas last`() {
        val geoJson = publicCoverageGeoJson(
            """{"cells":[[-15.8,-47.9,-73.8,5.8],[-15.7,-47.8,-120,-16]],"silent":[[-15.6,-47.7]],"truncated":false}""",
        )!!
        val drawn = Regex("\"quality\":\"(\\w+)\".*?\\[(.*?)]").findAll(geoJson).map { it.groupValues.drop(1) }.toList()
        assertEquals(
            listOf(
                listOf("SILENT", "-47.700000,-15.600000"),
                listOf("WEAK", "-47.800000,-15.700000"),
                listOf("STRONG", "-47.900000,-15.800000"),
            ),
            drawn,
        )
        assertNull(publicCoverageGeoJson("""{"error":"bbox"}"""))
        assertNull(publicCoverageGeoJson("<html>"))
    }

    @Test
    fun `the public area joins the phone's own`() {
        val area = publicCoverageArea("""{"cells":1,"bounds":[-47.81,-15.846,-47.809,-15.845]}""")!!
        assertEquals(Area(-15.846, -47.81, -15.845, -47.809), area)
        assertEquals(Area(-16.0, -47.81, -15.845, -47.0), area + Area(-16.0, -47.5, -15.9, -47.0))
        assertNull(publicCoverageArea("""{"cells":0,"bounds":null}"""))
    }

    @Test
    fun `the signal of each hour and of the last minutes is an average`() {
        val hour = 3_600_000L
        val heard = listOf(0L to 4f, 1L to 8f, 2 * hour to 20f).map { (time, margin) -> Heard(time, Signal(-90, 0f, margin, null)) }
        val hours = byHour(heard) { (it / hour).toInt() }
        assertEquals(24, hours.size)
        assertEquals(listOf(2 to 6f, null, 1 to 20f, null), hours.take(4).map { it?.run { count to marginDb } })
        assertEquals(-93f, hours[0]!!.noiseDbm!!, 0.05f)
        assertEquals(6f, recentMargin(heard, RECENT_MS))
        assertNull(recentMargin(heard, hour))
    }

    @Test
    fun `a weak packet tells the noise around the radio`() {
        // Far below the noise, almost all the power received is noise.
        assertEquals(-105.4f, noiseUnder(Signal(-105, -10f, 7.5f, 0))!!, 0.05f)
        assertEquals(-108.0f, noiseUnder(Signal(-105, 0f, 17.5f, 0))!!, 0.05f)
        assertNull(noiseUnder(Signal(-40, 6f, 23.5f, 0)))

        fun at(minutesAgo: Int, rssi: Int) = Heard(NOW - minutesAgo * 60_000L, Signal(rssi, -20f, 0f, 0))
        val heard = listOf(at(90, -70), at(30, -112), at(20, -60), at(10, -111))
        assertEquals(-111f, recentNoise(heard, NOW)!!, 0.1f)
        assertNull(recentNoise(heard.take(1), NOW))
        assertEquals(listOf(Noise.QUIET, Noise.MODERATE, Noise.LOUD), listOf(-100f, -95f, -89f).map(::noiseLevelOf))
    }

    @Test
    fun `the radio's battery comes from its log or from its own telemetry`() {
        assertEquals(Battery(85, false), batteryIn("Battery: usbPower=0, isCharging=0, batMv=4012, batPct=85\n"))
        assertEquals(Battery(40, true), batteryIn("Battery: usbPower=1, isCharging=1, batMv=3800, batPct=40"))
        assertNull(batteryIn("Received text msg from=0x1, msg=Battery: usbPower=0, isCharging=0, batMv=4012, batPct=85"))

        fun telemetry(sender: Int, level: Int) = packet {
            from = sender
            val metrics = DeviceMetrics.Builder().battery_level(level).build()
            decoded = Data.Builder().portnum(PortNum.TELEMETRY_APP)
                .payload(Telemetry.ADAPTER.encodeByteString(Telemetry.Builder().device_metrics(metrics).build())).build()
        }
        assertEquals(Battery(62, false), batteryIn(telemetry(OWN, 62), OWN))
        assertEquals(Battery(null, true), batteryIn(telemetry(OWN, 101), OWN))
        assertNull(batteryIn(telemetry(OWN + 1, 62), OWN))
        assertNull(batteryIn(packet(), OWN))
    }

    @Test
    fun `an area takes four times the tiles at each zoom`() {
        assertEquals(1L + 4 + 16, Area(-85.0, -180.0, 85.0, 180.0).tiles(2))
        // One place is in a single tile at every zoom.
        assertEquals(15L, Area(-15.8, -47.9, -15.8, -47.9).tiles(14))
    }

    @Test
    fun `the exported line leaves out what is not known`() {
        val sample = Sample(1_800_000_000_000, -15.79, -47.88, 8f, "LONG_FAST", Signal(-97, 5.25f, 22.75f, 2))
        assertEquals("2027-01-15T08:00:00Z,-15.790000,-47.880000,8.0,LONG_FAST,-97,5.25,2,0\n", csvLine(sample))
        assertEquals("2027-01-15T08:00:00Z,-15.790000,-47.880000,8.0,,,,,\n", csvLine(sample.copy(preset = null, signal = null)))
        assertEquals(csvLine(sample).count { it == ',' }, CSV_HEADER.count { it == ',' })
    }

    @Test
    fun `a log line split over notifications is put together`() {
        val long = "Lora RX (id=0x1a2b3c4d fr=0xda639b54 to=0xffffffff, WantAck=0, HopLim=3 Ch=8 rxSNR=-7.25 rxRSSI=-104)"
        fun record(line: String) = LogRecord.ADAPTER.encode(LogRecord.Builder().message(line).source("RadioIf").build())
        val pieces = LogPieces()
        assertEquals("short", pieces.add(record("short")))
        val split = record(long).asList().chunked(40).map { it.toByteArray() }
        assertEquals(List(split.size - 1) { null } + long, split.map(pieces::add))
        // The end of a record is lost, and the next one still counts.
        assertNull(pieces.add(split[0]))
        assertEquals("next", pieces.add(record("next")))
    }

    @Test
    fun `radios are told from other devices by the name`() {
        assertTrue(listOf("Meshtastic_ab12", "PT2V_0f3c", "\uD83D\uDCE1_9b54").all(::isRadioName))
        assertTrue(listOf(null, "", "JBL Flip 5", "Mi Band_ABCD", "_ab12").none(::isRadioName))
    }

    private fun north(metres: Int) = FIX.copy(lat = FIX.lat + metres / 111_320.0)

    @Test
    fun `a test signal may be repeated once and carries no measurement`() {
        val packet = testSignal(77, NOW).packet!!
        assertEquals(listOf(77, -1, 1, false), packet.run { listOf(id, to, hop_limit, want_ack) })
        val data = packet.decoded!!
        assertEquals(PortNum.TELEMETRY_APP, data.portnum)
        assertEquals(false, data.want_response)
        assertEquals(Telemetry.Builder().time(NOW_S.toInt()).build(), Telemetry.ADAPTER.decode(data.payload))
    }

    @Test
    fun `test signals wait for movement, a new place and a minute`() {
        val active = ActiveMode(setOf(testPlaceOf(north(3_000).lat, FIX.lon)))
        assertEquals(false, active.wants(FIX, 0))
        assertEquals(false, active.wants(north(50), 1_000))
        assertEquals(false, active.wants(north(500).copy(accuracyM = 80f), 1_000))
        assertTrue(active.wants(north(500), 2_000))
        active.onSent(1, north(500), 2_000)
        assertEquals(false, active.wants(north(1_000), 61_000))
        assertTrue(active.wants(north(1_000), 62_000))
        // Tested before, in this recording or in another.
        active.onSent(2, north(1_000), 62_000)
        assertEquals(false, active.wants(north(500), 500_000))
        assertEquals(false, active.wants(north(3_000), 500_000))
    }

    @Test
    fun `test signals wait while the channel is busy, and longer on slow presets`() {
        val active = ActiveMode(emptySet())
        active.wants(FIX, 0)
        for (line in listOf("Packet RX: 6000ms", "Packet RX (noise?) : 5000ms", "Packet TX: 4000ms\n")) active.onLine(line, 1_000)
        active.onLine("Received text msg from=0x1, msg=Packet RX: 60000ms", 1_000)
        assertTrue(active.isBusy(2_000))
        assertEquals(false, active.wants(north(500), 2_000))
        assertTrue(active.wants(north(500), 62_000))
        active.onSent(1, north(500), 62_000)
        active.onLine("Packet TX: 2000ms", 63_000)
        assertEquals(false, active.wants(north(1_000), 200_000))
        assertTrue(active.wants(north(1_000), 262_000))
    }

    @Test
    fun `the repetition of a test signal proves that this radio was heard`() {
        val active = ActiveMode(emptySet())
        active.onSent(0x1a2b3c4d, FIX, 0)
        val line = "Lora RX (id=0x1a2b3c4d fr=0x11111111 to=0xffffffff, transport = 1, WantAck=0, HopLim=0 Ch=8 " +
            "encrypted len=33 rxSNR=-7.25 rxRSSI=-104 hopStart=1 relay=0x54)"
        val echo = receptionIn(line, NOW)!!
        assertTrue(active.isEcho(echo, OWN, 5_000))
        assertEquals(false, active.isEcho(echo, OWN, 31_000))
        assertEquals(false, active.isEcho(echo, OWN + 1, 5_000))
        assertEquals(false, active.isEcho(receptionIn(line.replace("3c4d", "3c4e"), NOW)!!, OWN, 5_000))
        assertEquals(listOf(true, false), List(2) { active.onEcho() })

        val lora = LoraSettings(11, "LONG_FAST")
        val placed = readingOfEcho(echo, lora, FIX, NOW) as Reading.Placed
        assertEquals(Signal(-104, -7.25f, 10.25f, hops = 1, heardBack = true), placed.sample.signal)
        val mqtt = receptionIn(line.replace(" hopStart", " via MQTT hopStart"), NOW)!!
        assertEquals(Reading.FromInternet, readingOfEcho(mqtt, lora, FIX, NOW))
    }

    @Test
    fun `a spot tells that this radio was heard there, whichever reading is the clearest`() {
        val grid = CoverageGrid()
        grid.add(FIX.lat, FIX.lon, 20f)
        assertTrue("\"heard\":false" in grid.toGeoJson())
        grid.add(FIX.lat, FIX.lon, 2f, heardBack = true)
        grid.add(FIX.lat, FIX.lon, 25f)
        assertTrue("\"quality\":\"STRONG\",\"heard\":true" in grid.toGeoJson())
        assertEquals(1, grid.size)
    }

    @Test
    fun `a private area is a circle on the ground`() {
        val area = PrivateArea(FIX.lat, FIX.lon, 500)
        assertTrue(area.has(FIX.lat, FIX.lon) && area.has(north(490).lat, FIX.lon))
        assertEquals(false, area.has(north(510).lat, FIX.lon))
        val outline = area.outline()
        assertEquals(outline.first(), outline.last())
        for ((lat, lon) in outline) assertEquals(500.0, distanceM(FIX.lat, FIX.lon, lat, lon), 1.0)
    }
}
