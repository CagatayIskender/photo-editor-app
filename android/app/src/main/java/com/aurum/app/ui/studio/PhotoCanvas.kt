package com.aurum.app.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.aurum.app.imaging.OverlayPainter
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.motion
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.ColourTool
import com.aurum.core.NormalizedPoint
import com.aurum.core.Overlay
import com.aurum.core.OverlayContent
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The photo in the Studio: framed by [CropStage] while the crop tool is out, otherwise [PhotoViewer]. */
@Composable
fun PhotoCanvas(session: StudioSession, modifier: Modifier) {
    val p = LocalPalette.current
    val comparison = rememberComparison(session)
    // The frame is drawn over the whole photo, so there is nothing to lay beside it.
    LaunchedEffect(session.tool) { if (session.tool == StudioTool.crop) comparison.close() }
    Box(modifier, contentAlignment = Alignment.Center) {
        when {
            session.loadFailed -> Text(tr("This photo couldn't be opened."), style = AurumType.body, color = p.textTertiary)
            session.preview == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                CircularProgressIndicator(color = p.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                Text(tr("Opening your photo…"), style = AurumType.caption, color = p.textTertiary)
            }
            else -> Crossfade(session.tool == StudioTool.crop && session.graded != null, animationSpec = motion(260), label = "cropStage") { cropping ->
                if (cropping) CropStage(session, Modifier.fillMaxSize()) else PhotoViewer(session, comparison)
            }
        }
        if (comparison.isHeld && session.preview != null) {
            Text(
                tr("ORIGINAL"), style = AurumType.label, color = p.textPrimary,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = Spacing.s)
                    .clip(CircleShape).background(p.background.copy(alpha = 0.6f)).padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/**
 * The photo with its overlays. Two fingers zoom, a double tap goes to the
 * photo's actual size and back, and one finger moves a zoomed photo or, on
 * the whole photo, swipes to the next look while the Looks tool is open. Drag, pinch and rotate on an
 * overlay move the overlay instead.
 */
@Composable
private fun PhotoViewer(session: StudioSession, comparison: Comparison) {
    val comparing = comparison.isHeld
    val p = LocalPalette.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val zoom = remember(session) { PhotoZoom(scope) }
    val reduce = LocalReduceMotion.current
    SideEffect { zoom.reduceMotion = reduce }
    val eraser = remember(session) { Eraser() }
    val isErasing = session.isErasing && !comparing
    LaunchedEffect(session, zoom) { snapshotFlow { zoom.isZoomed }.collect(session::setZoomed) }
    DisposableEffect(session) { onDispose { session.setZoomed(false) } }

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val image = (if (comparing) session.original else session.detail) ?: session.preview ?: return@BoxWithConstraints
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val margin = with(density) { Spacing.xs.toPx() }
        val ratio = session.previewRatio
        val width = min(viewport.width - margin * 2, viewport.height * ratio)
        val photo = Size(width, width / ratio)
        val pixels = session.document.crop.outputSize(session.document.source.pixelSize)
        zoom.layout(viewport, photo, pixels.width / photo.width)
        val fitted = with(density) { Modifier.size(photo.width.toDp(), photo.height.toDp()) }

        val look = session.document.lookApplications.lastOrNull()?.let { session.catalog.look(it.lookID) }
        val name = if (look != null) tr("Your photo, with the %@ look", look.name) else tr("Your photo")
        val swipeHint = tr("Swipe left or right on the photo to change the look")
        // Only where looks are being chosen: elsewhere a sideways stroke is a slip, and must not change the photo.
        val changesLook = session.tool == StudioTool.looks
        val eraseHint = tr("Your photo. Drag to brush over what should be removed.")
        val wordsHint = tr("Your words")
        val nextLook = tr("Next look")
        val previousLook = tr("Previous look")
        val closer = tr("Actual size")
        val whole = tr("Fit to screen")

        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = if (isErasing) eraseHint else if (changesLook) "$name. $swipeHint" else name
                    customActions = buildList {
                        if (changesLook) {
                            add(CustomAccessibilityAction(nextLook) { session.cycleLook(1); true })
                            add(CustomAccessibilityAction(previousLook) { session.cycleLook(-1); true })
                        }
                        add(CustomAccessibilityAction(if (zoom.isZoomed) whole else closer) { zoom.toggle(); true })
                    }
                }
                .pointerInput(session, zoom, isErasing, wordsHint) { if (isErasing) eraserGestures(session, zoom, eraser) else photoGestures(session, zoom, wordsHint) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                fitted.graphicsLayer {
                    scaleX = zoom.scale
                    scaleY = zoom.scale
                    translationX = zoom.offset.x
                    translationY = zoom.offset.y
                },
            ) {
                Image(image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                if (!comparing) {
                    LookChangeLayer(session, look, Modifier.fillMaxSize())
                    OverlayLayer(session, zoom, wordsHint, Modifier.fillMaxSize())
                    EraserStrokes(session, eraser, Modifier.fillMaxSize())
                    val original = session.original
                    if (comparison.isDivided && original != null) {
                        Image(
                            original, contentDescription = null, contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize().drawWithContent {
                                val view = zoom.visible
                                clipRect(right = size.width * (view.left + view.width * comparison.split)) { this@drawWithContent.drawContent() }
                            },
                        )
                    }
                    PickedColour(session, zoom, Modifier.fillMaxSize())
                }
            }
            CurveStage(session, isShown = session.openColourTool == ColourTool.curve && !comparing)
        }

        if (comparison.isDivided && !comparing) {
            CompareDivider(comparison) {
                val v = zoom.visible
                val w = photo.width * zoom.scale
                val h = photo.height * zoom.scale
                val left = (viewport.width - w) / 2 + zoom.offset.x
                val top = (viewport.height - h) / 2 + zoom.offset.y
                Rect(left + w * v.left, top + h * v.top, left + w * v.right, top + h * v.bottom)
            }
        }
        // On the photo's own corner, unless that is out of view.
        val inset = with(density) { ((viewport.width - photo.width) / 2).toDp() }
        val below = with(density) { ((viewport.height - photo.height) / 2).toDp() }
        CompareButton(
            comparison,
            Modifier.align(Alignment.BottomEnd).padding(end = if (zoom.isZoomed) 4.dp else inset + 4.dp, bottom = if (zoom.isZoomed) 4.dp else below + 4.dp),
        )

        AnimatedVisibility(zoom.isZoomed, Modifier.align(Alignment.TopEnd), enter = fadeIn(motion(200)), exit = fadeOut(motion(300))) {
            ZoomMap(session.preview ?: image, ratio, zoom, Modifier.padding(Spacing.s))
        }
        AnimatedVisibility(zoom.isZoomed, Modifier.align(Alignment.BottomCenter), enter = fadeIn(motion(200)), exit = fadeOut(motion(300))) {
            Text(
                "%.1f×".format(zoom.scale), style = AurumType.headline, color = p.textPrimary,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .padding(bottom = Spacing.s)
                    .clip(CircleShape)
                    .background(p.background.copy(alpha = 0.72f))
                    .clickable(onClickLabel = whole, role = Role.Button) { zoom.fit() }
                    .padding(horizontal = Spacing.s, vertical = Spacing.xs),
            )
        }
        if (session.openColourTool == ColourTool.mix) PickHint(session, Modifier.align(Alignment.BottomCenter))
        else if (isErasing) EraserSize(session) else if (!comparing) ZoomHint(session, zoom, Modifier.align(Alignment.TopCenter))
    }
}

/** Says once, on the first photo ever edited, that the photo can be looked at closely. */
@Composable
private fun ZoomHint(session: StudioSession, zoom: PhotoZoom, modifier: Modifier) {
    val p = LocalPalette.current
    val prefs = session.container.prefs
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(session) {
        if (prefs.hasSeenZoomHint) return@LaunchedEffect
        // After the look's name has come and gone.
        delay(2400)
        shown = !zoom.isZoomed
        prefs.hasSeenZoomHint = true
        delay(4200)
        shown = false
    }
    AnimatedVisibility(shown && !zoom.isZoomed, modifier, enter = fadeIn(motion(500)), exit = fadeOut(motion(500))) {
        Text(
            tr("Double-tap for actual size, pinch to zoom"), style = AurumType.caption, color = p.textPrimary, textAlign = TextAlign.Center,
            // At the top: a look says its name at the bottom, beside the compare button.
            modifier = Modifier.padding(horizontal = Spacing.m).padding(top = Spacing.s).clip(CircleShape)
                .background(p.background.copy(alpha = 0.72f)).padding(horizontal = Spacing.s, vertical = Spacing.xs),
        )
    }
}

/** The whole photo, small, with the part in view left bright. */
@Composable
private fun ZoomMap(image: ImageBitmap, ratio: Float, zoom: PhotoZoom, modifier: Modifier) {
    val p = LocalPalette.current
    val longest = 76f
    val size = if (ratio >= 1) Modifier.size(longest.dp, (longest / ratio).dp) else Modifier.size((longest * ratio).dp, longest.dp)
    Canvas(modifier.then(size).border(1.dp, p.textPrimary.copy(alpha = 0.8f)).padding(1.dp).clearAndSetSemantics {}) {
        val whole = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt())
        drawImage(image, dstSize = whole)
        drawRect(p.background.copy(alpha = 0.6f))
        val v = zoom.visible
        val left = v.left * this.size.width
        val top = v.top * this.size.height
        val right = v.right * this.size.width
        val bottom = v.bottom * this.size.height
        clipRect(left, top, right, bottom) { drawImage(image, dstSize = whole) }
        drawRect(p.accent, Offset(left, top), Size(right - left, bottom - top), style = Stroke(1.dp.toPx()))
    }
}

