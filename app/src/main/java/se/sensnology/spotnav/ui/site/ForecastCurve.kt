package se.sensnology.spotnav.ui.site

import kotlin.math.hypot

/**
 * The Energy graph's forecast curves, as the card draws them (`house-chart.ts`): the median as one smooth monotone cubic
 * line (Fritsch-Carlson, so it never overshoots the points' own values) and the learnt p10 to p90 band as one smooth
 * area between two such lines. Both run through every hour that has a value and break where one has none: a gap is
 * never bridged. A lone hour has no curve, so its band is a flat one across the hour. Pure: the view turns the
 * segments into paths.
 */
internal object ForecastCurve {
    data class P(val x: Float, val y: Float)

    /** One cubic segment: two control points and the end (the start is the previous end). */
    data class Cubic(val c1: P, val c2: P, val to: P)

    /** Consecutive points, broken where a point is missing. */
    fun runs(points: List<P?>): List<List<P>> {
        val runs = ArrayList<List<P>>()
        var run = ArrayList<P>()
        for (point in points) {
            if (point == null) {
                if (run.isNotEmpty()) runs += run
                run = ArrayList()
            } else {
                run += point
            }
        }
        if (run.isNotEmpty()) runs += run
        return runs
    }

    /** The monotone cubic through [points] (two or more): its segments. */
    fun cubics(points: List<P>): List<Cubic> {
        val n = points.size
        if (n < 2) return emptyList()
        val dx = FloatArray(n - 1) { points[it + 1].x - points[it].x }
        val slope = FloatArray(n - 1) { if (dx[it] == 0f) 0f else (points[it + 1].y - points[it].y) / dx[it] }
        val tangent = FloatArray(n)
        tangent[0] = slope[0]
        for (i in 1 until n - 1) tangent[i] = if (slope[i - 1] * slope[i] <= 0f) 0f else (slope[i - 1] + slope[i]) / 2f
        tangent[n - 1] = slope[n - 2]
        for (i in 0 until n - 1) {
            if (slope[i] == 0f) {
                tangent[i] = 0f
                tangent[i + 1] = 0f
                continue
            }
            val a = tangent[i] / slope[i]
            val b = tangent[i + 1] / slope[i]
            val size = hypot(a, b)
            if (size > 3f) {
                tangent[i] = 3f * a * slope[i] / size
                tangent[i + 1] = 3f * b * slope[i] / size
            }
        }
        return (0 until n - 1).map { i ->
            val from = points[i]
            val to = points[i + 1]
            val third = dx[i] / 3f
            Cubic(P(from.x + third, from.y + tangent[i] * third), P(to.x - third, to.y - tangent[i + 1] * third), to)
        }
    }

    /** What to draw for the median: one curve per run of two or more hours (a lone hour has no line). */
    fun line(points: List<P?>): List<Pair<P, List<Cubic>>> =
        runs(points).filter { it.size > 1 }.map { it.first() to cubics(it) }

    /**
     * One band piece per run: [top] the upper edge, [back] the lower edge walked back (starting at the upper edge's last
     * point is joined by a straight line), or, for a lone hour, [flat] its flat box from [lone]'s left and right.
     */
    class Piece(val top: Pair<P, List<Cubic>>?, val back: Pair<P, List<Cubic>>?, val flat: List<P>?)

    fun band(highs: List<P?>, lows: List<P?>, lone: (P) -> Pair<Float, Float>): List<Piece> {
        val lowRuns = runs(lows)
        return runs(highs).mapIndexed { index, high ->
            val low = lowRuns[index]
            if (high.size == 1) {
                val (left, right) = lone(high[0])
                Piece(null, null, listOf(P(left, high[0].y), P(right, high[0].y), P(right, low[0].y), P(left, low[0].y)))
            } else {
                val down = low.reversed()
                Piece(high.first() to cubics(high), down.first() to cubics(down), null)
            }
        }
    }
}
