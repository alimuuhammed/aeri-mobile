package io.github.grapedjuice.ytmrs.ui.video

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreensTest {
    @Test
    fun oneThatGoesLateLeavesThePictureToTheOther() {
        val s = Screens()
        assertFalse(s.any.value)
        s.show("small")
        // A video's page opens, and only then the page behind it stops.
        s.show("page")
        s.hide("small")
        assertTrue(s.any.value)
        s.hide("page")
        assertFalse(s.any.value)
        s.hide("page")
        assertFalse(s.any.value)
    }
}
