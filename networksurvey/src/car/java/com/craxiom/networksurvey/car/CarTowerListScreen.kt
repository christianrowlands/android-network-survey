package com.craxiom.networksurvey.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import com.craxiom.networksurvey.R

/** The nearest towers, as they were when the screen opened. */
class CarTowerListScreen(carContext: CarContext, private val model: CarModel) : Screen(carContext) {
    private val openedAt = model.position.latest

    // Sorted again, since the car may have moved since the towers were last put in order
    private val towers = model.towers.towers.sortedBy { tower -> openedAt?.let(tower::metersFrom) ?: 0.0 }.take(
        carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
    )

    override fun onGetTemplate(): Template {
        val rows = ItemList.Builder()
        towers.forEach { tower -> rows.addItem(row(tower)) }
        val list = ListTemplate.Builder()
            .setHeader(Header.Builder().setTitle(carContext.getString(R.string.car_list_title)).setStartHeaderAction(Action.BACK).build())
            .setSingleList(rows.build())
            .build()
        return CarTemplates.withMap(carContext, model.renderer, list)
    }

    private fun row(tower: CarTower): Row {
        val row = Row.Builder().setTitle(model.towers.operatorName(tower))
            .setImage(
                CarTemplates.icon(CarMapIcons.tower(carContext, tower, CarHomeScreen.ROW_IMAGE_PX, ring = false)), Row.IMAGE_TYPE_LARGE
            )
            .setBrowsable(true)
            .setOnClickListener { screenManager.push(CarTowerDetailsScreen(carContext, model, tower)) }
        openedAt?.let { row.addText(CarTemplates.distance(carContext, tower.metersFrom(it), technologyNames(carContext, tower))) }
        return row.build()
    }

    companion object {
        /** "LTE, 5G", with 5G under the name drivers know. */
        fun technologyNames(carContext: CarContext, tower: CarTower): String =
            tower.technologies.sorted().joinToString { if (it == CarTowerSites.RADIO_NR) carContext.getString(R.string.car_technology_5g) else it }
    }
}
