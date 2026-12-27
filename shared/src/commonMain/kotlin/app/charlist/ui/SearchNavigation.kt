package app.charlist.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import kotlin.math.roundToInt

/** Use the sheet viewport rather than an enclosing window to align a found item's heading. */
internal class SheetViewport(private val scroll: ScrollState) {
    var coordinates: LayoutCoordinates? = null
    suspend fun reveal(target: LayoutCoordinates): Boolean {
        val viewport = coordinates ?: return false
        if (!viewport.isAttached || !target.isAttached) return false
        val top = viewport.localBoundingBoxOf(target, clipBounds = false).top
        scroll.animateScrollTo((scroll.value + top).roundToInt().coerceIn(0, scroll.maxValue))
        return true
    }
}

internal val LocalSheetViewport = staticCompositionLocalOf<SheetViewport?> { null }

@Composable internal fun Modifier.searchTarget(controller: LibraryController, highlighted: Boolean): Modifier {
    if (!highlighted) return semantics { selected = false }
    val viewport = LocalSheetViewport.current
    val bring = remember { BringIntoViewRequester() }
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    LaunchedEffect(controller.navigationVersion, coordinates) {
        val target = coordinates ?: return@LaunchedEffect
        withFrameNanos { }
        if (viewport?.reveal(target) != true) bring.bringIntoView()
    }
    return onGloballyPositioned { coordinates = it }.bringIntoViewRequester(bring).semantics { selected = true }
}
