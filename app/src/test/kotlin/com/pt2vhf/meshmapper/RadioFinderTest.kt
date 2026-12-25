package com.pt2vhf.meshmapper

import org.junit.Assert.assertEquals
import org.junit.Test

class RadioFinderTest {
    @Test
    fun `radios at hand come before the ones only remembered`() {
        fun radio(address: String, name: String?, link: Link) = FoundRadio(Radio(address, name), link)
        val paired = (1..6).map { radio("00:00:00:00:00:0$it", "Velho${it}_0000", Link.PAIRED) }
        val inUse = radio("99:00:00:00:00:00", "Uso_0000", Link.IN_USE)
        val nearby = radio("FF:00:00:00:00:00", "VHF2_ab12", Link.NEARBY)
        val nameless = radio("AA:00:00:00:00:00", null, Link.NEARBY)
        val cable = radio("usb:10c4:ea60", "CP2102", Link.CABLE)
        assertEquals(listOf(cable, nearby, nameless, inUse) + paired, (paired + inUse + nameless + nearby + cable).inOrder())
    }
}
