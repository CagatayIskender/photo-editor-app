package com.aurum.app.imaging

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateFormat
import androidx.exifinterface.media.ExifInterface
import com.aurum.core.CalendarDay
import com.aurum.core.DateStamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** When a photo was taken, for the date on a print. */
object PhotoDate {
    /** The day the camera wrote, else the day the library gives. Null when neither knows; a date is never made up. */
    fun taken(context: Context, uri: Uri): CalendarDay? {
        val written = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                CalendarDay.parse(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)) ?: CalendarDay.parse(exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))
            }
        }.getOrNull()
        if (written != null) return written
        @Suppress("InlinedApi") // the column has had this name since the first MediaStore, and the photo picker uses it too
        val column = MediaStore.Images.Media.DATE_TAKEN
        val millis = runCatching {
            context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { row ->
                if (row.moveToFirst() && !row.isNull(0)) row.getLong(0) else null
            }
        }.getOrNull()?.takeIf { it > 0 } ?: return null
        return Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().let { CalendarDay(it.year, it.monthValue, it.dayOfMonth) }
    }

    /** [day] written the way it is where the person lives. */
    fun stamp(context: Context, day: CalendarDay): DateStamp {
        val locale = context.resources.configuration.locales[0]
        // Some cameras write days that do not exist, such as 31 June.
        val words = runCatching {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale).format(LocalDate.of(day.year, day.month, day.day))
        }.getOrDefault("%d-%02d-%02d".format(java.util.Locale.ROOT, day.year, day.month, day.day))
        return DateStamp(day, DateStamp.order(DateFormat.getBestDateTimePattern(locale, "yMd")), words)
    }
}
