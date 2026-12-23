package com.craxiom.networksurvey.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import com.craxiom.networksurvey.R
import com.craxiom.networksurvey.ui.cellular.model.SurveyedPointKind

/**
 * Picks the signal that colors the survey line, then goes back to the map.
 *
 * @param line what the line can be colored by, as it was when the screen opened, so the rows never change
 */
class CarColorScreen(
    carContext: CarContext,
    private val renderer: CarMapRenderer,
    private val line: CarLineState,
    private val onChosen: (SurveyedPointKind) -> Unit,
) : Screen(carContext) {

    override fun onGetTemplate(): Template {
        val rows = ItemList.Builder()
        line.kinds.forEach { kind ->
            val row = Row.Builder().setTitle(carContext.getString(kind.carTitle)).addText(carContext.getString(kind.carExplanation))
            if (kind == line.colorBy && line.hasUnread) row.addText(carContext.getString(R.string.car_color_dashed))
            rows.addItem(row.build())
        }
        rows.setSelectedIndex(line.kinds.indexOf(line.colorBy).coerceAtLeast(0)).setOnSelectedListener { index ->
            onChosen(line.kinds[index])
            finish()
        }
        val list = ListTemplate.Builder()
            .setHeader(Header.Builder().setTitle(carContext.getString(R.string.car_color_title)).setStartHeaderAction(Action.BACK).build())
            .setSingleList(rows.build())
            .build()
        return CarTemplates.withMap(carContext, renderer, list)
    }
}
