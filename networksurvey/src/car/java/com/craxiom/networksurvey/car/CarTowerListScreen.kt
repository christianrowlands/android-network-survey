package com.craxiom.networksurvey.car

import android.location.Location
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.craxiom.networksurvey.R

/**
 * The nearest towers, as they were when the first of them arrived. Each row has the number of its
 * marker, and the map shows only these towers while the list is open.
 */
class CarTowerListScreen(carContext: CarContext, private val model: CarModel) : Screen(carContext), DefaultLifecycleObserver {
    private var towers: List<CarTower> = emptyList()
    private var openedAt: Location? = null
    private var titles: List<String> = emptyList()
    private var templates = 0

    /** What an empty list last said, or null while it has towers. */
    private var saidEmpty: Int? = null

    /** True when drawing this screen again would change what it shows. */
    val isOutdated: Boolean
        get() = if (towers.isEmpty()) model.towers.towers.isNotEmpty() && model.position.latest != null || emptyText() != saidEmpty
        else templates < MAX_TEMPLATES && namesNow() != titles

    init {
        lifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) {
        if (towers.isNotEmpty()) model.openList(towers)
    }

    override fun onStop(owner: LifecycleOwner) = model.closeList()

    override fun onGetTemplate(): Template {
        if (towers.isEmpty()) load()
        nameRows()
        saidEmpty = emptyText().takeIf { towers.isEmpty() }
        val rows = ItemList.Builder().setNoItemsMessage(carContext.getString(emptyText()))
        towers.forEachIndexed { index, tower -> rows.addItem(row(index, tower)) }
        val list = ListTemplate.Builder()
            .setHeader(Header.Builder().setTitle(carContext.getString(R.string.car_list_title)).setStartHeaderAction(Action.BACK).build())
            .setSingleList(rows.build())
            .build()
        return CarTemplates.withMap(carContext, model.renderer, list)
    }

    private fun load() {
        val location = model.position.latest ?: return
        val limit = carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        // Sorted again, since the car may have moved since the towers were last put in order
        towers = model.towers.towers.sortedBy { it.metersFrom(location) }.take(limit.coerceAtMost(MAX_ROWS))
        openedAt = location
        if (towers.isNotEmpty()) model.openList(towers)
    }

    /**
     * Names the rows. A change of names counts against the car's limit of five templates, so names
     * that arrive after [MAX_TEMPLATES] wait until the list is opened again.
     */
    private fun nameRows() {
        val names = namesNow()
        if (templates > 0 && (names == titles || (templates >= MAX_TEMPLATES && names.size == titles.size))) return
        titles = names
        templates++
    }

    private fun namesNow(): List<String> = towers.map(model.towers::operatorName)

    private fun emptyText(): Int = model.notice(mapMissing = false)?.title
        ?: if (model.towers.loaded) R.string.car_towers_none else R.string.car_towers_loading

    private fun row(index: Int, tower: CarTower): Row {
        val row = Row.Builder().setTitle(titles[index])
            .setImage(CarTemplates.icon(CarMapIcons.numbered(tower, index + 1, CarHomeScreen.ROW_IMAGE_PX)), Row.IMAGE_TYPE_LARGE)
            .setBrowsable(true)
            .setOnClickListener { screenManager.push(CarTowerDetailsScreen(carContext, model, tower)) }
        openedAt?.let { row.addText(CarTemplates.distance(carContext, tower.metersFrom(it), technologyNames(carContext, tower))) }
        return row.build()
    }

    companion object {
        /** More numbers than this pile up on the map. */
        private const val MAX_ROWS = 6

        /** Leaves room for the home screen before this one and a tower's details after it. */
        private const val MAX_TEMPLATES = 3

        /** "LTE, 5G", with 5G under the name drivers know. */
        fun technologyNames(carContext: CarContext, tower: CarTower): String =
            tower.technologies.sorted().joinToString { if (it == CarTowerSites.RADIO_NR) carContext.getString(R.string.car_technology_5g) else it }
    }
}
