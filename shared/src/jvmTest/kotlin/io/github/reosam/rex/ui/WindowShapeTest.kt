package io.github.reosam.rex.ui

import java.awt.Dimension
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowShapeTest {
    private val screen = Dimension(1920, 1040)

    @Test
    fun theWindowOpensAsItWasLeft() {
        for (shape in listOf(WindowShape(1100, 800), WindowShape(900, 700, maximized = true)))
            assertEquals(shape, WindowShape.decode(shape.encode()).within(screen))
    }

    @Test
    fun theFirstTimeOrFromNonsenseItIsTheUsualSize() {
        for (value in listOf(null, "", "wide", "0,0,1", "-5,700,0")) assertEquals(WindowShape(800, 600), WindowShape.decode(value), "$value")
    }

    @Test
    fun itFitsTheScreenThereIsNow() {
        assertEquals(WindowShape(1366, 728), WindowShape(1900, 1000).within(Dimension(1366, 728)))
        assertEquals(WindowShape(300, 300), WindowShape(20, 40).within(screen))
    }
}
