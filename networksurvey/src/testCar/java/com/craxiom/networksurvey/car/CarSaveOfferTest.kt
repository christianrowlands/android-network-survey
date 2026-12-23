package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.survey.engine.DestinationResult
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.engine.SurveyStartResult
import com.craxiom.networksurvey.survey.model.Destination
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks that the car only offers to save on the phone when that would solve the problem. */
class CarSaveOfferTest {
    private fun offers(vararg skipped: Pair<Destination, SkipReason>) = CarSurveyConnection.hasNowhereToSave(
        SurveyStartResult(skipped.associate { (where, why) -> where to DestinationResult.Skipped(why) }, emptyMap(), recording = false)
    )

    @Test
    fun `offered when no destination is set up`() {
        assertTrue(offers())
        assertTrue(offers(Destination.MQTT to SkipReason.NOT_CONFIGURED, Destination.NS_ANALYTICS to SkipReason.NOT_REGISTERED))
    }

    @Test
    fun `not offered for a radio, a permission or a failed start`() {
        assertFalse(offers(Destination.COMMUNITY to SkipReason.RECEIVES_NOTHING))
        assertFalse(offers(Destination.MQTT to SkipReason.START_FAILED))
        assertFalse(offers(Destination.LOG_FILES to SkipReason.RECEIVES_NOTHING))
    }
}
