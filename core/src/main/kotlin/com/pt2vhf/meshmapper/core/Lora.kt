package com.pt2vhf.meshmapper.core

import org.meshtastic.proto.Config.LoRaConfig
import org.meshtastic.proto.Config.LoRaConfig.ModemPreset

private const val DEFAULT_SPREAD_FACTOR = 11

const val CUSTOM_PRESET = "CUSTOM"

/** The part of the radio's LoRa settings that decides which nodes hear each other and how weak a signal it decodes. */
data class LoraSettings(val spreadFactor: Int, val preset: String?)

fun LoRaConfig?.settings(): LoraSettings = when {
    this == null -> LoraSettings(DEFAULT_SPREAD_FACTOR, null)
    use_preset -> modem_preset.settings()
    else -> LoraSettings(spread_factor.takeIf { it in 5..12 } ?: DEFAULT_SPREAD_FACTOR, CUSTOM_PRESET)
}

/** Spreading factors from the firmware's modemPresetToParams(). */
internal fun ModemPreset.settings() = LoraSettings(
    spreadFactor = when (this) {
        ModemPreset.LONG_SLOW, ModemPreset.VERY_LONG_SLOW -> 12
        ModemPreset.MEDIUM_SLOW, ModemPreset.LITE_SLOW -> 10
        ModemPreset.MEDIUM_FAST, ModemPreset.MEDIUM_TURBO, ModemPreset.LITE_FAST -> 9
        ModemPreset.SHORT_SLOW, ModemPreset.NARROW_SLOW, ModemPreset.TINY_SLOW -> 8
        ModemPreset.SHORT_FAST, ModemPreset.SHORT_TURBO, ModemPreset.NARROW_FAST, ModemPreset.TINY_FAST -> 7
        else -> DEFAULT_SPREAD_FACTOR
    },
    preset = name,
)

/** Lowest SNR a LoRa receiver decodes: -7.5 dB at SF7, 2.5 dB lower for each step up (Semtech SX126x datasheet). */
internal fun snrLimit(spreadFactor: Int): Float = -7.5f - 2.5f * (spreadFactor - 7)
