package com.pt2vhf.meshmapper

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp

private const val DURATION_MS = 5_000L
private const val ART_WIDTH = 941f
private const val ART_HEIGHT = 1672f

/** The opening screen, in the style of PT2VHF SDR Tool. It covers what is under it, which can already be working. */
@Composable
fun Splash(onEnd: () -> Unit) {
    var elapsed by rememberSaveable { mutableLongStateOf(0) }
    LaunchedEffect(Unit) {
        // Frames stop while the app is off screen, so only the time it was seen counts.
        var last = withFrameMillis { it }
        while (elapsed < DURATION_MS) {
            withFrameMillis {
                elapsed += (it - last).coerceAtMost(100)
                last = it
            }
        }
        onEnd()
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(colorResource(R.color.launch_background)).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        },
    ) {
        // On a wide screen the blank top of the picture is left out, so that the rest is larger.
        val wide = maxWidth > maxHeight
        val height = min(maxWidth * (ART_HEIGHT / ART_WIDTH), maxHeight / if (wide) 0.8f else 1f)
        val top = maxHeight / 2 - height * if (wide) 0.58f else 0.5f
        Image(
            painterResource(R.drawable.splash_art),
            contentDescription = stringResource(R.string.app_name),
            Modifier.fillMaxSize().offset(y = top).wrapContentSize(Alignment.TopCenter, unbounded = true)
                .size(height * (ART_WIDTH / ART_HEIGHT), height),
        )
        Column(
            Modifier.align(Alignment.TopCenter).offset(y = top + height * 0.923f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.width(126.dp).height(4.dp).clip(CircleShape).background(Color(0xFF233E63)).drawBehind {
                    drawRect(Color(0xFF05C9F7), size = Size(size.width * elapsed / DURATION_MS, size.height))
                },
            ) {}
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val color = Color(0xFFB4C7E5)
                Text("v${BuildConfig.VERSION_NAME}", Modifier.alignByBaseline(), color, fontSize = 13.sp)
                Text("(${BuildConfig.BUILT_ON})", Modifier.alignByBaseline(), color, fontSize = 10.sp)
            }
        }
    }
}
