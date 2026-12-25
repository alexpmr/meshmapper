package com.pt2vhf.meshmapper

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pt2vhf.meshmapper.core.LoraSettings
import com.pt2vhf.meshmapper.core.PrivateArea
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class Radio(val address: String, val name: String?)

/** Something that stays off until the person turns it on. */
class Option(private val prefs: SharedPreferences, private val key: String) {
    private val _on = MutableStateFlow(prefs.getBoolean(key, false))
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun set(on: Boolean) {
        prefs.edit { putBoolean(key, on) }
        _on.value = on
    }
}

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _radio = MutableStateFlow(prefs.getString("radio", null)?.let { Radio(it, prefs.getString("radio_name", null)) })
    val radio: StateFlow<Radio?> = _radio.asStateFlow()

    private val _knownRadios = MutableStateFlow(
        // One per line: the address, a space, the name.
        prefs.getString("known_radios", null).orEmpty().lines().filter { it.isNotEmpty() }.map { line ->
            Radio(line.substringBefore(' '), line.substringAfter(' ', "").ifEmpty { null })
        },
    )

    /** The radios that have connected, the latest first. */
    val knownRadios: StateFlow<List<Radio>> = _knownRadios.asStateFlow()

    private val _share = MutableStateFlow(prefs.getBoolean("share", true))

    /** Whether readings go to the public map. Nothing is recorded before [accepted], so nothing is sent either. */
    val share: StateFlow<Boolean> = _share.asStateFlow()

    private val _accepted = MutableStateFlow(prefs.getBoolean("accepted", false))

    /** Whether the person has accepted what the app collects and what it changes on the radio. */
    val accepted: StateFlow<Boolean> = _accepted.asStateFlow()

    val darkMap = Option(prefs, "dark_map")

    /** Whether the map turns to the direction of travel, instead of keeping the north up. */
    val headingUp = Option(prefs, "heading_up")
    val screenOn = Option(prefs, "screen_on")
    val soundHeard = Option(prefs, "sound_heard")
    val soundLost = Option(prefs, "sound_lost")
    val colorBlind = Option(prefs, "color_blind")

    /** Whether the radio may transmit test signals. Turned on only after the person accepts what that does. */
    val active = Option(prefs, "active_mode")

    private val _privateAreas = MutableStateFlow(
        // One per line: the latitude, the longitude and the radius in metres.
        prefs.getString("private_areas", null).orEmpty().lines().filter { it.isNotEmpty() }.map { line ->
            val (lat, lon, radius) = line.split(' ')
            PrivateArea(lat.toDouble(), lon.toDouble(), radius.toInt())
        },
    )

    /** Where nothing is recorded. They never leave the phone. */
    val privateAreas: StateFlow<List<PrivateArea>> = _privateAreas.asStateFlow()

    fun setPrivateAreas(areas: List<PrivateArea>) {
        prefs.edit { putString("private_areas", areas.joinToString("\n") { "${it.lat} ${it.lon} ${it.radiusM}" }) }
        _privateAreas.value = areas
    }

    /** Random, and tied to nothing but this installation. */
    val installId: String
        get() = synchronized(this) {
            prefs.getString("install_id", null)
                ?: UUID.randomUUID().toString().also { prefs.edit { putString("install_id", it) } }
        }

    fun setRadio(radio: Radio?) {
        prefs.edit { putString("radio", radio?.address).putString("radio_name", radio?.name) }
        _radio.value = radio
    }

    fun accept() {
        prefs.edit { putBoolean("accepted", true) }
        _accepted.value = true
    }

    /** Null when the radio at [address] has not been set up to send its log. */
    fun logSetup(address: String): LogSetup? =
        // Versions before 0.5.0 did not keep the preset, so they have to read it once more.
        if (!prefs.contains("log_preset_$address")) null
        else LogSetup(
            prefs.getInt("log_node_$address", 0),
            LoraSettings(prefs.getInt("log_sf_$address", 0), prefs.getString("log_preset_$address", null)),
        )

    fun setLogSetup(address: String, setup: LogSetup?) = prefs.edit {
        if (setup == null) {
            remove("log_node_$address")
            remove("log_sf_$address")
            remove("log_preset_$address")
        } else {
            putInt("log_node_$address", setup.ownNode)
            putInt("log_sf_$address", setup.lora.spreadFactor)
            putString("log_preset_$address", setup.lora.preset)
        }
    }

    /** Drops the radio at [address], and what was read from it. */
    fun forgetRadio(address: String) {
        saveKnown(_knownRadios.value.filter { it.address != address })
        setLogSetup(address, null)
        if (radio.value?.address == address) setRadio(_knownRadios.value.firstOrNull())
    }

    /** Puts a radio that has just connected ahead of the others, and makes it the chosen one. */
    fun rememberRadio(radio: Radio) {
        saveKnown(listOf(radio) + _knownRadios.value.filter { it.address != radio.address })
        setRadio(radio)
    }

    private fun saveKnown(known: List<Radio>) {
        prefs.edit {
            putString("known_radios", known.joinToString("\n") { "${it.address} ${it.name.orEmpty().replace('\n', ' ')}" })
        }
        _knownRadios.value = known
    }

    /** The chosen radio, then the others that have worked. One chosen for the first time is tried alone. */
    fun radiosToTry(): List<Radio> {
        val chosen = radio.value ?: return knownRadios.value
        val known = knownRadios.value
        return if (known.any { it.address == chosen.address }) listOf(chosen) + known.filter { it.address != chosen.address }
        else listOf(chosen)
    }

    fun setShare(on: Boolean) {
        prefs.edit { putBoolean("share", on) }
        _share.value = on
    }
}
