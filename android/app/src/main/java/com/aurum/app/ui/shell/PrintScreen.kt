package com.aurum.app.ui.shell

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.aurum.app.data.PrintSummary
import com.aurum.app.l10n.tr
import com.aurum.app.ui.AppViewModel
import com.aurum.app.ui.common.AurumIcons
import com.aurum.app.ui.common.GoldButton
import com.aurum.app.ui.common.IconAction
import com.aurum.app.ui.common.OutlineButton
import com.aurum.app.ui.common.TextAction
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.common.pressClickable
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import com.aurum.app.ui.video.VideoIcons
import com.aurum.core.PrintRecord
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

/** A finished print up close: share it, take the edit up again, or give another photo the same look. */
@Composable
fun PrintScreen(model: AppViewModel, print: PrintSummary, canEdit: Boolean) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val record = print.record
    val isVideo = record.kind == PrintRecord.VIDEO
    var confirmEdit by remember(record.id) { mutableStateOf<UUID?>(null) }
    confirmEdit?.let { edit ->
        val message = if (isVideo) tr("The saved video stays in your gallery. You will lose the editable project after Undo expires.")
            else tr("The saved photo stays in your gallery. You will lose the editable project after Undo expires.")
        AlertDialog(
            onDismissRequest = { confirmEdit = null },
            containerColor = p.surface,
            title = { Text(tr("Remove the print and its edit?"), style = AurumType.headline, color = p.textPrimary) },
            text = { Text(message, style = AurumType.body, color = p.textSecondary) },
            confirmButton = { TextAction(tr("Remove"), { confirmEdit = model.removePrint(record.id, edit) }) },
            dismissButton = { TextAction(tr("Cancel"), { confirmEdit = null }) },
        )
    }
    val look = record.lookID?.let { model.container.catalog.look(it) }
    val locale = LocalConfiguration.current.locales[0]
    val date = remember(record, locale) {
        DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).withZone(ZoneId.systemDefault()).format(record.createdAt)
    }
    Column(Modifier.fillMaxSize().background(p.background).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
            IconAction(AurumIcons.close, tr("Close"), { model.openPrint = null })
            Box(Modifier.weight(1f))
            record.assetID?.let { asset ->
                val title = tr("Share")
                IconAction(AurumIcons.share, title, {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = if (isVideo) "video/mp4" else "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, Uri.parse(asset))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, title))
                })
            }
            IconAction(AurumIcons.trash, tr("Remove from the Vault"), { confirmEdit = model.removePrint(record.id) })
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.l), contentAlignment = Alignment.Center) {
            val shape = (record.width.toFloat() / record.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
            // A print with its own paper or film needs no other.
            val paper = if (record.window == null) Modifier.background(p.textPrimary, RoundedCornerShape(3.dp)).padding(9.dp) else Modifier
            Box(Modifier.aurumEntrance(0, distance = 40.dp).then(paper)) {
                StoredPicture(print.thumbnail, 720, null, Modifier.aspectRatio(shape))
                if (isVideo && record.assetID != null) {
                    PlayButton(Modifier.align(Alignment.Center)) {
                        val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(record.assetID), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        runCatching { context.startActivity(view) }.onFailure { model.notice = context.tr("This video couldn't be played.") }
                    }
                }
            }
        }
        Column(Modifier.padding(Spacing.l).aurumEntrance(1), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(printTitle(model, record), style = AurumType.title, color = p.textPrimary, modifier = Modifier.semantics { heading() })
            Text(date, style = AurumType.body, color = p.textSecondary)
            if (canEdit && record.documentID != null) {
                GoldButton(tr("Edit again"), onClick = { model.editPrint(record) })
            }
            if (look != null) {
                OutlineButton(tr("New photo, same look"), onClick = {
                    model.openPrint = null
                    model.startCreating(look.id)
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** Plays a finished video in the phone's own player. */
@Composable
private fun PlayButton(modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val label = tr("Play")
    Box(
        modifier.size(64.dp).clip(CircleShape).background(p.background.copy(alpha = 0.66f)).pressClickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(VideoIcons.play, null, tint = p.accent, modifier = Modifier.size(30.dp)) }
}
