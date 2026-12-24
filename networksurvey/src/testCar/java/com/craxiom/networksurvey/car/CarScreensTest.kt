package com.craxiom.networksurvey.car

import android.location.Location
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.testing.ScreenController
import androidx.car.app.testing.TestCarContext
import androidx.car.app.testing.TestScreenManager
import androidx.lifecycle.Lifecycle
import com.craxiom.networksurvey.survey.engine.DestinationRuntime
import com.craxiom.networksurvey.survey.engine.SurveyPlan
import com.craxiom.networksurvey.survey.engine.SurveyFinds
import com.craxiom.networksurvey.survey.engine.SurveyRuntimeState
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.model.SurveySetup
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind
import com.craxiom.networksurvey.ui.survey.SurveyServiceGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What each car screen offers, and how it moves the map. */
@RunWith(RobolectricTestRunner::class)
class CarScreensTest {
    private val carContext = TestCarContext.createCarContext(RuntimeEnvironment.getApplication())
    private val screens = carContext.getCarService(TestScreenManager::class.java)
    private val renderer = mock<CarMapRenderer>()
    private val here = Location("test").apply { latitude = 35.0; longitude = -80.0 }
    private val state = MutableStateFlow(SurveyRuntimeState())
    private val gateway = mock<SurveyServiceGateway> {
        on { state } doReturn state
        on { counts() } doReturn mapOf(RecordType.WIFI to 12L)
    }
    private val finds = mock<SurveyFinds> { on { uniqueCounts() } doReturn mapOf(RecordType.WIFI to 840L, RecordType.CELLULAR to 1L) }
    private val setup = SurveySetup.custom(setOf(RecordType.CELLULAR, RecordType.WIFI), setOf(Destination.LOG_FILES))
    private val survey = mock<CarSurveyConnection>()
    private val position = mock<CarPositionSource>()
    private val source = mock<CarTowerSource>()
    private val model = CarModel(carContext, renderer, position, survey, source)
    private val near = tower("near", 35.001)
    private val far = tower("far", 35.01)

    @Before
    fun setUp() {
        whenever(survey.gateway) doReturn gateway
        whenever(position.allowed) doReturn true
        whenever(position.turnedOn) doReturn true
        whenever(position.latest) doReturn here
        whenever(position.known) doReturn true
        whenever(source.towers) doReturn listOf(far, near)
        whenever(source.operatorName(any())) doReturn "Unknown provider"
        runBlocking {
            whenever(survey.plan()) doReturn SurveyPlan(setup, setup.recordTypes, setup.destinations)
            model.refreshPlan()
        }
        carContext.lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
    }

    @Test
    fun `home is one row without a header`() {
        val list = list(home())

        assertNull(list.header)
        assertEquals("Survey", list.rows.single().title.toString())
    }

    @Test
    fun `a stopped survey says what Start records and where it goes`() =
        assertEquals(listOf("Cellular, Wi-Fi", "To Log files"), list(home()).rows.single().texts.map { it.toString() })

    @Test
    fun `a running survey says so, with its counts`() {
        state.value = SurveyRuntimeState(mapOf(Destination.LOG_FILES to DestinationRuntime(setOf(RecordType.WIFI))))

        whenever(gateway.finds()) doReturn finds
        assertEquals(listOf("Surveying", "840 Wi-Fi"), list(home()).rows.single().texts.map { it.toString() })
    }

    @Test
    fun `a survey of cells and Wi-Fi counts both`() {
        whenever(gateway.finds()) doReturn finds
        state.value = SurveyRuntimeState(mapOf(Destination.LOG_FILES to DestinationRuntime(setOf(RecordType.WIFI, RecordType.CELLULAR))))

        assertEquals("840 Wi-Fi · 1 cell", list(home()).rows.single().texts.last().toString())
    }

    @Test
    fun `a service that is not connected promises nothing`() {
        whenever(survey.gateway) doReturn null

        assertEquals(listOf("Status unknown"), list(home()).rows.single().texts.map { it.toString() })
    }

    @Test
    fun `the color button says what the line shows, and is there only with a color`() {
        fun titles(vararg kinds: SurveyedPointKind) = actions(CarLineState(kinds.toList(), kinds.firstOrNull())).map { it.title.toString() }

        assertEquals(listOf("Towers"), titles())
        assertEquals(listOf("Wi-Fi", "Towers"), titles(SurveyedPointKind.WIFI))
        assertEquals(listOf("Wi-Fi", "Towers"), titles(SurveyedPointKind.WIFI, SurveyedPointKind.CELLULAR))
    }

    @Test
    fun `both buttons have an icon and never fade`() {
        val both = actions(CarLineState(SurveyedPointKind.entries, SurveyedPointKind.CELLULAR))

        assertEquals(2, both.size)
        both.forEach { assertTrue(it.icon != null && it.staysVisible) }
    }

    @Test
    fun `the car sends touch, and only the position button never fades`() {
        val buttons = CarTemplates.mapButtons(carContext, renderer).actionList

        assertEquals(4, buttons.size)
        assertEquals(Action.PAN, buttons.first())
        assertEquals(listOf(false, false, false, true), buttons.map { it.staysVisible })
    }

