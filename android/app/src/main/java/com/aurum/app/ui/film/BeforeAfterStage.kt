package com.aurum.app.ui.film

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.SampleGallery
import com.aurum.app.imaging.SamplePhoto
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.core.LookRecipe
import kotlinx.coroutines.launch

private const val REST = 0.4f

/**
 * The welcome picture: a plain photo that turns into film as a line of light
 * crosses it and slows to a stop. The line can then be dragged.
 */
@Composable
fun BeforeAfterStage(gallery: SampleGallery, sample: SamplePhoto, look: LookRecipe?, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    // How far across the untouched photo reaches, 0..1.
    val split = remember { Animatable(if (reduce) REST else 1f) }
    LaunchedEffect(Unit) { if (!reduce) split.animateTo(REST, tween(2600, delayMillis = 1300, easing = Curves.settle)) }
    val label = tr("Before and after")
    BoxWithConstraints(
        modifier
            // The picture dissolves into the page instead of ending at an edge.
            .drawWithContent {
                val canvas = drawContext.canvas
                canvas.saveLayer(size.toRect(), Paint())
                drawContent()
                drawRect(
                    Brush.verticalGradient(0f to Color.Transparent, 0.08f to Color.Black, 0.7f to Color.Black, 1f to Color.Transparent),
                    blendMode = BlendMode.DstIn,
                )
                canvas.restore()
            }
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(1f - split.value, 0f..1f)
                setProgress { value -> scope.launch { split.snapTo((1f - value).coerceIn(0f, 1f)) }; true }
            },
    ) {
        val width = constraints.maxWidth.toFloat()
        SampleFrame(gallery, sample, look, Modifier.fillMaxSize(), maxPixelSize = 1000)
        SampleFrame(
            gallery, sample, null,
            Modifier.fillMaxSize().drawWithContent { clipRect(right = size.width * split.value) { this@drawWithContent.drawContent() } },
            maxPixelSize = 1000,
        )
        Box(
            Modifier
                .graphicsLayer { translationX = width * split.value - 30.dp.toPx() }
                .width(60.dp)
                .fillMaxHeight()
                .pointerInput(width) {
                    val velocity = VelocityTracker()
                    detectHorizontalDragGestures(
                        onDragStart = { velocity.resetTracking() },
                        onDragEnd = {
                            // Let go with speed and the line glides on, then slows to a stop.
                            val landing = split.value + velocity.calculateVelocity().x / width * 0.18f
                            scope.launch { split.animateTo(landing.coerceIn(0.04f, 0.96f), tween(Curves.settleMillis, easing = Curves.settle)) }
                        },
                    ) { change, amount ->
                        change.consume()
                        val next = (split.value + amount / width).coerceIn(0.04f, 0.96f)
                        // The handle moves under the finger, so track where it is on the page.
                        velocity.addPosition(change.uptimeMillis, androidx.compose.ui.geometry.Offset(next * width, 0f))
                        scope.launch { split.snapTo(next) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(1.5.dp).fillMaxHeight().background(p.accent))
            Box(
                Modifier.size(40.dp).background(p.background.copy(alpha = 0.7f), CircleShape).border(1.dp, p.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(AurumIcons.compare, null, tint = p.accent, modifier = Modifier.size(18.dp)) }
        }
    }
}
