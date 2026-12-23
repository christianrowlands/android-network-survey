package com.craxiom.networksurvey.car

import androidx.car.app.CarContext
import androidx.car.app.ScreenManager

/** Opens a tower that was tapped on the map, from whichever screen is showing. */
object CarTowerTaps {
    /**
     * Opens on top of the tower list, so Back returns to it. From anywhere else it goes back to the
     * home screen first, so tapping one tower after another never runs into the car's limit of screens.
     */
    fun open(carContext: CarContext, model: CarModel, tower: CarTower) {
        val screens = carContext.getCarService(ScreenManager::class.java)
        when (val top = screens.top) {
            is CarMessageScreen -> return
            is CarTowerDetailsScreen -> if (top.tower.id == tower.id) return else screens.popToRoot()
            is CarTowerListScreen -> Unit
            else -> screens.popToRoot()
        }
        screens.push(CarTowerDetailsScreen(carContext, model, tower))
    }
}
