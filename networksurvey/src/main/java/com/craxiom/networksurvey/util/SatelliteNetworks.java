package com.craxiom.networksurvey.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;
import android.telephony.AccessNetworkConstants;
import android.telephony.CarrierConfigManager;
import android.telephony.ServiceState;
import android.telephony.TelephonyManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.craxiom.networksurvey.util.TelephonyStateUtils.RegistrationRow;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import timber.log.Timber;

/**
 * Answers the two different satellite questions, for the screens, the records and the uploads alike:
 * <ul>
 *     <li>Is the phone connected through a satellite? See {@link #isConnected(List)}.</li>
 *     <li>Is this cell on a satellite, even when the phone only hears it? See
 *     {@link #networkCodes(List, Set)} and {@link #isSatelliteNetwork}.</li>
 * </ul>
 * Direct to cell service such as T-Mobile's looks like plain LTE to the phone, so neither answer can
 * come from the radio technology. Both rest on what Android and the SIM's carrier say, never on a
 * list of our own. A "no" only means that nobody told us: older phones, and carriers that do not
 * list the network, stay silent, so the app never says "not a satellite".
 */
public final class SatelliteNetworks
{
    /** Separates the MCC and the MNC in our records ("310-830"); Android writes "310830". */
    private static final String PLMN_SEPARATOR = "-";

    private SatelliteNetworks()
    {
    }

    /**
     * Android's satellite flag alone is not enough. On Android 17 it stays set after the phone loses
     * service, so the same cellular row must also be registered.
     *
     * @param rows The registration rows; may be null.
     * @return True when the phone is registered on a cellular network that Android says is a satellite.
     */
    public static boolean isConnected(@Nullable List<RegistrationRow> rows)
    {
        return rows != null && rows.stream().anyMatch(row -> isSatelliteRow(row) && row.registered());
    }

    /**
     * @param serviceState The service state to read; may be null.
     * @return The same answer as {@link #isConnected(List)}, for a caller that has no rows.
     */
    @RequiresApi(api = Build.VERSION_CODES.R)
    public static boolean isConnected(@Nullable ServiceState serviceState)
    {
        return isConnected(TelephonyStateUtils.extractRows(serviceState));
    }

    /**
     * Collects the networks known to be satellites for one SIM: the ones its carrier lists, and the
     * ones Android flags right now. Registration does not matter here, since a satellite the phone
     * hears without service is still a satellite.
     *
     * @param rows         The SIM's registration rows; may be null.
     * @param carrierCodes The networks the SIM's carrier lists, from {@link #readCarrierCodes}.
     * @return The network codes as Android writes them ("310830"), never null.
     */
    @NonNull
    public static Set<String> networkCodes(@Nullable List<RegistrationRow> rows, @NonNull Set<String> carrierCodes)
    {
        final Set<String> codes = new HashSet<>(carrierCodes);
        if (rows != null)
        {
            for (RegistrationRow row : rows)
            {
                final String plmn = row.registeredPlmn();
                if (isSatelliteRow(row) && plmn != null && !plmn.isEmpty()) codes.add(plmn);
            }
        }
        return codes;
    }

    /**
     * @param plmn           A cell's network as our records write it ("310-830"); empty when it has none.
     * @param satelliteCodes The satellite networks, from {@link #networkCodes}.
     * @return True when the network is one of the satellite networks.
     */
    public static boolean isSatelliteNetwork(@NonNull String plmn, @NonNull Set<String> satelliteCodes)
    {
        return satelliteCodes.contains(plmn.replace(PLMN_SEPARATOR, ""));
    }

    /**
     * Reads the satellite networks that the SIM's carrier publishes to the phone. Needs only the
     * phone permission.
     *
     * @param telephonyManager The manager of the SIM to read for.
     * @return The network codes ("310830"), empty when the carrier lists none, or null when they could
     * not be read or the carrier's settings are not loaded yet, so the caller can ask again.
     */
    @SuppressLint("MissingPermission") // Without the permission the call throws, which is caught
    @Nullable
    public static Set<String> readCarrierCodes(@NonNull Context context, @NonNull TelephonyManager telephonyManager)
    {
        // Carriers have no satellite list before Android 15
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return Set.of();

        final CarrierConfigManager configManager = context.getSystemService(CarrierConfigManager.class);
        if (configManager == null) return Set.of();

        try
        {
            final PersistableBundle config = configManager.getConfigForSubId(telephonyManager.getSubscriptionId(),
                    CarrierConfigManager.KEY_CARRIER_CONFIG_APPLIED_BOOL,
                    CarrierConfigManager.KEY_CARRIER_SUPPORTED_SATELLITE_SERVICES_PER_PROVIDER_BUNDLE);
            if (!config.getBoolean(CarrierConfigManager.KEY_CARRIER_CONFIG_APPLIED_BOOL)) return null;

            final PersistableBundle servicesByNetwork = config.getPersistableBundle(
                    CarrierConfigManager.KEY_CARRIER_SUPPORTED_SATELLITE_SERVICES_PER_PROVIDER_BUNDLE);
            return servicesByNetwork == null ? Set.of() : Set.copyOf(servicesByNetwork.keySet());
        } catch (Exception e)
        {
            Timber.w(e, "Could not read the carrier's satellite networks");
            return null;
        }
    }

    /** Wi-Fi calling registers a row too, which says nothing about the cell. */
    private static boolean isSatelliteRow(RegistrationRow row)
    {
        return row.nonTerrestrial() && row.transportType() == AccessNetworkConstants.TRANSPORT_TYPE_WWAN;
    }
}
