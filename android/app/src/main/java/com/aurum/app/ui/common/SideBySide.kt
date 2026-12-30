package com.aurum.app.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp

/** Below this height a screen is short: rows and dials get lower, so that the photo keeps its room. */
private const val SHORT = 700

/** True on a small phone, and on any phone held sideways. */
@Composable
@ReadOnlyComposable
fun isShortScreen(): Boolean = LocalConfiguration.current.screenHeightDp < SHORT

/**
 * True where the controls belong beside the photo instead of under it: the
 * window is wider than it is tall, with room for both. Taken from the window,
 * not from what the keyboard leaves of it.
 */
@Composable
@ReadOnlyComposable
fun isSideBySide(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp && it.screenWidthDp >= 560 }

/** How wide the controls beside the photo are: enough for a dial with its buttons, a little more with large text, and never half the window. */
@Composable
@ReadOnlyComposable
fun sidePanelWidth(): Dp = (LocalConfiguration.current.screenWidthDp * 0.36f).dp.coerceIn(272.dp * LocalConfiguration.current.fontScale.coerceIn(1f, 1.15f), 380.dp)
