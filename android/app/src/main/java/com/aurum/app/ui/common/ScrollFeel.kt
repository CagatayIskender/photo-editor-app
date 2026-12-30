package com.aurum.app.ui.common

import android.os.SystemClock
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aurum.core.ScrollTicker
import kotlinx.coroutines.launch

/** A row that can be felt: one light tick for each item that passes under the finger. */
@Composable
fun rememberTickingListState(firstVisibleItemIndex: Int = 0): LazyListState {
    val state = rememberLazyListState(firstVisibleItemIndex)
    ScrollTicks(state)
    return state
}

/** The same for a plain row, which doesn't know its items: one tick every [step]. */
@Composable
fun rememberTickingScrollState(step: Dp = 64.dp): ScrollState {
    val state = rememberScrollState()
    val pixels = with(LocalDensity.current) { step.toPx() }
    Ticks(state, state.interactionSource) { Math.round(state.value / pixels) }
    return state
}

/** Lets [state] be felt while a finger moves it and while it runs on, never when the app scrolls it. */
@Composable
fun ScrollTicks(state: LazyListState) = Ticks(state, state.interactionSource) {
    val first = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }
    state.firstVisibleItemIndex + if (first != null && state.firstVisibleItemScrollOffset > first.size / 2) 1 else 0
}

@Composable
private fun Ticks(state: ScrollableState, touches: InteractionSource, place: () -> Int) {
    val touch = rememberTouch()
    LaunchedEffect(state) {
        val ticker = ScrollTicker()
        var isHandled = false
        launch {
            touches.interactions.collect {
                if (it is DragInteraction.Start) {
                    isHandled = true
                    ticker.start(place())
                }
            }
        }
        launch { snapshotFlow { state.isScrollInProgress }.collect { if (!it) isHandled = false } }
        snapshotFlow(place).collect { if (isHandled && ticker.moved(it, SystemClock.uptimeMillis())) touch.roll() }
    }
}
