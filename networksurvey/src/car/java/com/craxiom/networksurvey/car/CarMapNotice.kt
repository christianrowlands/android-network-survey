package com.craxiom.networksurvey.car

import com.craxiom.networksurvey.R

/** Why the map or the tower list is empty, or missing something, in the order a driver should hear it. */
enum class CarMapNotice(val title: Int, val detail: Int? = null) {
    LOCATION_NOT_ALLOWED(R.string.car_notice_not_allowed, R.string.car_notice_not_allowed_detail),
    LOCATION_OFF(R.string.survey_location_off, R.string.car_notice_location_off_detail),
    NO_POSITION(R.string.car_notice_no_position),
    NO_MAP(R.string.survey_status_waiting_for_internet, R.string.car_notice_no_map_detail),
    NO_TOWERS(R.string.car_notice_no_towers);

    companion object {
        /** @param mapMissing true when the map has been trying to load for longer than usual */
        fun of(allowed: Boolean, turnedOn: Boolean, hasPosition: Boolean, mapMissing: Boolean, towersFailed: Boolean): CarMapNotice? = when {
            !allowed -> LOCATION_NOT_ALLOWED
            !turnedOn -> LOCATION_OFF
            !hasPosition -> NO_POSITION
            mapMissing -> NO_MAP
            towersFailed -> NO_TOWERS
            else -> null
        }
    }
}
