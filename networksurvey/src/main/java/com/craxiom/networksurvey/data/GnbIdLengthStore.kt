package com.craxiom.networksurvey.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.craxiom.networksurvey.ui.cellular.model.GnbIdLengths
import com.craxiom.networksurvey.ui.cellular.model.GnbIdSuggestions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * Keeps the gNB ID length the user set for each network, as JSON in its own SharedPreferences
 * file, and whether the app also uses the lengths it suggests (the table bundled with the app,
 * [GnbIdSuggestions]). One process-wide copy, read on first use, so every screen that splits an NCI
 * sees a change as soon as it is made.
 *
 * Screens that split an NCI read [effectiveLengths]: the user's lengths over the suggestions while
 * suggestions are on, so a length the user set always wins. The lengths stay display only: no
 * length, gNB ID or sector is written to a survey record.
 */
object GnbIdLengthStore {

    private const val PREF_NAME = "network_survey_gnb_id_lengths"
    private const val KEY_LENGTHS = "lengths_json"
    private const val KEY_USE_SUGGESTIONS = "use_suggestions"

    /** The most networks that can have a length. */
    const val MAX_ENTRIES = 50

    /** Whether suggestions are on until the user turns them off. */
    const val DEFAULT_USE_SUGGESTIONS = true

    private val userState = MutableStateFlow(GnbIdLengths.NONE)
    private val useSuggestionsState = MutableStateFlow(DEFAULT_USE_SUGGESTIONS)
    private val effectiveState = MutableStateFlow(GnbIdLengths.NONE)

    @Volatile
    private var suggestions = GnbIdSuggestions.NONE

    @Volatile
    private var preferences: SharedPreferences? = null

    /** @return The lengths the user set, loaded from storage the first time. */
    fun lengths(context: Context): StateFlow<GnbIdLengths> {
        preferences(context)
        return userState.asStateFlow()
    }

    /** @return The lengths to split NCIs with: the user's, over the suggestions while they are on. */
    fun effectiveLengths(context: Context): StateFlow<GnbIdLengths> {
        preferences(context)
        return effectiveState.asStateFlow()
    }

    /** @return Whether the app uses the lengths it suggests. */
    fun useSuggestions(context: Context): StateFlow<Boolean> {
        preferences(context)
        return useSuggestionsState.asStateFlow()
    }

    /** @return The bundled suggestions, whether or not they are on. */
    fun suggestions(context: Context): GnbIdSuggestions {
        preferences(context)
        return suggestions
    }

    /** Turns the suggested lengths on or off. The lengths the user set are not touched. */
    @Synchronized
    fun setUseSuggestions(context: Context, enabled: Boolean) {
        preferences(context).edit { putBoolean(KEY_USE_SUGGESTIONS, enabled) }
        useSuggestionsState.value = enabled
        publishEffective()
    }

    /**
     * Sets the network's gNB ID length, replacing any it had (at any MNC width).
     *
     * @return False when the network is new and [MAX_ENTRIES] networks already have one.
     */
    @Synchronized
    fun set(context: Context, mcc: String, mnc: String, gnbIdBits: Int): Boolean {
        val preferences = preferences(context)
        val current = userState.value
        if (!current.contains(mcc, mnc) && current.size >= MAX_ENTRIES) {
            Timber.w("Cannot add a gNB ID length: the maximum of %d is reached", MAX_ENTRIES)
            return false
        }
        // The new spelling replaces the old one, so the list shows what the user last typed
        save(preferences, current.without(mcc, mnc).with(mcc, mnc, gnbIdBits))
        return true
    }

    /** Removes the network's gNB ID length, so its NCIs are split by the suggestion, if any, or not at all. */
    @Synchronized
    fun remove(context: Context, mcc: String, mnc: String) {
        save(preferences(context), userState.value.without(mcc, mnc))
    }

    /** Removes every network's gNB ID length. Suggestions stay as they are. */
    @Synchronized
    fun clearAll(context: Context) {
        save(preferences(context), GnbIdLengths.NONE)
    }

    @Synchronized
    private fun preferences(context: Context): SharedPreferences =
        preferences ?: context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).also {
            suggestions = loadSuggestions(context.applicationContext)
            userState.value = load(it)
            useSuggestionsState.value = it.getBoolean(KEY_USE_SUGGESTIONS, DEFAULT_USE_SUGGESTIONS)
            publishEffective()
            preferences = it
        }

    private fun load(preferences: SharedPreferences): GnbIdLengths {
        val json = preferences.getString(KEY_LENGTHS, null) ?: return GnbIdLengths.NONE
        return try {
            GnbIdLengths.fromJson(json)
        } catch (e: Exception) {
            Timber.e(e, "Failed to parse the gNB ID lengths")
            GnbIdLengths.NONE
        }
    }

    private fun loadSuggestions(context: Context): GnbIdSuggestions = try {
        val json = context.assets.open(GnbIdSuggestions.ASSET_NAME).bufferedReader().use { it.readText() }
        GnbIdSuggestions.fromJson(json)
    } catch (e: Exception) {
        Timber.e(e, "Failed to load the suggested gNB ID lengths")
        GnbIdSuggestions.NONE
    }

    private fun save(preferences: SharedPreferences, lengths: GnbIdLengths) {
        preferences.edit { putString(KEY_LENGTHS, lengths.toJson()) }
        userState.value = lengths
        publishEffective()
    }

    private fun publishEffective() {
        val user = userState.value
        effectiveState.value = if (useSuggestionsState.value) user.overlaidOn(suggestions.lengths) else user
    }
}
