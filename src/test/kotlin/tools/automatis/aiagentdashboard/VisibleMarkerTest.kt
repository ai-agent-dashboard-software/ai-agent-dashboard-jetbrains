package tools.automatis.aiagentdashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Rectangle

/**
 * The marker of a place is cut to the visible rectangle, and a marker that is wholly out of it becomes a cue along the edge of
 * the visible rectangle, by arithmetic that cannot throw.
 */
class VisibleMarkerTest {
    // The visible part is 100 wide and 50 high, at (10, 20): x from 10 to 110 and y from 20 to 70.
    private val visible = Rectangle(10, 20, 100, 50)

    // A vertical marker, as the edge of a block.
    private fun markerAt(
        x: Int,
        y: Int,
        width: Int = 2,
        height: Int = 10,
    ) = Rectangle(x, y, width, height)

    private fun fits(
        result: Rectangle?,
        visible: Rectangle = this.visible,
    ): Rectangle {
        assertNotNull(result)
        assertTrue("$result is not empty", !result!!.isEmpty)
        assertTrue("$result is inside $visible", visible.contains(result))
        return result
    }

    private fun assertMarker(
        expected: Rectangle,
        marker: Rectangle,
        visible: Rectangle = this.visible,
        spanX: Int = marker.x,
        spanWidth: Int = marker.width,
    ) = assertEquals(expected, fits(visibleMarker(Rectangle(marker), visible, spanX, spanWidth), visible))

    @Test
    fun aMarkerThatIsInsideStaysWhereItIsAndIsTheSameRectangleThatWasGiven() {
        val marker = markerAt(30, 30)

        assertSame(marker, visibleMarker(marker, visible))
        assertEquals(markerAt(30, 30), marker)
        assertMarker(markerAt(10, 20), markerAt(10, 20))
        assertMarker(markerAt(108, 60), markerAt(108, 60))
    }

    @Test
    fun aMarkerThatIsPartlyVisibleIsCutToTheVisiblePartOnEachSideAndStaysInsideItself() {
        assertMarker(Rectangle(30, 20, 2, 5), markerAt(30, 15))
        assertMarker(Rectangle(30, 65, 2, 5), markerAt(30, 65))
        assertMarker(Rectangle(10, 30, 1, 10), markerAt(9, 30))
        assertMarker(Rectangle(109, 30, 1, 10), markerAt(109, 30))
        for (marker in listOf(markerAt(30, 15), markerAt(30, 65), markerAt(9, 30), markerAt(109, 30))) {
            assertTrue("$marker holds its cut", marker.contains(visibleMarker(Rectangle(marker), visible)!!))
        }
    }

    @Test
    fun aMarkerThatIsTallerOrWiderThanTheVisiblePartIsCutToItInThatDirection() {
        assertMarker(Rectangle(30, 20, 2, 50), markerAt(30, 0, height = 500))
        assertMarker(Rectangle(10, 30, 100, 10), markerAt(0, 30, width = 500))
        assertMarker(Rectangle(10, 20, 100, 50), Rectangle(-1000, -1000, 5000, 5000))
    }

    @Test
    fun aMarkerAboveOrBelowIsAHorizontalCueAlongTheTopOrTheBottomEdgeAcrossTheSpanOfThePlaceCutToTheVisiblePart() {
        assertMarker(Rectangle(20, 20, 60, 2), markerAt(30, -100), spanX = 20, spanWidth = 60)
        assertMarker(Rectangle(20, 68, 60, 2), markerAt(30, 500), spanX = 20, spanWidth = 60)
        assertMarker(Rectangle(10, 20, 10, 2), markerAt(30, -100), spanX = -50, spanWidth = 70)
        assertMarker(Rectangle(90, 68, 20, 2), markerAt(30, 500), spanX = 90, spanWidth = 500)
        // The span of the marker itself, when the caller gives none.
        assertMarker(Rectangle(30, 20, 2, 2), markerAt(30, -100))
    }

    @Test
    fun aCueWhoseSpanIsNotInTheVisiblePartSpansTheWholeEdge() {
        assertMarker(Rectangle(10, 20, 100, 2), markerAt(30, -100), spanX = 500, spanWidth = 10)
        assertMarker(Rectangle(10, 68, 100, 2), markerAt(30, 500), spanX = -500, spanWidth = 10)
        assertMarker(Rectangle(10, 20, 100, 2), markerAt(-100, -100))
        assertMarker(Rectangle(10, 68, 100, 2), markerAt(500, 500))
    }

