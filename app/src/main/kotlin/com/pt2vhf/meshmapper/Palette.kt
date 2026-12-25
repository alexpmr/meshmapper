package com.pt2vhf.meshmapper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.pt2vhf.meshmapper.core.Quality

/** The colours of the signal levels. Those of [COLOR_BLIND] stay apart in every common kind of colour blindness. */
enum class Palette(private val strong: Color, private val fair: Color, private val weak: Color) {
    USUAL(Color(0xFF15803D), Color(0xFFF59E0B), Color(0xFFDC2626)),
    COLOR_BLIND(Color(0xFF2563EB), Color(0xFFD99A00), Color(0xFFA21A5B)),
    ;

    fun of(quality: Quality) = when (quality) {
        Quality.STRONG -> strong
        Quality.FAIR -> fair
        Quality.WEAK -> weak
        Quality.SILENT -> Color(0xFF64748B)
    }
}

val LocalPalette = staticCompositionLocalOf { Palette.USUAL }

val Quality.color: Color
    @Composable get() = LocalPalette.current.of(this)
