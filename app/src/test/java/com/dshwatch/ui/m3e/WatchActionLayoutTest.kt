package com.dshwatch.ui.m3e

import com.dshwatch.ui.m3e.screens.chatActionSize
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.math.sqrt

class WatchActionLayoutTest {
    @Test fun roundToolbarFitsAtTimeInset() {
        for (width in 150..260) {
            val side = chatActionSize(width, true)
            // At the upper edge of the row, check the narrowest chord.
            val y = 32.0
            val chord = 2 * sqrt(y * (width - y))
            assertThat(side * 3.0).isAtMost(chord)
            assertThat(side).isAtLeast(40)
        }
    }

    @Test fun squareToolbarUsesAvailableWidth() {
        assertThat(chatActionSize(144, false)).isEqualTo(48)
        assertThat(chatActionSize(220, true)).isEqualTo(48)
    }
}
