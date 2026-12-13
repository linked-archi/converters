package archi.linked.converter.archimate.rdf

/**
 * Where a connection of an Exchange file meets its two nodes.
 *
 * An Exchange file gives a connection's bendpoints. Its ends it may give (`<sourceAttachment>`, `<targetAttachment>`);
 * where it gives none, the tool that wrote the file places them when it draws. Archi, which writes most of these
 * files, places them by default so that a line leaves its node straight across, or straight up or down, wherever
 * its neighbouring point allows. Neither its own file nor the Exchange file records that it does. A reader that
 * aims each end at the node's centre draws most of those lines slanted.
 *
 * So the converter places the ends once, by the same rule, and writes them as the route's first and last points
 * (`--emit-line-ends`); an end the file gives is written as given. core-vis reads a route's first and last points as
 * its ends, so every reader draws the line as it was drawn. The ends worked out lie on the nodes' bounds, as the
 * file's coordinates do.
 *
 * la-gram's import of an Exchange file applies the same rule (`src/import-export/line-ends.ts`), so a file imported
 * there and the same file converted here hold the same routes.
 */
object LineEnds {

    /** A node's bounds, in the view's coordinates. */
    data class Box(val x: Int, val y: Int, val w: Int, val h: Int) {
        val right: Int get() = x + w
        val bottom: Int get() = y + h
    }

    /** A point of a route. A point inside a node at its centre may fall on a half unit, hence [Double]. */
    data class Point(val x: Double, val y: Double) {
        constructor(x: Int, y: Int) : this(x.toDouble(), y.toDouble())
    }

    /** A connection's two ends; an end with no node to stand on (an end on a connection) is null. */
    data class Ends(val start: Point?, val end: Point?)

    /**
     * The reference point of a connection with no bendpoints: on each axis, the middle of what the two boxes
     * share, or of the gap between them where they share nothing. Halved as whole numbers are, toward zero.
     */
    fun overlapReference(a: Box, b: Box): Point = Point(
        (maxOf(a.x, b.x) + minOf(a.right, b.right)) / 2,
        (maxOf(a.y, b.y) + minOf(a.bottom, b.bottom)) / 2,
    )

    /** Whether two boxes overlap on both axes: one holds the other, or they overlap. */
    fun overlapsBoth(a: Box, b: Box): Boolean =
        a.x < b.right && b.x < a.right && a.y < b.bottom && b.y < a.bottom

    /**
     * Where a line whose next point is [reference] meets [box]:
     * - on the facing side, level with the point, when the point lies beside the box;
     * - on the facing side, in line with it, when the point lies above or below the box;
     * - at the nearest corner when the point lies diagonally off it.
     *
     * A range holds its left or top edge, not its right or bottom one. A point inside the box puts the end on the
     * sides nearer to it, or at the middle on an axis where it is at the centre.
     */
    fun endOnBounds(box: Box, reference: Point): Point {
        val column = if (reference.x < box.x) -1 else if (reference.x < box.right) 0 else 1
        val row = if (reference.y < box.y) -1 else if (reference.y < box.bottom) 0 else 1
        fun side(place: Int, low: Int, high: Int) = (if (place < 0) low else high).toDouble()
        return when {
            column == 0 && row != 0 -> Point(reference.x, side(row, box.y, box.bottom))
            row == 0 && column != 0 -> Point(side(column, box.x, box.right), reference.y)
            column != 0 && row != 0 -> Point(side(column, box.x, box.right), side(row, box.y, box.bottom))
            else -> {
                val centreX = box.x + box.w / 2.0
                val centreY = box.y + box.h / 2.0
                Point(
                    if (reference.x < centreX) box.x.toDouble() else if (reference.x > centreX) box.right.toDouble() else centreX,
                    if (reference.y < centreY) box.y.toDouble() else if (reference.y > centreY) box.bottom.toDouble() else centreY,
                )
            }
        }
    }

    /**
     * The ends of a connection from [source] to [target] through [bends]. A box is null where that end is on a
     * connection, which keeps no end: a reader docks it on to that line. A connection with no bendpoints gets its
     * ends only between two boxes that do not overlap on both axes.
     */
    fun lineEnds(source: Box?, target: Box?, bends: List<Point>): Ends {
        if (bends.isNotEmpty()) {
            return Ends(source?.let { endOnBounds(it, bends.first()) }, target?.let { endOnBounds(it, bends.last()) })
        }
        if (source == null || target == null || overlapsBoth(source, target)) return Ends(null, null)
        val reference = overlapReference(source, target)
        return Ends(endOnBounds(source, reference), endOnBounds(target, reference))
    }

    /**
     * The route to write: the ends, where there are any, around the bendpoints. An end the file gives ([given]: a
     * connection's `<sourceAttachment>` or `<targetAttachment>`) is that end, as given; another is worked out as
     * [lineEnds] works it out.
     */
    fun route(source: Box?, target: Box?, bends: List<Point>, given: Ends = Ends(null, null)): List<Point> {
        val worked = lineEnds(source, target, bends)
        return listOfNotNull(given.start ?: worked.start) + bends + listOfNotNull(given.end ?: worked.end)
    }
}