    @Test
    fun `the color list marks the current choice and closes on a pick`() {
        home()
        var chosen: SurveyedPointKind? = null
        val line = CarLineState(listOf(SurveyedPointKind.CELLULAR, SurveyedPointKind.BLUETOOTH), SurveyedPointKind.BLUETOOTH)
        val screen = CarColorScreen(carContext, renderer, line) { chosen = it }
        screens.push(screen)
        val list = list(screen)

        assertEquals("Color the line by", list.header?.title.toString())
        assertEquals(listOf("Cellular signal", "Strongest Bluetooth"), list.rows.map { it.title.toString() })
        assertEquals("The cell your phone uses", list.rows.first().texts.single().toString())
        assertEquals(1, list.singleList!!.selectedIndex)

        list.singleList!!.onSelectedDelegate!!.sendSelected(0, mock())
        assertEquals(SurveyedPointKind.CELLULAR, chosen)
        assertTrue(screens.top is CarHomeScreen)
        verify(renderer, never()).recenter()
        verify(renderer, never()).frame(any())
    }

    @Test
    fun `the color list explains a dashed line, only when there is one`() {
        fun texts(hasUnread: Boolean) = list(CarColorScreen(carContext, renderer, CarLineState(SurveyedPointKind.entries, SurveyedPointKind.WIFI, hasUnread)) {})
            .rows.map { row -> row.texts.map { it.toString() } }

        assertTrue(texts(hasUnread = false).all { it.size == 1 })
        assertEquals(listOf("Strongest network at each place", "Dashed where there was no reading"), texts(hasUnread = true)[1])
        assertEquals(listOf(1, 2, 1), texts(hasUnread = true).map { it.size })
    }

    @Test
    fun `the tower list is nearest first, and the map shows the same towers`() {
        home()
        val screen = CarTowerListScreen(carContext, model)
        screens.push(screen)

        assertEquals(2, list(screen).rows.size)
        verify(renderer, atLeastOnce()).frame(listOf(near, far))
        verify(renderer, atLeastOnce()).showTowers(CarTowerMarks(listOf(near, far), numbered = true), here)
    }

    @Test
    fun `an empty tower list says why`() {
        fun message() = list(CarTowerListScreen(carContext, model)).singleList!!.noItemsMessage.toString()
        whenever(source.towers) doReturn emptyList()

        assertEquals("Looking for towers", message())
        whenever(source.loaded) doReturn true
        assertEquals("No towers found nearby", message())
        whenever(source.failed) doReturn true
        assertEquals("Can't load towers, retrying", message())
        whenever(position.known) doReturn false
        assertEquals("Finding your location", message())
        whenever(position.turnedOn) doReturn false
        assertEquals("Location is off", message())
    }

    @Test
    fun `operator names that arrive late change the rows only once`() {
        val screen = CarTowerListScreen(carContext, model)
        whenever(source.towers) doReturn emptyList()
        list(screen)
        whenever(source.towers) doReturn listOf(near)
        val titles = listOf("Unknown provider", "T-Mobile", "Another name").map { name ->
            whenever(source.operatorName(any())) doReturn name
            list(screen).rows.single().title.toString()
        }

        assertEquals(listOf("Unknown provider", "T-Mobile", "T-Mobile"), titles)
    }

    @Test
    fun `an open list is drawn again only when it has something new to show`() {
        val screen = CarTowerListScreen(carContext, model)
        whenever(source.towers) doReturn emptyList()
        list(screen)
        assertFalse(screen.isOutdated)

        whenever(source.failed) doReturn true
        assertTrue("the reason changed", screen.isOutdated)
        list(screen)
        assertFalse(screen.isOutdated)

        whenever(source.towers) doReturn listOf(near)
        assertTrue("towers arrived", screen.isOutdated)
        list(screen)
        assertFalse(screen.isOutdated)

        whenever(source.operatorName(any())) doReturn "T-Mobile"
        assertTrue("a name arrived", screen.isOutdated)
        list(screen)
        assertFalse(screen.isOutdated)
    }

    @Test
    fun `a tapped tower opens over the home screen, and a second one replaces it`() {
        home()
        CarTowerTaps.open(carContext, model, near)
        CarTowerTaps.open(carContext, model, near)
        assertEquals(2, screens.stackSize)

        clearInvocations(renderer)
        CarTowerTaps.open(carContext, model, far)
        assertEquals(2, screens.stackSize)
        assertEquals("far", (screens.top as CarTowerDetailsScreen).tower.id)
        inOrder(renderer) {
            verify(renderer).closeFrame()
            verify(renderer).frame(listOf(far))
        }
    }

    @Test
    fun `a tower tapped with the list open goes on top of the list`() {
        home()
        val list = CarTowerListScreen(carContext, model)
        screens.push(list)
        CarTowerTaps.open(carContext, model, near)
        assertEquals(3, screens.stackSize)

        screens.pop()
        assertEquals(list, screens.top)
    }

    private fun home(): Screen = CarHomeScreen(carContext, model).also { ScreenController(it).moveToState(Lifecycle.State.RESUMED) }

    private fun list(screen: Screen) = (screen.onGetTemplate() as MapWithContentTemplate).contentTemplate as ListTemplate

    private fun actions(line: CarLineState) = CarTemplates.homeActions(carContext, line, {}, {}).actionList

    private val ActionStrip.actionList: List<Action> get() = actions.filterIsInstance<Action>()
    private val Action.staysVisible: Boolean get() = flags and Action.FLAG_IS_PERSISTENT != 0
    private val ListTemplate.rows: List<Row> get() = singleList!!.items.filterIsInstance<Row>()

    private fun tower(id: String, latitude: Double) =
        CarTower(id, "310", "260", latitude, -80.0, setOf("LTE"), cellCount = 3, samples = 50)
}
