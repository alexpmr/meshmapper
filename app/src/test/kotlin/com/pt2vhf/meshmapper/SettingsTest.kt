package com.pt2vhf.meshmapper

import androidx.test.core.app.ApplicationProvider
import com.pt2vhf.meshmapper.core.LoraSettings
import com.pt2vhf.meshmapper.core.PrivateArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = TestApp::class, sdk = [35])
class SettingsTest {
    private val app = ApplicationProvider.getApplicationContext<TestApp>()
    private val settings = Settings(app)
    private val car = Radio("AA:00:00:00:00:01", "Carro PT2")
    private val home = Radio("AA:00:00:00:00:02", null)

    @Test
    fun `radios that worked are tried from the latest to the oldest`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        assertEquals(listOf(home, car), settings.radiosToTry())

        val reopened = Settings(app)
        assertEquals(listOf(home, car), reopened.radiosToTry())
        reopened.rememberRadio(car)
        assertEquals(listOf(car, home), reopened.radiosToTry())
    }

    @Test
    fun `a chosen radio comes first, and alone while it is new`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        settings.setRadio(car)
        assertEquals(listOf(car, home), settings.radiosToTry())

        val new = Radio("AA:00:00:00:00:03", "Novo")
        settings.setRadio(new)
        assertEquals(listOf(new), settings.radiosToTry())
    }

    @Test
    fun `a forgotten radio is not tried again`() {
        settings.rememberRadio(car)
        settings.rememberRadio(home)
        settings.setLogSetup(home.address, LogSetup(2, LoraSettings(11, "LONG_FAST")))
        settings.forgetRadio(home.address)
        assertEquals(car, settings.radio.value)
        assertNull(settings.logSetup(home.address))
        assertEquals(listOf(car), Settings(app).radiosToTry())

        settings.forgetRadio(car.address)
        assertNull(Settings(app).radio.value)
        assertEquals(emptyList<Radio>(), Settings(app).radiosToTry())
    }

    @Test
    fun `each radio keeps its own log setup`() {
        settings.setLogSetup(car.address, LogSetup(1, LoraSettings(9, "MEDIUM_FAST")))
        settings.setLogSetup(home.address, LogSetup(2, LoraSettings(11, "LONG_FAST")))
        settings.setLogSetup(home.address, null)
        assertEquals(LogSetup(1, LoraSettings(9, "MEDIUM_FAST")), settings.logSetup(car.address))
        assertNull(settings.logSetup(home.address))
    }

    @Test
    fun `private areas stay until removed`() {
        val areas = listOf(PrivateArea(-15.79, -47.88, 500), PrivateArea(1e-5, 0.0, 200))
        settings.setPrivateAreas(areas)
        assertEquals(areas, Settings(app).privateAreas.value)
        settings.setPrivateAreas(emptyList())
        assertEquals(emptyList<PrivateArea>(), Settings(app).privateAreas.value)
    }

    @Test
    fun `the options are off until turned on, and stay as they were left`() {
        assertEquals(false, settings.darkMap.on.value)
        settings.darkMap.set(true)
        assertEquals(listOf(true, false, false, false, false), Settings(app).run { listOf(darkMap, active, screenOn, soundHeard, soundLost).map { it.on.value } })
    }
}
