package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset

private const val DEFAULT_SPREAD_FACTOR = 11

/** The spreading factor in use. Presets this build does not know count as the default, LONG_FAST. */
fun LoRaConfig?.spreadFactor(): Int = when {
    this == null -> DEFAULT_SPREAD_FACTOR
    !use_preset -> spread_factor.takeIf { it in 5..12 } ?: DEFAULT_SPREAD_FACTOR
    else -> when (modem_preset) {
        ModemPreset.LONG_SLOW, ModemPreset.VERY_LONG_SLOW -> 12
        ModemPreset.MEDIUM_SLOW -> 10
        ModemPreset.MEDIUM_FAST -> 9
        ModemPreset.SHORT_SLOW -> 8
        ModemPreset.SHORT_FAST, ModemPreset.SHORT_TURBO -> 7
        else -> DEFAULT_SPREAD_FACTOR
    }
}

/** Lowest SNR a LoRa receiver decodes: -7.5 dB at SF7, 2.5 dB lower for each step up (Semtech SX126x datasheet). */
internal fun snrLimit(spreadFactor: Int): Float = -7.5f - 2.5f * (spreadFactor - 7)
