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

    fun setShare(on: Boolean) {
        prefs.edit { putBoolean("share", on) }
        _share.value = on
    }
}
