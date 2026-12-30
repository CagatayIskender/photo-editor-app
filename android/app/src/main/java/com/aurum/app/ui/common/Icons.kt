package com.aurum.app.ui.common

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * AURUM's line icons, drawn in-house on a 24 unit grid (1.5 unit strokes) so
 * the app needs no icon font. Tinted by the Icon composable.
 */
object AurumIcons {
    private const val HEART = "M12,20 C8,16.8 3.5,13.4 3.5,9.2 C3.5,6.6 5.4,4.8 7.7,4.8 C9.5,4.8 11.1,5.9 12,7.6 C12.9,5.9 14.5,4.8 16.3,4.8 C18.6,4.8 20.5,6.6 20.5,9.2 C20.5,13.4 16,16.8 12,20 Z"

    private fun icon(name: String, vararg paths: String, filled: Boolean = false): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (d in paths) {
            if (filled) {
                b.addPath(addPathNodes(d), fill = SolidColor(androidx.compose.ui.graphics.Color.Black))
            } else {
                b.addPath(
                    addPathNodes(d),
                    stroke = SolidColor(androidx.compose.ui.graphics.Color.Black),
                    strokeLineWidth = 1.5f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }
        return b.build()
    }

    val close = icon("close", "M6,6 L18,18 M18,6 L6,18")
    val back = icon("back", "M15,5 L8,12 L15,19")
    val forward = icon("forward", "M9,5 L16,12 L9,19")
    val undo = icon("undo", "M9,7 L5,11 L9,15 M5,11 H14 a5,5 0 0,1 0,10 H11")
    val redo = icon("redo", "M15,7 L19,11 L15,15 M19,11 H10 a5,5 0 0,0 0,10 H13")
    val share = icon("share", "M12,3 V15 M8,7 L12,3 L16,7 M6,11 H5 V21 H19 V11 H18")
    val download = icon("download", "M12,3 V15 M8,11 L12,15 L16,11 M5,19 H19")
    val search = icon("search", "M10.5,4 a6.5,6.5 0 1,0 0.01,0 Z M15.5,15.5 L20,20")
    val plus = icon("plus", "M12,5 V19 M5,12 H19")
    val minus = icon("minus", "M5,12 H19")
    val sound = icon("sound", "M4,9.5 H8 L13,5.5 V18.5 L8,14.5 H4 Z M16,9 a4.2,4.2 0 0,1 0,6 M18.5,6.5 a7.8,7.8 0 0,1 0,11")
    val soundOff = icon("soundOff", "M4,9.5 H8 L13,5.5 V18.5 L8,14.5 H4 Z M16.5,9.5 L21,14.5 M21,9.5 L16.5,14.5")
    val trash = icon("trash", "M5,7 H19 M10,7 V4 H14 V7 M7,7 L8,20 H16 L17,7")
    // The tabs, and the ways to make something. No two may look alike.
    val salon = icon("salon", "M4,20 V9 L12,4 L20,9 V20 M9,20 V14 H15 V20")
    val vault = icon("vault", "M6,5 H18 a2,2 0 0,1 2,2 V18 a2,2 0 0,1 -2,2 H6 a2,2 0 0,1 -2,-2 V7 a2,2 0 0,1 2,-2 Z M12,9.5 a3,3 0 1,0 0.01,0 Z")
    val video = icon("video", "M3,6 H21 V18 H3 Z M10,9.2 L15,12 L10,14.8 Z")
    val clapper = icon("clapper", "M4,10 H20 V20 H4 Z M4,10 L3.4,6.6 L18.8,3.9 L19.4,7.3 L4,10 M8.4,5.7 L10.6,8.8 M13.4,4.9 L15.6,7.9")
    val collage = icon("collage", "M4,4 H20 V20 H4 Z M13,4 V20 M13,11 H20")
    val cube = icon("cube", "M12,3 L20,7.5 V16.5 L12,21 L4,16.5 V7.5 Z M12,12 L20,7.5 M12,12 V21 M12,12 L4,7.5")
    /** One picture cut into three. */
    val panels = icon("panels", "M3,6 H21 V18 H3 Z M9,6 V18 M15,6 V18")
    val rotate = icon("rotate", "M20,12 a8,8 0 1,1 -2.5,-5.8 M20,4 V9 H15")
    val flip = icon("flip", "M12,3 V21 M9,6 L4,18 H9 Z M15,6 L20,18 H15 Z")
    val compare = icon("compare", "M12,3 V21 M5,5 H19 V19 H5 Z")
    val check = icon("check", "M5,12 L10,17 L19,7")
    val bookmark = icon("bookmark", "M7,4 H17 V20 L12,16 L7,20 Z")
    val heart = icon("heart", HEART)
    val heartFilled = icon("heartFilled", HEART, filled = true)
    val sparkle = icon("sparkle", "M12,3 C12.8,8.5 15.5,11.2 21,12 C15.5,12.8 12.8,15.5 12,21 C11.2,15.5 8.5,12.8 3,12 C8.5,11.2 11.2,8.5 12,3 Z")
    val camera = icon("camera", "M4,8 H8 L10,5 H14 L16,8 H20 V19 H4 Z M12,10 a3.5,3.5 0 1,0 0.01,0 Z")
    val layers = icon("layers", "M12,4 L21,9 L12,14 L3,9 Z M3,14 L12,19 L21,14")
    val photo = icon("photo", "M4,5 H20 V19 H4 Z M4,16 L9,11 L13,15 L16,12 L20,16 M15,8.5 a1,1 0 1,0 0.01,0")
    val more = icon("more", "M6,12 h0.01 M12,12 h0.01 M18,12 h0.01")
    val film = icon("film", "M4.5,5 H19.5 a1.5,1.5 0 0,1 1.5,1.5 V17.5 a1.5,1.5 0 0,1 -1.5,1.5 H4.5 a1.5,1.5 0 0,1 -1.5,-1.5 V6.5 a1.5,1.5 0 0,1 1.5,-1.5 Z M7,5 V19 M17,5 V19 M3,9.7 H7 M3,14.3 H7 M17,9.7 H21 M17,14.3 H21")
    // Studio tools.
    val looks = icon("looks", "M12,3 a9,9 0 1,0 0.01,0 Z M12,3 V21 M12,8 C15,8 17,10 17,12")
    val adjust = icon("adjust", "M4,8 H11 M15,8 H20 M13,6 a2,2 0 1,0 0.01,0 Z M4,16 H7 M11,16 H20 M9,14 a2,2 0 1,0 0.01,0 Z")
    val curve = icon("curve", "M4,4 V20 H20 M4,20 C13,19 11,5 20,4")
    val curveDeep = icon("curveDeep", "M4,4 V20 H20 M7,20 C14,18 18,12 20,4")
    val curveFaded = icon("curveFaded", "M4,4 V20 H20 M4,15 C9,14 15,9 20,8")
    val curveLifted = icon("curveLifted", "M4,4 V20 H20 M4,20 C6,12 12,6 20,4")
    /** Three colours that overlap. */
    val mix = icon("mix", "M12,4 a4.5,4.5 0 1,0 0.01,0 Z M8,11 a4.5,4.5 0 1,0 0.01,0 Z M16,11 a4.5,4.5 0 1,0 0.01,0 Z")
    /** One circle, dark below and light above. */
    val splitTone = icon("splitTone", "M12,4 a8,8 0 1,0 0.01,0 Z M6.3,17.7 L17.7,6.3 M9.3,19.3 L19.3,9.3 M13.5,19.6 L19.6,13.5")
    val face = icon("face", "M12,3 a9,9 0 1,0 0.01,0 Z M9,10 V10.5 M15,10 V10.5 M8.5,14.5 C10,16.5 14,16.5 15.5,14.5")
    val crop = icon("crop", "M7,3 V17 H21 M3,7 H17 V21")
    val text = icon("text", "M5,6 V4 H19 V6 M12,4 V20 M9,20 H15")
    val sticker = icon("sticker", "M5,4 H19 V13 L13,20 H5 Z M19,13 H13 V20")
    val play = icon("play", "M8,5 L19,12 L8,19 Z")
    val pause = icon("pause", "M9,6 V18 M15,6 V18")
    /** The membership mark: a small three-point crown. */
    val crown = icon("crown", "M4,17 L5.5,8 L9.5,12 L12,6 L14.5,12 L18.5,8 L20,17 Z", filled = true)
}
