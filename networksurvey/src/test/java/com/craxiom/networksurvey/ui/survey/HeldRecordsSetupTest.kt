package com.craxiom.networksurvey.ui.survey

import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** "Save to a survey" starts a survey that stores what the Scout holds, changing as little as it can. */
class HeldRecordsSetupTest {
    private val cellular = SurveySetup.custom(setOf(RecordType.CELLULAR), setOf(Destination.NS_ANALYTICS))

    @Test
    fun `Wi-Fi is turned on, and Wi-Fi clients only when some are held`() {
        assertEquals(setOf(RecordType.CELLULAR, RecordType.WIFI), cellular.savingHeldRecords(false).recordTypes)
        assertEquals(setOf(RecordType.CELLULAR, RecordType.WIFI, RecordType.WIFI_CLIENTS), cellular.savingHeldRecords(true).recordTypes)
        assertEquals(cellular.destinations, cellular.savingHeldRecords(false).destinations)
    }

    @Test
    fun `held clients bring Log files along when only NS Analytics is on, but not with a stream`() {
        val mqtt = cellular.copy(destinations = setOf(Destination.MQTT))

        assertEquals(setOf(Destination.NS_ANALYTICS, Destination.LOG_FILES), cellular.savingHeldRecords(true).destinations)
        assertEquals(setOf(Destination.MQTT), mqtt.savingHeldRecords(true).destinations)
    }

    @Test
    fun `Log files are added when nothing on would keep the records`() {
        val none = cellular.copy(destinations = emptySet())
        val community = cellular.copy(destinations = setOf(Destination.COMMUNITY))

        assertEquals(setOf(Destination.LOG_FILES), none.savingHeldRecords(false).destinations)
        assertEquals(setOf(Destination.COMMUNITY, Destination.LOG_FILES), community.savingHeldRecords(false).destinations)
    }

    @Test
    fun `a saved setup that already keeps them stays picked`() {
        val saved = SurveySetup("id", "Drive", setOf(RecordType.WIFI), setOf(Destination.LOG_FILES))
        assertSame(saved, saved.savingHeldRecords(false))
    }
}
