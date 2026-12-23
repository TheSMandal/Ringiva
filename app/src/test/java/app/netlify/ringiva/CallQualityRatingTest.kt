package app.netlify.ringiva

import app.netlify.ringiva.sip.CallQualityRating
import app.netlify.ringiva.sip.labelOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v1.1.27: the measured call-quality rating is displayed in-call.
 * UNAVAILABLE (no real RTCP sample yet) must produce no label at
 * all — the UI shows nothing rather than a guessed quality.
 */
class CallQualityRatingTest {

    @Test
    fun measuredRatingsHaveLabels() {
        assertEquals("Excellent", CallQualityRating.EXCELLENT.labelOrNull())
        assertEquals("Good", CallQualityRating.GOOD.labelOrNull())
        assertEquals("Fair", CallQualityRating.FAIR.labelOrNull())
        assertEquals("Poor", CallQualityRating.POOR.labelOrNull())
    }

    @Test
    fun unavailableShowsNothing() {
        assertNull(CallQualityRating.UNAVAILABLE.labelOrNull())
    }
}