/** A text without words as it shows on the photo: [hint], faintly, where the words will be. */
private fun Overlay.orHint(hint: String): Overlay {
    val text = (content as? OverlayContent.Text)?.text
    if (text == null || !isBlank) return this
    return copy(content = OverlayContent.Text(text.copy(text = hint)), opacity = opacity * 0.55)
}

/** Text and stickers over the photo, and the outline of the selected one. */
@Composable
private fun OverlayLayer(session: StudioSession, zoom: PhotoZoom, wordsHint: String, modifier: Modifier) {
    val accent = LocalPalette.current.accent
    Canvas(modifier) {
        val overlays = session.overlays.map { if (it.id == session.pendingText?.id) it.orHint(wordsHint) else it }
        drawIntoCanvas { session.painter.draw(it.nativeCanvas, overlays, size.width, size.height, null) }
        val selected = overlays.firstOrNull { it.id == session.selectedOverlayID && !it.isHidden } ?: return@Canvas
        val s = selected.scale.toFloat() * size.width / OverlayPainter.REFERENCE_WIDTH
        val b = session.painter.bounds(selected)
        // The outline keeps its weight on screen however close the photo is.
        val near = 1 / zoom.scale
        val gap = 8 * near
        translate((selected.center.x * size.width).toFloat(), (selected.center.y * size.height).toFloat()) {
            rotate(selected.rotationDegrees.toFloat(), pivot = Offset.Zero) {
                drawRect(
                    color = accent,
                    topLeft = Offset(b.left * s - gap, b.top * s - gap),
                    size = Size(b.width() * s + gap * 2, b.height() * s + gap * 2),
                    style = Stroke(1.5.dp.toPx() * near, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * near, 8f * near))),
                )
            }
        }
    }
}

