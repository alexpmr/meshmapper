package com.pt2vhf.meshmapper

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class Radio(val address: String, val name: String?)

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

    private val _share = MutableStateFlow(if (prefs.contains("share")) prefs.getBoolean("share", false) else null)

    /** Whether readings go to the public map; null until the person has answered. */
    val share: StateFlow<Boolean?> = _share.asStateFlow()

    private val _besideOfficialApp = MutableStateFlow(if (prefs.contains("beside")) prefs.getBoolean("beside", false) else null)

    /** Whether to listen in a way that leaves the radio usable by the official app; null until the person has answered. */
    val besideOfficialApp: StateFlow<Boolean?> = _besideOfficialApp.asStateFlow()

    /** Random, and tied to nothing but this installation. */
    val installId: String
        get() = synchronized(this) {
            prefs.getString("install_id", null)
                ?: UUID.randomUUID().toString().also { prefs.edit { putString("install_id", it) } }
        }

    fun setRadio(radio: Radio) {
        prefs.edit { putString("radio", radio.address).putString("radio_name", radio.name) }
        _radio.value = radio
    }

    fun setBesideOfficialApp(on: Boolean) {
        prefs.edit { putBoolean("beside", on) }
        _besideOfficialApp.value = on
    }

    /** Null when the radio at [address] has not been set up to send its log. */
    fun logSetup(address: String): LogSetup? =
        if (!prefs.contains("log_node_$address")) null
        else LogSetup(prefs.getInt("log_node_$address", 0), prefs.getInt("log_sf_$address", 0))

    fun setLogSetup(address: String, setup: LogSetup?) = prefs.edit {
        if (setup == null) {
            remove("log_node_$address")
            remove("log_sf_$address")
        } else {
            putInt("log_node_$address", setup.ownNode)
            putInt("log_sf_$address", setup.spreadFactor)
        }
    }

    /** Puts a radio that has just connected ahead of the others, and makes it the chosen one. */
    fun rememberRadio(radio: Radio) {
        val known = listOf(radio) + _knownRadios.value.filter { it.address != radio.address }
        prefs.edit {
            putString("known_radios", known.joinToString("\n") { "${it.address} ${it.name.orEmpty().replace('\n', ' ')}" })
        }
        _knownRadios.value = known
        setRadio(radio)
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
