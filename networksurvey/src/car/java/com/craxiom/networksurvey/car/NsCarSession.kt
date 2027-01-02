package com.craxiom.networksurvey.car

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.car.app.AppManager
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import com.craxiom.networksurvey.constants.NetworkSurveyConstants
import com.craxiom.networksurvey.data.PlmnColorOverrideManager
import com.craxiom.networksurvey.ui.theme.CarMapMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One connection to the car. Owns the map, the position and the survey connection, and ticks once
 * a second for as long as the car stays connected, whether or not the phone is locked.
 */
class NsCarSession : Session(), DefaultLifecycleObserver {
    private var model: CarModel? = null
    private var framesAtLastReport = 0L
    private val preferences by lazy { PreferenceManager.getDefaultSharedPreferences(carContext.applicationContext) }

    /** Redraws the map as soon as Car map is changed on the phone. Preferences only hold it weakly. */
    private val onSettingChanged = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == NetworkSurveyConstants.PROPERTY_CAR_MAP_MODE) model?.renderer?.onThemeChanged()
    }

    /** Whether the app is on the car's screen now, and not behind another app. */
    private val isShown get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val appContext = carContext.applicationContext
        CarLog.event(
            "session: #${CarLog.nextSession()} carApi=${carContext.carAppApiLevel} " +
                    "host=${carContext.hostInfo?.packageName} ${CarLog.phoneState(appContext)}"
        )
        // Loads the operator colors picked on the phone, which only its own screen loads otherwise
        PlmnColorOverrideManager(appContext)
        val renderer = CarMapRenderer(carContext) { CarMapMode.from(preferences).isDark(carContext.isDarkMode) }
        val shared = CarModel(carContext, renderer, CarPositionSource(appContext), CarSurveyConnection(appContext))
        model = shared
        renderer.onMapReady = shared::showTowers
        renderer.onTowerTapped = { id -> shared.tower(id)?.let { CarTowerTaps.open(carContext, shared, it) } }
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        preferences.registerOnSharedPreferenceChangeListener(onSettingChanged)
        shared.position.start()
        shared.survey.bind()

        val screen = CarHomeScreen(carContext, shared)
        shared.onLineChanged = ::refreshScreen
        lifecycleScope.launch { tick(shared) }
        lifecycleScope.launch { watchTowers(shared) }
        if (shared.position.allowed) return screen
        // Home waits underneath, and shows once location is allowed
        carContext.getCarService(ScreenManager::class.java).push(screen)
        return CarMessageScreen.location(carContext)
    }

    /**
     * Android Auto can reopen the app while the phone is still connecting, and the request for a
     * surface then fails without telling the app. A connection that is cut does not say so either,
     * and leaves the app drawing on a surface nobody sees. Without asking again, the map would stay
     * black for the rest of the drive.
     */
    private fun askAgainForSurface(shared: CarModel) {
        if (shared.renderer.hasSurface || !isShown) return
        CarLog.event("surface: none yet, asking again")
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(shared.renderer)
    }

    /**
     * Draws the home screen again, or an open tower list that has something new to show. Every
     * refresh moves the focus of a rotary knob, so the other screens stay as they were opened.
     */
    private fun refreshScreen() {
        val screens = carContext.getCarService(ScreenManager::class.java)
        if (screens.stackSize == 0) return
        val top = screens.top
        if (top is CarHomeScreen || top is CarTowerListScreen && top.isOutdated) top.invalidate()
    }

    /** Moves on once location is allowed, whether from the car's button or in the phone's settings. */
    private fun checkLocationAllowed(shared: CarModel) {
        if (!shared.position.allowed) return
        shared.position.start()
        val screens = carContext.getCarService(ScreenManager::class.java)
        if (screens.stackSize == 0) return // The first tick runs before the first screen is shown
        val top = screens.top
        if (top is CarMessageScreen && top.asksForLocation) top.finish()
    }

    override fun onCarConfigurationChanged(newConfiguration: Configuration) {
        model?.renderer?.onThemeChanged()
    }

    override fun onStart(owner: LifecycleOwner) = CarLog.event("session: shown")

    override fun onStop(owner: LifecycleOwner) {
        CarLog.event("session: hidden")
        model?.renderer?.onHidden()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        CarLog.event("session: destroyed")
        preferences.unregisterOnSharedPreferenceChangeListener(onSettingChanged)
        val shared = model ?: return
        shared.renderer.release()
        shared.position.stop()
        shared.survey.unbind()
    }

    /**
     * Keeps the towers up to date while the app is on the car's screen. The privacy policy promises
     * that no request is made while another app, such as the driver's navigation, has the screen.
     */
    private suspend fun watchTowers(shared: CarModel) {
        while (true) {
            if (isShown) keepGoing("towers") {
                if (shared.refreshTowers()) refreshScreen()
                if (shared.towers.resolveNames()) refreshScreen()
            }
            delay(TOWERS_EVERY_MS)
        }
    }

    private suspend fun tick(shared: CarModel) {
        var second = 0
        while (true) {
            keepGoing("tick") { everySecond(shared, second) }
            delay(TICK_MS)
            second++
        }
    }

    private suspend fun everySecond(shared: CarModel, second: Int) {
        if (second % SURFACE_EVERY_SECONDS == SURFACE_EVERY_SECONDS - 1) askAgainForSurface(shared)
        checkLocationAllowed(shared)
        shared.showPosition()
        shared.renderer.retryStyle()
        shared.renderer.showNotice(shared.notice())
        shared.refreshOperatorNames()
        if (second % TRAIL_EVERY_SECONDS == 0) shared.refreshTrail()
        // The setup can change on the phone at any time, and Start uses it as it is then
        val planChanged = (shared.plan == null || second % SCREEN_EVERY_SECONDS == 0) && shared.refreshPlan()
        if (planChanged || second % SCREEN_EVERY_SECONDS == 0) refreshScreen()
        if (second % REPORT_EVERY_SECONDS != 0) return
        val frames = shared.renderer.frames
        CarLog.event(
            "alive: ${second}s newFrames=${frames - framesAtLastReport} goodFixAge=${shared.position.ageSeconds()}s " +
                    "points=${shared.trailSize} records=${shared.survey.gateway?.counts()?.values?.sum()} " +
                    "service=${CarLog.surveyServiceState(carContext)} ${CarLog.phoneState(carContext)}"
        )
        framesAtLastReport = frames
    }

    /** Runs [work] and carries on after an error, since a crash here would also end a running survey. */
    private suspend fun keepGoing(name: String, work: suspend () -> Unit) = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        CarLog.failure("session: $name failed", e)
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val TOWERS_EVERY_MS = 2_000L
        const val TRAIL_EVERY_SECONDS = 3
        const val SURFACE_EVERY_SECONDS = 2
        const val SCREEN_EVERY_SECONDS = 5
        const val REPORT_EVERY_SECONDS = 30
    }
}
