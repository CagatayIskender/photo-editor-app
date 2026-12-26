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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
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
import com.aurum.app.ui.common.aurumEntrance
import com.aurum.app.ui.theme.AurumType
import com.aurum.app.ui.theme.LocalPalette
import com.aurum.app.ui.theme.Spacing
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** A finished print up close: share it, take the edit up again, or give another photo the same look. */
@Composable
fun PrintScreen(model: AppViewModel, print: PrintSummary, canEdit: Boolean) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val record = print.record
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
                        type = "image/jpeg"
                        putExtra(Intent.EXTRA_STREAM, Uri.parse(asset))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, title))
                })
            }
            IconAction(AurumIcons.trash, tr("Remove from the Vault"), { model.removePrint(record.id) })
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.l), contentAlignment = Alignment.Center) {
            val shape = (record.width.toFloat() / record.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
            Box(Modifier.aurumEntrance(0, distance = 40.dp).background(p.textPrimary, RoundedCornerShape(3.dp)).padding(9.dp)) {
                StoredPicture(print.thumbnail, 720, null, Modifier.aspectRatio(shape))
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