/** True when ([x], [y]) in photo pixels falls on [overlay]. */
private fun hits(session: StudioSession, overlay: Overlay, x: Float, y: Float, w: Float, h: Float, slop: Float): Boolean {
    val unit = w / OverlayPainter.REFERENCE_WIDTH
    val s = (overlay.scale.toFloat() * unit).coerceAtLeast(1e-3f)
    val dx = x - (overlay.center.x * w).toFloat()
    val dy = y - (overlay.center.y * h).toFloat()
    val r = Math.toRadians(-overlay.rotationDegrees)
    val lx = ((dx * cos(r) - dy * sin(r)) / s).toFloat()
    val ly = ((dx * sin(r) + dy * cos(r)) / s).toFloat()
    val b = session.painter.bounds(overlay)
    val pad = slop / s
    return lx >= b.left - pad && lx <= b.right + pad && ly >= b.top - pad && ly <= b.bottom + pad
}

private suspend fun PointerInputScope.photoGestures(session: StudioSession, zoom: PhotoZoom, wordsHint: String) {
    var lastTapMillis = 0L
    var lastTap = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // A point of the curve is in hand.
        if (down.isConsumed) return@awaitEachGesture
        zoom.hold()
        val photo = zoom.photoSize
        val at = zoom.onPhoto(down.position)
        val target = session.overlays.lastOrNull {
            !it.isHidden && hits(session, it.orHint(wordsHint), at.x, at.y, photo.width, photo.height, 12.dp.toPx() / zoom.scale)
        }
        if (target != null) {
            session.selectedOverlayID = target.id
            session.tool = if (target.content is OverlayContent.Text) StudioTool.text else StudioTool.stickers
        }
        val velocity = VelocityTracker()
        var movedOverlay = false
        var moved = Offset.Zero
        var isDragging = false
        var pinched = false
        var lifted = down.uptimeMillis
        while (true) {
            val event = awaitPointerEvent()
            lifted = event.changes.maxOf { it.uptimeMillis }
            val fingers = event.changes.count { it.pressed }
            if (fingers == 0) break
            val pan = event.calculatePan()
            val factor = event.calculateZoom()
            moved += pan
            if (target != null) {
                val rotation = event.calculateRotation()
                if (pan == Offset.Zero && factor == 1f && rotation == 0f) continue
                val current = session.overlays.firstOrNull { it.id == target.id } ?: break
                if (!movedOverlay) {
                    session.begin()
                    movedOverlay = true
                }
                session.updateOverlay(
                    current.copy(
                        center = NormalizedPoint(
                            (current.center.x + pan.x / (photo.width * zoom.scale)).coerceIn(0.0, 1.0),
                            (current.center.y + pan.y / (photo.height * zoom.scale)).coerceIn(0.0, 1.0),
                        ),
                        scale = (current.scale * factor).coerceIn(0.1, 12.0),
                        rotationDegrees = current.rotationDegrees + rotation,
                    ),
                    live = true,
                )
                event.changes.forEach { it.consume() }
                continue
            }
            if (fingers > 1) {
                if (!pinched) velocity.resetTracking()
                pinched = true
                zoom.pinch(factor, event.calculateCentroid(useCurrent = false), pan)
                event.changes.forEach { it.consume() }
            } else if (zoom.isZoomed) {
                if (!isDragging && !pinched && moved.getDistance() < viewConfiguration.touchSlop) continue
                isDragging = true
                event.changes.firstOrNull { it.pressed }?.let { velocity.addPosition(it.uptimeMillis, it.position) }
                zoom.pan(pan)
                event.changes.forEach { it.consume() }
            }
        }
        val isTap = !pinched && !isDragging && moved.getDistance() < viewConfiguration.touchSlop &&
            lifted - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
        when {
            movedOverlay -> session.end()
            target != null -> Unit
            isTap -> {
                val isSecond = down.uptimeMillis - lastTapMillis < viewConfiguration.doubleTapTimeoutMillis &&
                    (down.position - lastTap).getDistance() < 48.dp.toPx()
                if (isSecond) zoom.toggle(down.position) else session.selectedOverlayID = null
                if (!isSecond && session.openColourTool == ColourTool.mix && at.x in 0f..photo.width && at.y in 0f..photo.height) {
                    session.pickColour(NormalizedPoint((at.x / photo.width).toDouble(), (at.y / photo.height).toDouble()))
                }
                lastTapMillis = if (isSecond) 0L else lifted
                lastTap = down.position
                return@awaitEachGesture
            }
            !pinched && !zoom.isZoomed && session.tool == StudioTool.looks && abs(moved.x) > max(64.dp.toPx(), abs(moved.y)) -> session.cycleLook(if (moved.x < 0) 1 else -1)
            else -> zoom.release(velocity.calculateVelocity().let { Offset(it.x, it.y) })
        }
        lastTapMillis = 0L
    }
}
