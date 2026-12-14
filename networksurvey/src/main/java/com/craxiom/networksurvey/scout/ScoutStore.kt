package com.craxiom.networksurvey.scout

import android.content.SharedPreferences
import androidx.core.content.edit
import com.craxiom.networksurvey.scout.link.ScoutStreamPosition
import com.craxiom.networksurvey.scout.link.ScoutStreamPositionStore
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutId
import com.craxiom.networksurvey.scout.model.WifiSource
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import timber.log.Timber

/**
 * Persists the paired Scouts and the Wi-Fi source in the app's default preferences. The Scouts are
 * a JSON list keyed by [ScoutId], so more than one can be stored later; today pairing a Scout
 * replaces the list (one Scout at a time).
 *
 * Also keeps each Scout's acked delivery position (protocol 1.1), one small preference per Scout
 * written about once a second while records flow.
 */
class ScoutStore(private val preferences: SharedPreferences) : ScoutStreamPositionStore {
    private val gson = Gson()

    /** @return Every stored Scout, most recently paired first. */
    fun pairedScouts(): List<PairedScout> {
        val json = preferences.getString(ScoutConstants.PREFERENCE_PAIRED_SCOUTS, null) ?: return emptyList()
        return try {
            gson.fromJson<List<PairedScout>>(json, LIST_TYPE).orEmpty()
                .filter { it.id.startsWith(ScoutId.PREFIX) && it.address.isNotEmpty() }
                .sortedByDescending { it.pairedAtMs }
        } catch (e: RuntimeException) {
            // A JsonParseException, or a null field (Gson skips Kotlin's null checks) caught by the filter.
            Timber.e(e, "The stored Scouts did not parse; treating as none")
            emptyList()
        }
    }

    /** @return The Scout in use, null when none is paired. */
    fun pairedScout(): PairedScout? = pairedScouts().firstOrNull()

    /** Stores [scout] as the only paired Scout. */
    fun replacePairedScout(scout: PairedScout) {
        save(listOf(scout))
    }

    /** Updates the stored details of [scout] (same ID), keeping any others. */
    fun update(scout: PairedScout) {
        val others = pairedScouts().filterNot { it.id == scout.id }
        save(listOf(scout) + others)
    }

    /** Forgets the Scout with [id]. */
    fun remove(id: ScoutId) {
        save(pairedScouts().filterNot { it.id == id.value })
    }

    /** @return Where Wi-Fi comes from; the phone unless a Scout was chosen. */
    fun wifiSource(): WifiSource =
        WifiSource.fromPreference(preferences.getString(ScoutConstants.PREFERENCE_WIFI_SOURCE, null))

    /** Saves where Wi-Fi comes from. */
    fun setWifiSource(source: WifiSource) {
        preferences.edit { putString(ScoutConstants.PREFERENCE_WIFI_SOURCE, source.preferenceValue) }
    }

    override fun streamPosition(id: ScoutId): ScoutStreamPosition? {
        val value = preferences.getString(streamKey(id), null) ?: return null
        val parts = value.split(STREAM_SEPARATOR)
        val stream = parts.getOrNull(0)?.toLongOrNull(HEX_RADIX)?.toInt()
        val through = parts.getOrNull(1)?.toLongOrNull()
        if (parts.size !in 2..3 || stream == null || stream == 0 || through == null || through !in 0..MAX_RSEQ) {
            Timber.w("The saved Scout stream position %s did not parse; starting over", value)
            return null
        }
        return ScoutStreamPosition(stream, through, parseRanges(parts.getOrNull(2), through))
    }

    /**
     * Saves [position] as "stream:through", plus ":start-end,start-end" for the ranges consumed
     * above `through` (hex stream ID, decimal `rseq` values).
     */
    override fun saveStreamPosition(id: ScoutId, position: ScoutStreamPosition) {
        var value = Integer.toHexString(position.streamId) + STREAM_SEPARATOR + position.through
        val ranges = position.consumed.take(MAX_SAVED_RANGES)
        if (ranges.isNotEmpty()) value += STREAM_SEPARATOR + ranges.joinToString(RANGES_SEPARATOR) { "${it.first}$RANGE_SEPARATOR${it.last}" }
        preferences.edit { putString(streamKey(id), value) }
    }

    /** @return The saved consumed ranges, or none when any of them is not valid above [through]. */
    private fun parseRanges(text: String?, through: Long): List<LongRange> {
        if (text.isNullOrEmpty()) return emptyList()
        val ranges = text.split(RANGES_SEPARATOR).map { range ->
            val ends = range.split(RANGE_SEPARATOR).mapNotNull { it.toLongOrNull() }
            if (ends.size != 2) return emptyList()
            ends[0]..ends[1]
        }
        val valid = ranges.zipWithNext().all { (a, b) -> a.last + 1 < b.first } &&
            ranges.all { it.first > through && it.first <= it.last && it.last <= MAX_RSEQ }
        if (!valid) Timber.w("The saved Scout consumed ranges %s are not valid; dropping them", text)
        return if (valid) ranges else emptyList()
    }

    override fun removeStreamPosition(id: ScoutId) {
        preferences.edit { remove(streamKey(id)) }
    }

    private fun streamKey(id: ScoutId) = ScoutConstants.PREFERENCE_STREAM_POSITION_PREFIX + id.value

    private fun save(scouts: List<PairedScout>) {
        preferences.edit {
            if (scouts.isEmpty()) remove(ScoutConstants.PREFERENCE_PAIRED_SCOUTS)
            else putString(ScoutConstants.PREFERENCE_PAIRED_SCOUTS, gson.toJson(scouts))
        }
    }

    private companion object {
        val LIST_TYPE = object : TypeToken<List<PairedScout>>() {}.type

        /** Between the stream ID (hex), `through` (decimal) and the consumed ranges in a saved position. */
        const val STREAM_SEPARATOR = ":"
        const val RANGES_SEPARATOR = ","
        const val RANGE_SEPARATOR = "-"

        /** A stream holds two or three ranges; more would only come from a bug, so they are capped. */
        const val MAX_SAVED_RANGES = 16
        const val HEX_RADIX = 16

        /** The largest uint32 `rseq`. */
        const val MAX_RSEQ = 0xFFFF_FFFFL
    }
}
