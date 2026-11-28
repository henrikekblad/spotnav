package se.sensnology.spotnav.ui.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.sensnology.spotnav.ui.site.ForecastCurve.P

/** The forecast's smooth median line and band: one curve through every hour with a value, broken only at a gap. */
class ForecastCurveTest {
    private fun p(x: Int, y: Float?) = y?.let { P(x.toFloat(), it) }

    @Test fun aGapBreaksTheLineAndIsNeverBridged() {
        val points = listOf(p(0, 5f), p(1, 3f), null, p(3, 4f), p(4, 6f), p(5, 6f))
        val runs = ForecastCurve.runs(points)
        assertEquals(listOf(2, 3), runs.map { it.size })
        assertEquals(2, ForecastCurve.line(points).size)
        // A lone hour has no line.
        assertEquals(0, ForecastCurve.line(listOf(p(0, 1f), null, p(2, 1f))).size)
    }

    @Test fun theCurveIsMonotoneAndPassesThroughEveryPoint() {
        val points = listOf(P(0f, 10f), P(1f, 4f), P(2f, 4f), P(3f, 9f))
        val cubics = ForecastCurve.cubics(points)
        assertEquals(points.drop(1), cubics.map { it.to })
        // Never overshoots between the equal points: the flat stretch stays flat.
        val flat = cubics[1]
        assertEquals(4f, flat.c1.y, 1e-4f)
        assertEquals(4f, flat.c2.y, 1e-4f)
        // The controls stay between the points' own heights.
        for (c in cubics) assertTrue(c.c1.y in 4f..10f && c.c2.y in 4f..10f)
    }

    @Test fun aBandIsOnePiecePerRunAndALoneHourIsAFlatBox() {
        val highs = listOf(p(0, 2f), p(1, 1f), null, p(3, 2f))
        val lows = listOf(p(0, 8f), p(1, 7f), null, p(3, 9f))
        val pieces = ForecastCurve.band(highs, lows) { it.x - 0.4f to it.x + 0.4f }
        assertEquals(2, pieces.size)
        assertEquals(1, pieces[0].top!!.second.size)
        // The lower edge is walked back from its last hour.
        assertEquals(P(1f, 7f), pieces[0].back!!.first)
        assertEquals(listOf(P(2.6f, 2f), P(3.4f, 2f), P(3.4f, 9f), P(2.6f, 9f)), pieces[1].flat)
    }
}
