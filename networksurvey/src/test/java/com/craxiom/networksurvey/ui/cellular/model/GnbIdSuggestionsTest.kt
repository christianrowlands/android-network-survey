package com.craxiom.networksurvey.ui.cellular.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The bundled table of suggested gNB ID lengths. Robolectric for org.json. */
@RunWith(RobolectricTestRunner::class)
class GnbIdSuggestionsTest {

    @Test
    fun aRow_becomesASuggestedLength_atAnyMncWidth() {
        val suggestions = GnbIdSuggestions.fromJson(
            """{"dataset_version":"abc12345","lengths":[{"mcc":"505","mnc":"01","gnb_id_bits":28}]}""",
        )

        assertEquals("abc12345", suggestions.datasetVersion)
        val entry = suggestions.lengths.entryFor("505-1")!!
        assertEquals(28, entry.gnbIdBits)
        assertTrue(entry.suggested)
    }

    @Test
    fun aMixedRow_isNoSuggestion_butIsKnownAsMixed() {
        val suggestions = GnbIdSuggestions.fromJson(
            """{"lengths":[{"mcc":"302","mnc":"220","gnb_id_bits":null,"mixed":true}]}""",
        )

        assertNull(suggestions.lengths.entryFor("302-220"))
        assertTrue(suggestions.isMixed("302", "220"))
        assertFalse(suggestions.isMixed("302", "610"))
        assertNull(suggestions.datasetVersion)
    }

    @Test
    fun badRows_costOnlyThemselves() {
        val suggestions = GnbIdSuggestions.fromJson(
            """{"lengths":[{"mcc":"310","mnc":"260","gnb_id_bits":40},{"mnc":"1","gnb_id_bits":24},"x",""" +
                """{"mcc":"311","mnc":"480","gnb_id_bits":22}]}""",
        )

        assertEquals(1, suggestions.lengths.size)
        assertEquals(22, suggestions.lengths.bitsFor("311-480"))
    }

    @Test
    fun theUsersLength_winsOverASuggestion() {
        val suggested = GnbIdLengths.NONE.with("310", "260", 24, suggested = true).with("311", "480", 22, suggested = true)
        val effective = GnbIdLengths.NONE.with("310", "0260", 26).overlaidOn(suggested)

        assertEquals(GnbIdLengths.Entry("310", "0260", 26), effective.entryFor("310-260"))
        assertEquals(GnbIdLengths.Entry("311", "480", 22, suggested = true), effective.entryFor("311-480"))
    }

    @Test
    fun aSplitWithASuggestedLength_isMarkedSuggested() {
        val lengths = GnbIdLengths.NONE.with("310", "260", 24, suggested = true)
        val split = CellRef(com.craxiom.networksurvey.model.CellularProtocol.NR, "310-260", 5_517_795_639L).split(lengths)!!

        assertEquals(BaseStationSector(isNr = true, baseStation = 1_347_118, sector = 311, suggested = true), split)
    }

    @Test
    fun theBundledTable_parses_andEveryRowIsUsable() {
        val json = File("src/main/assets/${GnbIdSuggestions.ASSET_NAME}").readText()
        val suggestions = GnbIdSuggestions.fromJson(json)
        val rows = org.json.JSONObject(json).getJSONArray("lengths").length()

        assertTrue(suggestions.lengths.size > 0)
        assertTrue(suggestions.datasetVersion != null)
        // Every row is either a usable length or a mixed network; none is silently dropped
        val mixed = (0 until rows).count { org.json.JSONObject(json).getJSONArray("lengths").getJSONObject(it).optBoolean("mixed") }
        assertEquals(rows, suggestions.lengths.size + mixed)
        assertEquals(24, suggestions.lengths.bitsFor("310-260"))
    }
}
