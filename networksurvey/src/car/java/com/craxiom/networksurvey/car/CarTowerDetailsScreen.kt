package com.craxiom.networksurvey.car

import android.content.Intent
import android.net.Uri
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.HostException
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.craxiom.networksurvey.R
import java.util.Locale

/** One tower: who runs it, how far it is, and a button that opens directions in the driver's own app. */
class CarTowerDetailsScreen(
    carContext: CarContext,
    private val model: CarModel,
    val tower: CarTower,
) : Screen(carContext), DefaultLifecycleObserver {

    /** Kept as it was when the screen opened: a new title counts against the car's limit of screens. */
    private val operator = model.towers.operatorName(tower)

    init {
        lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        model.select(tower)
        model.renderer.frame(listOf(tower))
    }

    override fun onStop(owner: LifecycleOwner) = model.select(null)

    override fun onGetTemplate(): Template {
        val about = Row.Builder().setTitle(carContext.getString(R.string.car_tower_title))
            .setImage(
                CarTemplates.icon(CarMapIcons.tower(carContext, tower, CarHomeScreen.ROW_IMAGE_PX, ring = false)), Row.IMAGE_TYPE_LARGE
            )
        val technologies = CarTowerListScreen.technologyNames(carContext, tower)
        val location = model.position.latest
        about.addText(
            if (location == null) technologies
            else CarTemplates.distance(carContext, tower.metersFrom(location), technologies)
        )
        val estimate = Row.Builder()
            .setTitle(carContext.getString(R.string.car_tower_estimate_title))
            .addText(carContext.getString(R.string.car_tower_estimate_text))
            .build()
        val navigate = Action.Builder()
            .setTitle(carContext.getString(R.string.car_navigate))
            .setIcon(CarTemplates.icon(carContext, R.drawable.ic_car_directions))
            .setBackgroundColor(CarColor.PRIMARY)
            .setFlags(Action.FLAG_PRIMARY)
            .setOnClickListener(::navigate)
            .build()
        val pane = PaneTemplate.Builder(Pane.Builder().addRow(about.build()).addRow(estimate).addAction(navigate).build())
            .setHeader(
                Header.Builder().setTitle(operator).setStartHeaderAction(Action.BACK).build()
            )
            .build()
        return CarTemplates.withMap(carContext, model.renderer, pane)
    }

    private fun navigate() {
        val road = model.renderer.roadNear(tower)
        if (road == null) {
            // The map may have been moved away, or its roads may still be loading
            val certain = model.renderer.showsRoadsAround(tower)
            CarLog.event("navigate: no road near the tower, certain=$certain")
            if (!certain) model.renderer.frame(listOf(tower))
            toast(if (certain) R.string.car_navigate_no_road else R.string.car_navigate_map_loading)
            return
        }
        CarLog.event("navigate: ${tower.metersFrom(road.latitude, road.longitude).toInt()} m from the tower")
        val destination = Uri.parse("geo:%.6f,%.6f".format(Locale.US, road.latitude, road.longitude))
        try {
            carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, destination))
        } catch (e: HostException) {
            CarLog.failure("navigate: refused", e)
            toast(R.string.car_navigate_failed)
        }
    }

    private fun toast(message: Int) =
        CarToast.makeText(carContext, carContext.getString(message), CarToast.LENGTH_LONG).show()
}
