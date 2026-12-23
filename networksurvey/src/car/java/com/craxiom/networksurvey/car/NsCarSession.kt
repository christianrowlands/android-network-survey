package com.craxiom.networksurvey.car

import android.content.Intent
import android.content.res.Configuration
import androidx.car.app.AppManager
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.craxiom.networksurvey.data.PlmnColorOverrideManager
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
        val renderer = CarMapRenderer(carContext) { carContext.isDarkMode }
        val shared = CarModel(carContext, renderer, CarPositionSource(appContext), CarSurveyConnection(appContext))
        model = shared
        renderer.onMapReady = shared::showTowers
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        shared.position.start()
        shared.survey.bind()

        val screen = CarHomeScreen(carContext, shared)
        lifecycleScope.launch { tick(shared, screen) }
        lifecycleScope.launch { watchTowers(shared, screen) }
        if (shared.position.allowed) return screen
        // Home waits underneath, and shows once location is allowed
        carContext.getCarService(ScreenManager::class.java).push(screen)
        return CarMessageScreen.location(carContext)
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
        model?.renderer?.applyStyle()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        CarLog.event("session: destroyed")
        val shared = model ?: return
        shared.renderer.release()
        shared.position.stop()
        shared.survey.unbind()
    }

    private suspend fun watchTowers(shared: CarModel, screen: CarHomeScreen) {
        while (true) {
            keepGoing("towers") {
                if (shared.refreshTowers()) screen.invalidate()
                if (shared.towers.resolveNames()) screen.invalidate()
            }
            delay(TOWERS_EVERY_MS)
        }
    }

    private suspend fun tick(shared: CarModel, screen: CarHomeScreen) {
        var second = 0
        while (true) {
            keepGoing("tick") { everySecond(shared, screen, second) }
            delay(TICK_MS)
            second++
        }
    }

    private suspend fun everySecond(shared: CarModel, screen: CarHomeScreen, second: Int) {
        checkLocationAllowed(shared)
        shared.showPosition()
        shared.renderer.retryStyle()
        if (second % TRAIL_EVERY_SECONDS == 0) shared.refreshTrail()
        if (second % SCREEN_EVERY_SECONDS == 0) screen.invalidate()
        if (second % REPORT_EVERY_SECONDS != 0) return
        val frames = shared.renderer.frames
        CarLog.event(
            "alive: ${second}s newFrames=${frames - framesAtLastReport} fixAge=${shared.position.ageSeconds()}s " +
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
        const val SCREEN_EVERY_SECONDS = 5
        const val REPORT_EVERY_SECONDS = 30
    }
}
