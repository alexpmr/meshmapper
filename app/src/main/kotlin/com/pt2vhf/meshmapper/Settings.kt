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

    /** Null when the radio at [address] is not the one that was set up last. */
    fun logSetup(address: String): LogSetup? =
        if (prefs.getString("log_radio", null) != address) null
        else LogSetup(prefs.getInt("log_own_node", 0), prefs.getInt("log_spread_factor", 0))

    fun setLogSetup(address: String, setup: LogSetup?) = prefs.edit {
        putString("log_radio", address.takeIf { setup != null })
        putInt("log_own_node", setup?.ownNode ?: 0)
        putInt("log_spread_factor", setup?.spreadFactor ?: 0)
    }

    fun setShare(on: Boolean) {
        prefs.edit { putBoolean("share", on) }
        _share.value = on
    }
}
