package com.craxiom.networksurvey.services.controller;

import android.content.Context;
import android.os.SystemClock;
import android.telephony.TelephonyManager;

import androidx.annotation.NonNull;

import com.craxiom.networksurvey.util.SatelliteNetworks;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Remembers which satellite networks each SIM's carrier lists, so a cellular scan does not ask
 * Android every time. A carrier can change its list, so it is read again now and then.
 */
final class CarrierSatelliteCodes
{
    /** How long a carrier's list is used before it is read again. */
    private static final long MAX_AGE_MS = 10 * 60_000L;

    /** A carrier's list and when it was read, in elapsed realtime. */
    private record Entry(Set<String> codes, long readAtMs)
    {
    }

    private final Map<Integer, Entry> entries = new ConcurrentHashMap<>();

    /**
     * @param subscriptionId The SIM's key in this cache.
     * @return The satellite networks the SIM's carrier lists, never null. Empty when it lists none or
     * they can't be read.
     */
    @NonNull
    Set<String> get(@NonNull Context context, @NonNull TelephonyManager telephonyManager, int subscriptionId)
    {
        final long now = SystemClock.elapsedRealtime();
        final Entry entry = entries.get(subscriptionId);
        if (entry != null && now - entry.readAtMs() < MAX_AGE_MS) return entry.codes();

        final Set<String> codes = SatelliteNetworks.readCarrierCodes(context, telephonyManager);
        if (codes != null)
        {
            entries.put(subscriptionId, new Entry(codes, now));
            return codes;
        }
        return entry != null ? entry.codes() : Set.of();
    }

    /** Forgets every list, for when the SIMs change. */
    void clear()
    {
        entries.clear();
    }
}
