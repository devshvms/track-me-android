package `in`.shvms.trackme.ui.navigation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** SCOPE 1.9.9 B1: how wide the floating pill's tabs are. `available` is the pill's inner width. */
class FloatingTabWidthsTest {
    private fun total(widths: FloatingTabWidths): Dp = widths.tabs.fold(0.dp) { sum, width -> sum + width }

    @Test
    fun `three short labels get 84dp tabs`() {
        assertEquals(FloatingTabWidths(listOf(84.dp, 84.dp, 84.dp), 1f), floatingTabWidths(listOf(32.dp, 42.dp, 20.dp), 320.dp))
    }

    @Test
    fun `four tabs fit a 360dp phone`() {
        // 360 - 32 outside - 8 inside
        val widths = floatingTabWidths(listOf(32.dp, 42.dp, 64.dp, 20.dp), 320.dp)
        assertEquals(List(4) { 80.dp }, widths.tabs)
        assertEquals(1f, widths.labelScale)
    }

    @Test
    fun `large text widens every tab alike while there is room`() {
        val widths = floatingTabWidths(listOf(70.dp, 90.dp, 40.dp), 320.dp)
        assertEquals(List(3) { 102.dp }, widths.tabs)
    }

    @Test
    fun `a long label takes room from short ones before any label shrinks`() {
        val widths = floatingTabWidths(listOf(60.dp, 80.dp, 110.dp, 24.dp), 340.dp)
        assertEquals(1f, widths.labelScale)
        assertEquals(340f, total(widths).value, 0.01f)
        widths.tabs.zip(listOf(60.dp, 80.dp, 110.dp, 24.dp)).forEach { (tab, label) ->
            assertTrue("$label does not fit $tab", tab >= label + FLOATING_TAB_LABEL_MARGIN * 2)
        }
    }

    @Test
    fun `labels shrink only when the pill is full, still fit, and keep a 48dp target`() {
        val labels = listOf(110.dp, 90.dp, 150.dp, 30.dp)
        val widths = floatingTabWidths(labels, 320.dp)
        assertTrue(widths.labelScale < 1f)
        assertTrue("the labels shrink more than they need to: ${widths.labelScale}", widths.labelScale > 0.6f)
        assertTrue("${total(widths)}", total(widths) <= 320.dp)
        widths.tabs.zip(labels).forEach { (tab, label) ->
            assertTrue("$label does not fit $tab", tab.value + 0.01f >= label.value * widths.labelScale + 12f)
            assertTrue("$tab is too small to tap", tab >= 48.dp)
        }
    }

    @Test
    fun `no tabs is no widths`() = assertEquals(emptyList<Dp>(), floatingTabWidths(emptyList(), 320.dp).tabs)
}
