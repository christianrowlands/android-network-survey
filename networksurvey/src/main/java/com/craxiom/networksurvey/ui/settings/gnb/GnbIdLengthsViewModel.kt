package com.craxiom.networksurvey.ui.settings.gnb

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.craxiom.networksurvey.data.GnbIdLengthStore
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.model.GnbIdSuggestions
import kotlinx.coroutines.flow.StateFlow

/**
 * Backs the 5G gNB ID lengths page and the gNB ID length sheet: the lengths the user set, the
 * bundled suggestions and whether they are on, and the changes the user makes to them.
 */
class GnbIdLengthsViewModel(application: Application) : AndroidViewModel(application) {

    /** The lengths the user set. */
    val lengths: StateFlow<GnbIdLengths> = GnbIdLengthStore.lengths(application)

    /** The lengths NCIs are split with: the user's, over the suggestions while they are on. */
    val effectiveLengths: StateFlow<GnbIdLengths> = GnbIdLengthStore.effectiveLengths(application)

    /** Whether the suggested lengths are on. */
    val useSuggestions: StateFlow<Boolean> = GnbIdLengthStore.useSuggestions(application)

    /** The bundled suggestions, whether or not they are on. */
    val suggestions: GnbIdSuggestions = GnbIdLengthStore.suggestions(application)

    /** @return False when the network is new and the list is full. */
    fun set(mcc: String, mnc: String, gnbIdBits: Int): Boolean = GnbIdLengthStore.set(getApplication(), mcc, mnc, gnbIdBits)

    fun remove(mcc: String, mnc: String) = GnbIdLengthStore.remove(getApplication(), mcc, mnc)

    fun clearAll() = GnbIdLengthStore.clearAll(getApplication())

    fun setUseSuggestions(enabled: Boolean) = GnbIdLengthStore.setUseSuggestions(getApplication(), enabled)
}
