package com.noop.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BottomBarClearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lastRowClearsTheOverlay() = assertEndClearance(64.dp)

    @Test fun lastRowClearsAnEnlargedOverlay() = assertEndClearance(112.dp)

    private fun assertEndClearance(height: Dp) {
        val previousHeight = BottomBarStyleStore.barHeight
        lateinit var listState: LazyListState
        try {
            compose.runOnUiThread { BottomBarStyleStore.barHeight = height }
            compose.setContent {
                listState = rememberLazyListState(initialFirstVisibleItemIndex = 19)
                LazyScreenScaffold(
                    title = null,
                    modifier = Modifier.height(320.dp),
                    listState = listState,
                ) {
                    items(20) { Spacer(Modifier.height(48.dp)) }
                }
            }
            compose.runOnIdle {
                val layout = listState.layoutInfo
                val last = layout.visibleItemsInfo.last()
                assertEquals(19, last.index)
                val clearance = layout.viewportEndOffset - (last.offset + last.size)
                assertEquals(with(compose.density) { (28.dp + height).roundToPx() }, clearance)
            }
        } finally {
            compose.runOnIdle { BottomBarStyleStore.barHeight = previousHeight }
        }
    }
}
