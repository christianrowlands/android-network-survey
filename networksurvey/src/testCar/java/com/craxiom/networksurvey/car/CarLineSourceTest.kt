package com.craxiom.networksurvey.car

import android.content.RestrictionsManager
import android.location.Location
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.privacy.PrivacyZoneTestGate
import com.craxiom.networksurvey.survey.engine.SurveyFinds
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.engine.SurveyTrail
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import com.craxiom.networksurvey.ui.survey.SurveyServiceGateway
import com.craxiom.networksurvey.util.SignalBuckets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The line the driver sees, from the car's positions and the survey to the map and its key. */
@RunWith(RobolectricTestRunner::class)
class CarLineSourceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)
    private val zone = PrivacyZoneTestGate()
    private val state = MutableStateFlow(SurveyRuntimeState())
    private var points = emptyList<SurveyTrail.Point>()
    private val trail = mock<SurveyTrail> {
        on { segment } doReturn 1
        on { points() } doAnswer { points }
    }
    private val finds = mock<SurveyFinds> { on { trail } doReturn trail }
    private val gateway = mock<SurveyServiceGateway> {
        on { state } doReturn state
        on { finds() } doReturn finds
    }
    private val position = CarPositionSource(context)
    private val sent = ArrayList<List<CarStretch>>()
    private val source = CarLineSource(context, position, { gateway }, CarDriveLine(), zone.gate) { sent += it }
    private var seconds = 0
    private var x = 0.0

    @Before
    fun setUp() {
        preferences.edit(commit = true) { remove(CarLineSource.PREFERENCE_COLOR_BY) }
        shadowOf(context.getSystemService(RestrictionsManager::class.java)).setApplicationRestrictions(Bundle())
    }

    @Test
    fun `a choice this drive lacks falls back, and is kept for the next drive`() {
        choose(SurveyedPointKind.BLUETOOTH)
        state.value = CarTestRoad.surveying(types = setOf(RecordType.WIFI, RecordType.CELLULAR))
        drive(SurveyedPointKind.CELLULAR, SurveyedPointKind.WIFI)
        refresh()

        assertEquals(listOf(SurveyedPointKind.CELLULAR, SurveyedPointKind.WIFI), source.state.kinds)
        assertEquals(SurveyedPointKind.CELLULAR, source.state.colorBy)
        assertEquals(SurveyedPointKind.BLUETOOTH.name, preferences.getString(CarLineSource.PREFERENCE_COLOR_BY, null))
    }

    @Test
    fun `the choices remain after Stop`() {
        state.value = CarTestRoad.surveying(types = setOf(RecordType.WIFI, RecordType.CELLULAR))
        drive(SurveyedPointKind.CELLULAR, SurveyedPointKind.WIFI)
        state.value = SurveyRuntimeState()
        drive()
        refresh()

        assertEquals(listOf(SurveyedPointKind.CELLULAR, SurveyedPointKind.WIFI), source.state.kinds)
        assertTrue(source.size > 0)
    }

    @Test
    fun `a choice shows at once and colors the line by its own readings`() {
        state.value = CarTestRoad.surveying(types = setOf(RecordType.WIFI, RecordType.CELLULAR))
        drive(SurveyedPointKind.CELLULAR, SurveyedPointKind.WIFI)
        refresh()
        var changes = 0
        source.onChanged = { changes++ }

        source.choose(SurveyedPointKind.WIFI)
        assertEquals(SurveyedPointKind.WIFI, source.state.colorBy)
        assertEquals(1, changes)
        refresh()
        assertEquals(setOf(SignalBuckets.WEAK), sent.last().map { it.bucket }.toSet())
        assertFalse(source.state.hasUnread)
    }

    @Test
    fun `a survey of GNSS alone is drawn without a color`() {
        state.value = CarTestRoad.surveying(types = setOf(RecordType.GNSS))
        drive()
        refresh()

        assertEquals(CarLineState(), source.state)
        assertTrue(source.size > 0)
        assertNull(source.state.colorBy)
    }

    @Test
    fun `the map gets the line only when it changed`() {
        state.value = CarTestRoad.surveying()
        refresh()
        assertEquals(0, sent.size)

        drive(SurveyedPointKind.CELLULAR)
        refresh()
        refresh()
        assertEquals(1, sent.size)
    }

    @Test
    fun `nothing is drawn in a privacy zone the survey has not noticed yet`() {
        state.value = CarTestRoad.surveying()
        repeat(20) { fix(PrivacyZoneTestGate.HOME.latitude + it * 0.0001, PrivacyZoneTestGate.HOME.longitude) }
        refresh()

        assertEquals(0, sent.size)
        assertEquals(0, source.size)
    }

    @Test
    fun `the line does not go through a rough guess`() {
        state.value = CarTestRoad.surveying()
        val guess = CarTestRoad.vertex(-400.0, 0.0)
        repeat(5) { fix(guess.latitude, guess.longitude, good = false) }
        drive(SurveyedPointKind.CELLULAR)
        refresh()

        val nearest = sent.last().flatMap { it.vertices }.minOf { guess.metersTo(it) }
        assertTrue("the line comes within $nearest m of the guess", nearest > 350)
    }

    private fun refresh() = runBlocking { source.refresh() }

    private fun choose(kind: SurveyedPointKind) =
        preferences.edit(commit = true) { putString(CarLineSource.PREFERENCE_COLOR_BY, kind.name) }

    /** Half a minute on the road, with a reading of each of [kinds] every 5 seconds. */
    private fun drive(vararg kinds: SurveyedPointKind) = repeat(30) {
        x += 13.0
        val place = CarTestRoad.vertex(x, 0.0)
        fix(place.latitude, place.longitude)
        if (it % 5 == 0) points = points + kinds.map { kind ->
            val bucket = if (kind == SurveyedPointKind.WIFI) SignalBuckets.WEAK else SignalBuckets.GOOD
            SurveyTrail.Point(place.latitude, place.longitude, bucket, System.currentTimeMillis() + seconds * 1_000L, kind.mask, 1)
        }
    }

    /** A fix a second after the last one. The clock stands still, so later ones are in the future. */
    private fun fix(latitude: Double, longitude: Double, good: Boolean = true) {
        seconds++
        position.onFix(Location("test").apply {
            this.latitude = latitude
            this.longitude = longitude
            accuracy = 5f
            speed = 13f
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() + seconds * 1_000_000_000L
        }, good)
    }
}