    @Test
    fun aMarkerLeftOrRightIsAVerticalCueAlongTheLeftOrTheRightEdgeAcrossItsExtentThatIsVisible() {
        assertMarker(Rectangle(10, 30, 2, 10), markerAt(-100, 30))
        assertMarker(Rectangle(108, 30, 2, 10), markerAt(500, 30))
        assertMarker(Rectangle(10, 20, 2, 5), markerAt(-100, 15))
        assertMarker(Rectangle(108, 65, 2, 5), markerAt(500, 65))
    }

    @Test
    fun aCueIsNeverThickerThanTheVisiblePart() {
        assertMarker(Rectangle(10, 45, 100, 25), Rectangle(0, 500, 500, 500))
        assertMarker(Rectangle(10, 20, 100, 25), Rectangle(0, -1000, 500, 500))
        assertMarker(Rectangle(10, 30, 1, 1), Rectangle(-100, 30, 2, 1), Rectangle(10, 30, 100, 1))
        assertMarker(Rectangle(30, 20, 2, 1), markerAt(30, -100), Rectangle(10, 20, 100, 1))
    }

    @Test
    fun theCuesOfTwoOppositeEdgesNeverShareAPixelWhenTheVisiblePartIsAtLeastTwoPixelsAcrossAndAreTheSameRowWhenItIsOne() {
        for (size in 1..7) {
            val view = Rectangle(10, 20, size, size)
            val top = visibleMarker(Rectangle(10, -500, 500, 500), view)!!
            val bottom = visibleMarker(Rectangle(10, 500, 500, 500), view)!!
            val left = visibleMarker(Rectangle(-500, 20, 500, 500), view)!!
            val right = visibleMarker(Rectangle(500, 20, 500, 500), view)!!
            assertTrue("a cue is at most half of $size", top.height <= maxOf(1, size / 2) && left.width <= maxOf(1, size / 2))
            if (size >= 2) {
                assertTrue("top and bottom at $size", !top.intersects(bottom))
                assertTrue("left and right at $size", !left.intersects(right))
            } else {
                assertEquals(top, bottom)
            }
            for (cue in listOf(top, bottom, left, right)) fits(cue, view)
        }
    }

    @Test
    fun aVisiblePartOfOnePixelHoldsAMarkerOrACueOfOnePixel() {
        val onePixel = Rectangle(7, 9, 1, 1)

        assertMarker(Rectangle(7, 9, 1, 1), markerAt(7, 9), onePixel)
        assertMarker(Rectangle(7, 9, 1, 1), markerAt(-50, 300), onePixel)
        assertMarker(Rectangle(7, 9, 1, 1), markerAt(-50, -300), onePixel)
        assertMarker(Rectangle(7, 9, 1, 1), Rectangle(0, 0, 500, 500), onePixel)
    }

    @Test
    fun aMarkerWithoutSizeOrOfNegativeSizeCountsAsOnePixel() {
        assertMarker(Rectangle(30, 30, 1, 1), Rectangle(30, 30, 0, 0))
        assertMarker(Rectangle(10, 20, 100, 1), Rectangle(-5, -5, -3, -4))
        assertMarker(Rectangle(10, 69, 100, 1), Rectangle(500, 500, 0, 0))
    }

    @Test
    fun aVisiblePartWithoutSizeHasNoMarker() {
        assertNull(visibleMarker(markerAt(30, 30), Rectangle(10, 20, 0, 0)))
        assertNull(visibleMarker(markerAt(30, 30), Rectangle(10, 20, 100, 0)))
        assertNull(visibleMarker(markerAt(30, 30), Rectangle(10, 20, 0, 50)))
        assertNull(visibleMarker(markerAt(30, 30), Rectangle(10, 20, -5, 50)))
        assertNull(visibleMarker(markerAt(30, 30), Rectangle(10, 20, 100, -1)))
        assertNull(visibleMarker(markerAt(30, 30), Rectangle()))
    }

    @Test
    fun theLargestAndTheSmallestCoordinatesDoNotOverflowOrThrow() {
        val far = Rectangle(Int.MAX_VALUE - 3, Int.MAX_VALUE - 3, Int.MAX_VALUE, Int.MAX_VALUE)

        fits(visibleMarker(far, visible, Int.MAX_VALUE, Int.MAX_VALUE))
        fits(visibleMarker(markerAt(Int.MIN_VALUE, Int.MIN_VALUE), visible, Int.MIN_VALUE, Int.MAX_VALUE))
        fits(visibleMarker(Rectangle(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE), visible))
        val nearMax = Rectangle(Int.MAX_VALUE - 5, Int.MAX_VALUE - 5, 3, 3)
        fits(visibleMarker(markerAt(30, 30), nearMax), nearMax)
        val nearMin = Rectangle(Int.MIN_VALUE, Int.MIN_VALUE, 10, 10)
        fits(visibleMarker(markerAt(30, 30), nearMin), nearMin)
    }
}
