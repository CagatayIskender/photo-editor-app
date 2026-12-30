package com.aurum.app.ui.shell

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.aurum.app.container
import com.aurum.app.data.PrintSummary
import com.aurum.app.imaging.MonthlySheetPainter
import com.aurum.app.l10n.tr
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.Curves
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.LocalReduceMotion
import com.aurum.app.ui.theme.Spacing
import com.aurum.core.MonthlySheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "Aralık", or "Aralık 2025" when it is not this year. */
@Composable
fun monthName(month: YearMonth): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(month, locale) { monthName(month, locale) }
}

fun monthName(month: YearMonth, locale: Locale, today: LocalDate = LocalDate.now()): String =
    month.format(DateTimeFormatter.ofPattern(if (month.year == today.year) "LLLL" else "LLLL yyyy", locale))
        .replaceFirstChar { it.titlecase(locale) }

@Composable
fun printCount(count: Int): String = if (count == 1) tr("1 print") else tr("%lld prints", count)

/** "14 baskı, en çok Night Bus." */
@Composable
fun sheetLine(sheet: MonthlySheet): String {
    val look = sheet.topLookID?.let { LocalContext.current.container.catalog.look(it)?.name }
    return if (look != null) tr("%lld prints, mostly %@.", sheet.count, look) else printCount(sheet.count) + "."
}

/** The month's print as it will be shared. With [animated], its frames develop one after another. */
@Composable
fun MonthlySheetPicture(sheet: MonthlySheet, prints: List<PrintSummary>, modifier: Modifier = Modifier, animated: Boolean = false) {
    val context = LocalContext.current
    val painter = remember { MonthlySheetPainter(context, context.container.brand.appName) }
    val text = MonthlySheetPainter.Text(monthName(sheet.month), sheetLine(sheet))
    val develops = animated && !LocalReduceMotion.current
    val pictures by produceState<List<Bitmap?>?>(null, sheet) { value = framePictures(sheet, prints, if (animated) 560 else 160) }
    val time = remember(sheet) { Animatable(if (develops) 0f else 1f) }
    val ready = pictures != null
    LaunchedEffect(ready, sheet) {
        if (!ready || !develops) return@LaunchedEffect
        delay(350)
        time.animateTo(1f, tween(1100 + 160 * sheet.frames.size, easing = Curves.glide))
    }
    val label = "${text.title}, ${text.line}"
    Canvas(modifier.aspectRatio(1000f / painter.height(sheet, 1000f)).semantics { contentDescription = label }) {
        val now = time.value
        val last = (sheet.frames.size - 1).coerceAtLeast(1)
        drawIntoCanvas { canvas ->
            painter.draw(canvas.nativeCanvas, sheet, text, pictures.orEmpty(), size.width) { i ->
                // Each frame takes half the time; later ones start later.
                (now * 2f - i.toFloat() / last).coerceIn(0f, 1f)
            }
        }
    }
}

private suspend fun framePictures(sheet: MonthlySheet, prints: List<PrintSummary>, pixels: Int): List<Bitmap?> = withContext(Dispatchers.IO) {
    val files = prints.associate { it.record.id to it.thumbnail }
    sheet.frames.map { frame -> files[frame.id]?.let { StoredPictures.read(it, pixels, frame.window) } }
}

/** One month's print on its own page, with a single button that shares it. */
@Composable
fun MonthlySheetScreen(sheet: MonthlySheet, prints: List<PrintSummary>, onClose: () -> Unit) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reduce = LocalReduceMotion.current
    val text = MonthlySheetPainter.Text(monthName(sheet.month), sheetLine(sheet))
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val arrival = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) { arrival.animateTo(1f, tween(Curves.coastMillis, easing = Curves.coast)) }

    Box(Modifier.fillMaxSize().background(tableTop).safeDrawingPadding()) {
        Column(
            Modifier.align(Alignment.Center).fillMaxWidth().padding(top = 56.dp, bottom = Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // A sheet taller than the screen scrolls; the button below it stays in reach.
            Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                MonthlySheetPicture(
                    sheet, prints,
                    Modifier.fillMaxWidth().padding(bottom = 12.dp).graphicsLayer {
                        translationY = 120.dp.toPx() * (1f - arrival.value)
                        rotationZ = -2.5f * (1f - arrival.value)
                        alpha = (arrival.value * 3f).coerceAtMost(1f)
                        shadowElevation = 18.dp.toPx()
                    },
                    animated = true,
                )
            }
            val title = tr("Share the print")
            GoldButton(title, modifier = Modifier.padding(horizontal = 20.dp).padding(top = Spacing.m), busy = busy, onClick = {
                busy = true
                failed = false
                scope.launch {
                    try {
                        val uri = writeSheet(context, sheet, prints, text)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "image/jpeg"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, title))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed = true
                    } finally {
                        busy = false
                    }
                }
            })
            if (failed) Text(tr("The export didn't finish. Please try again."), style = AurumType.body, color = p.textSecondary, modifier = Modifier.padding(horizontal = 20.dp).padding(top = Spacing.s))
        }
        IconAction(AurumIcons.close, tr("Close"), onClose, Modifier.align(Alignment.TopStart).padding(Spacing.xs))
    }
}

/** The warm dark the print lies on. */
private val tableTop = Color(0xFF1A1712)

private suspend fun writeSheet(context: Context, sheet: MonthlySheet, prints: List<PrintSummary>, text: MonthlySheetPainter.Text): Uri {
    val pictures = framePictures(sheet, prints, 720)
    val file = withContext(Dispatchers.Default) {
        val picture = MonthlySheetPainter(context, context.container.brand.appName).render(sheet, text, pictures)
        val folder = File(context.cacheDir, "MonthlyPrint").apply { mkdirs() }
        File(folder, "AURUM_${sheet.month}.jpg").also { out ->
            out.outputStream().use { check(picture.compress(Bitmap.CompressFormat.JPEG, 93, it)) }
        }
    }
    return FileProvider.getUriForFile(context, context.packageName + ".files", file)
}
