package com.aurum.app.ui.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.PrintCard
import com.aurum.app.ui.common.developingFilter
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.core.NormalizedRect
import kotlinx.coroutines.launch

/** The finished photo as a print: it slides out of a slot, slows to a stop and develops. */
@Composable
fun FreshPrint(picture: ImageBitmap, modifier: Modifier = Modifier, window: NormalizedRect? = null) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val slide = remember { Animatable(if (reduce) 1f else 0f) }
    val develop = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        launch { slide.animateTo(1f, tween(Curves.coastMillis, easing = Curves.coast)) }
        develop.animateTo(1f, tween(1900, delayMillis = 350, easing = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)))
    }
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.TopCenter) {
        PrintCard(
            picture,
            Modifier
                .padding(top = 6.dp)
                .graphicsLayer { translationY = -(size.height + 6.dp.toPx()) * (1f - slide.value) },
            maxWidth = maxWidth, maxHeight = maxHeight - 6.dp, border = 7.dp,
            colorFilter = developingFilter(develop.value), window = window,
        )
        Box(Modifier.width(220.dp).height(2.dp).background(p.accent.copy(alpha = 0.6f), CircleShape))
    }
}
