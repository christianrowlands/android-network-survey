package com.craxiom.networksurvey.scout

import android.content.Context
import com.craxiom.networksurvey.board.v1.BoardInfo
import com.craxiom.networksurvey.scout.link.ScoutFixtureFiles
import com.craxiom.networksurvey.scout.link.ScoutStreamPosition
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutId
import com.craxiom.networksurvey.scout.model.WifiSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The paired Scout list (keyed by Scout ID) and the Wi-Fi source survive in preferences. */
@RunWith(RobolectricTestRunner::class)
class ScoutStoreTest {
    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("scout-store-test", Context.MODE_PRIVATE)
    private val store = ScoutStore(preferences)
    private val info = BoardInfo.parseFrom(ScoutFixtureFiles.bytes("proto/board_info.bin"))

    @Test
    fun empty_hasNoScoutAndThePhoneAsSource() {
        assertNull(store.pairedScout())
        assertEquals(WifiSource.PHONE, store.wifiSource())
    }

    @Test
    fun pairedScout_roundTripsWithItsIdFromInfo() {
        val scout = PairedScout.from("02:00:5E:00:AB:CD", info, nowMs = 42)
        store.replacePairedScout(scout)

        val read = ScoutStore(preferences).pairedScout()
        assertEquals(scout, read)
        assertEquals(ScoutId("NS-02005E00ABCD"), read?.scoutId)
        assertEquals("NS-ABCD", read?.name)
        assertEquals(listOf(1, 2), read?.bands)
    }

    @Test
    fun replace_keepsOneScoutAndRemoveForgetsIt() {
        store.replacePairedScout(PairedScout.from("02:00:5E:00:AB:CD", info, nowMs = 1))
        val other = PairedScout.from("02:00:5E:00:5C:FA", info.toBuilder().clearBtAddress().setShortId("5CFA").build(), nowMs = 2)
        store.replacePairedScout(other)

        assertEquals(listOf(other), store.pairedScouts())
        assertEquals("NS-02005E005CFA", other.id)
        store.remove(other.scoutId)
        assertTrue(store.pairedScouts().isEmpty())
    }

    @Test
    fun wifiSource_persists() {
        store.setWifiSource(WifiSource.SCOUT)
        assertEquals(WifiSource.SCOUT, ScoutStore(preferences).wifiSource())
    }

    @Test
    fun corruptJson_readsAsNoScout() {
        preferences.edit().putString(ScoutConstants.PREFERENCE_PAIRED_SCOUTS, "{not json").commit()
        assertNull(store.pairedScout())
        preferences.edit().putString(ScoutConstants.PREFERENCE_PAIRED_SCOUTS, "[{\"address\":\"x\"}]").commit()
        assertNull(store.pairedScout())
    }

    @Test
    fun streamPosition_roundTripsPerScoutIncludingHighValues() {
        val id = ScoutId("NS-02005E00ABCD")
        assertNull(store.streamPosition(id))

        store.saveStreamPosition(id, ScoutStreamPosition(0xF00DCAFE.toInt(), 0xFFFF_FFF0L))
        store.saveStreamPosition(ScoutId("NS-02005E005CFA"), ScoutStreamPosition(1, 2))

        assertEquals(ScoutStreamPosition(0xF00DCAFE.toInt(), 0xFFFF_FFF0L), ScoutStore(preferences).streamPosition(id))
        store.removeStreamPosition(id)
        assertNull(store.streamPosition(id))
        assertEquals(ScoutStreamPosition(1, 2), store.streamPosition(ScoutId("NS-02005E005CFA")))
    }

    @Test
    fun streamPosition_corruptReadsAsNone() {
        val id = ScoutId("NS-02005E00ABCD")
        for (bad in listOf("", "zz:1", "0:5", "5eed1234", "5eed1234:-1", "5eed1234:99999999999")) {
            preferences.edit().putString(ScoutConstants.PREFERENCE_STREAM_POSITION_PREFIX + id.value, bad).commit()
            assertNull(bad, store.streamPosition(id))
        }
    }

    @Test
    fun streamPosition_keepsTheRangesConsumedAboveThrough() {
        val id = ScoutId("NS-02005E00ABCD")
        val position = ScoutStreamPosition(0x5EED1234, 1000, listOf(1400L..1404L, 1500L..0xFFFF_FFFFL))
        store.saveStreamPosition(id, position)

        assertEquals(position, ScoutStore(preferences).streamPosition(id))
    }

    @Test
    fun streamPosition_withBadRangesKeepsThroughAndDropsTheRanges() {
        val id = ScoutId("NS-02005E00ABCD")
        for (bad in listOf("5eed1234:1000:900-950", "5eed1234:1000:1400-1300", "5eed1234:1000:1400-1404,1402-1410", "5eed1234:1000:x-y")) {
            preferences.edit().putString(ScoutConstants.PREFERENCE_STREAM_POSITION_PREFIX + id.value, bad).commit()
            assertEquals(bad, ScoutStreamPosition(0x5EED1234, 1000), store.streamPosition(id))
        }
    }
}
