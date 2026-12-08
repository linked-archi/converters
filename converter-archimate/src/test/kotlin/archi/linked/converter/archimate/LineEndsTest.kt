package archi.linked.converter.archimate

import archi.linked.converter.archimate.rdf.LineEnds
import archi.linked.converter.archimate.rdf.LineEnds.Box
import archi.linked.converter.archimate.rdf.LineEnds.Ends
import archi.linked.converter.archimate.rdf.LineEnds.Point
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Where a connection meets its nodes ([LineEnds]). The cases are la-gram's (`line-ends.test.ts`), so the two
 * readers of an Exchange file place the same ends. The first are lines of a real diagram, its coordinates only,
 * whose ends were measured where they are drawn.
 */
class LineEndsTest {

    private val group = Box(816, 324, 340, 197)
    private val left = Box(384, 420, 120, 55)

    // ─── A line with bends ───────────────────────────────────────────

    @Test
    fun `leaves straight across where its bend is beside the node, straight up or down where it is above or below`() {
        assertEquals(Ends(Point(816, 494), Point(468, 475)), LineEnds.lineEnds(group, left, listOf(Point(468, 494))))
    }

    @Test
    fun `meets a node at its nearest corner where its bend is diagonally off it`() {
        assertEquals(Ends(Point(960, 521), Point(504, 575)), LineEnds.lineEnds(group, Box(384, 520, 120, 55), listOf(Point(960, 578))))
    }

    @Test
    fun `takes each end from the bend next to it`() {
        val route = LineEnds.route(Box(876, 186, 120, 55), Box(384, 192, 120, 55), listOf(Point(912, 276), Point(480, 276)))
        assertEquals(listOf(Point(912, 241), Point(912, 276), Point(480, 276), Point(480, 247)), route)
    }

    @Test
    fun `has no end where it ends on a line`() {
        assertEquals(Ends(null, Point(468, 475)), LineEnds.lineEnds(null, left, listOf(Point(468, 494))))
        assertEquals(listOf(Point(816, 494), Point(468, 494)), LineEnds.route(group, null, listOf(Point(468, 494))))
    }

    // ─── A line with no bends ────────────────────────────────────────

    @Test
    fun `runs straight across through the middle of what two nodes side by side share`() {
        assertEquals(Ends(Point(876, 105), Point(504, 105)), LineEnds.lineEnds(Box(876, 84, 120, 55), Box(384, 72, 120, 55), emptyList()))
    }

    @Test
    fun `runs straight up or down through the middle of what two nodes one above the other share`() {
        assertEquals(Ends(Point(936, 324), Point(936, 241)), LineEnds.lineEnds(group, Box(876, 186, 120, 55), emptyList()))
    }

    @Test
    fun `runs corner to corner between nodes that share nothing on either axis`() {
        assertEquals(Ends(Point(100, 50), Point(200, 100)), LineEnds.lineEnds(Box(0, 0, 100, 50), Box(200, 100, 100, 50), emptyList()))
    }

    @Test
    fun `has no ends between nodes that overlap, or where one holds the other`() {
        assertEquals(Ends(null, null), LineEnds.lineEnds(Box(0, 0, 100, 100), Box(50, 50, 100, 100), emptyList()))
        assertEquals(Ends(null, null), LineEnds.lineEnds(Box(0, 0, 300, 300), Box(50, 50, 100, 100), emptyList()))
        assertEquals(emptyList<Point>(), LineEnds.route(Box(0, 0, 300, 300), Box(50, 50, 100, 100), emptyList()))
    }

    @Test
    fun `has no ends where one of them is on a line`() {
        assertEquals(Ends(null, null), LineEnds.lineEnds(group, null, emptyList()))
    }

    // ─── The reference point of a line with no bends ─────────────────

    @Test
    fun `is the middle of the overlap on an axis the nodes share, of the gap on one they do not`() {
        assertEquals(Point(200, 35), LineEnds.overlapReference(Box(0, 0, 100, 50), Box(300, 20, 100, 50)))
    }

    @Test
    fun `is rounded toward zero, as whole units are halved`() {
        assertEquals(Point(200, 35), LineEnds.overlapReference(Box(0, 0, 101, 50), Box(300, 20, 100, 51)))
        assertEquals(-75.0, LineEnds.overlapReference(Box(0, -101, 50, 50), Box(100, -100, 50, 50)).y)
    }

    @Test
    fun `nodes overlapping on both axes are told apart from nodes touching at an edge`() {
        assertTrue(LineEnds.overlapsBoth(Box(0, 0, 100, 100), Box(99, 99, 10, 10)))
        assertFalse(LineEnds.overlapsBoth(Box(0, 0, 100, 100), Box(100, 0, 10, 10)))
    }

    // ─── An end on a node ────────────────────────────────────────────

    private val box = Box(0, 0, 100, 50)

    @Test
    fun `is on the facing side - left, right, top or bottom`() {
        assertEquals(Point(0, 20), LineEnds.endOnBounds(box, Point(-40, 20)))
        assertEquals(Point(100, 20), LineEnds.endOnBounds(box, Point(140, 20)))
        assertEquals(Point(30, 0), LineEnds.endOnBounds(box, Point(30, -40)))
        assertEquals(Point(30, 50), LineEnds.endOnBounds(box, Point(30, 90)))
    }

    @Test
    fun `is at the corner nearest a point diagonally off the node`() {
        assertEquals(Point(0, 0), LineEnds.endOnBounds(box, Point(-10, -10)))
        assertEquals(Point(100, 0), LineEnds.endOnBounds(box, Point(110, -10)))
        assertEquals(Point(0, 50), LineEnds.endOnBounds(box, Point(-10, 60)))
        assertEquals(Point(100, 50), LineEnds.endOnBounds(box, Point(110, 60)))
    }

    @Test
    fun `takes a range as holding its left and top edges, not its right and bottom ones`() {
        assertEquals(Point(0, 0), LineEnds.endOnBounds(box, Point(0, -40)))
        assertEquals(Point(100, 0), LineEnds.endOnBounds(box, Point(100, -40)))
        assertEquals(Point(0, 0), LineEnds.endOnBounds(box, Point(-40, 0)))
        assertEquals(Point(0, 50), LineEnds.endOnBounds(box, Point(-40, 50)))
    }

    @Test
    fun `for a point inside the node, is on the sides nearer to it, at the middle where it is at the centre`() {
        assertEquals(Point(0, 50), LineEnds.endOnBounds(box, Point(20, 40)))
        assertEquals(Point(50, 0), LineEnds.endOnBounds(box, Point(50, 10)))
        assertEquals(Point(100, 25), LineEnds.endOnBounds(box, Point(80, 25)))
    }
}
