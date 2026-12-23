package com.craxiom.networksurvey.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import com.craxiom.networksurvey.R

/**
 * A full screen message with one or two buttons. The [primary] button is the one to expect people
 * to tap. Both close the screen unless their action does.
 */
class CarMessageScreen private constructor(
    carContext: CarContext,
    private val title: Int,
    private val message: Int,
    private val primary: Button,
    private val secondary: Button? = null,
    val asksForLocation: Boolean = false,
) : Screen(carContext) {

    private class Button(val label: Int, val onClick: (CarMessageScreen) -> Unit)

    override fun onGetTemplate(): Template {
        val template = MessageTemplate.Builder(carContext.getString(message))
            .setHeader(Header.Builder().setTitle(carContext.getString(title)).setStartHeaderAction(Action.APP_ICON).build())
            .addAction(action(primary, Action.FLAG_PRIMARY))
        secondary?.let { template.addAction(action(it, 0)) }
        return template.build()
    }

    private fun action(button: Button, flags: Int): Action {
        return Action.Builder()
            .setTitle(carContext.getString(button.label))
            .setFlags(flags)
            .setOnClickListener { button.onClick(this) }
            .build()
    }

    companion object {
        /**
         * Sends the driver to the phone app to allow location. The car can't open the request itself:
         * Android blocks an app that isn't visible on the phone from starting a screen there. The
         * session closes this once location is allowed.
         */
        fun location(carContext: CarContext) = CarMessageScreen(
            carContext, R.string.car_location_title, R.string.car_location_message,
            Button(R.string.car_not_now) { it.finish() },
            asksForLocation = true
        )

        /** Offers log files when nothing the survey is set to send to can receive it. */
        fun saveOnPhone(carContext: CarContext, onSave: () -> Unit) = CarMessageScreen(
            carContext, R.string.car_save_title, R.string.car_save_message,
            Button(R.string.car_save_start) { screen ->
                onSave()
                screen.finish()
            },
            Button(R.string.car_not_now) { it.finish() }
        )

        fun startFailed(carContext: CarContext) = CarMessageScreen(
            carContext, R.string.car_start_failed_title, R.string.car_start_failed_message,
            Button(R.string.car_ok) { it.finish() }
        )
    }
}
