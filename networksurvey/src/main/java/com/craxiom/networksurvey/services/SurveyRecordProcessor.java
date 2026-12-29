package com.craxiom.networksurvey.services;

import static com.craxiom.networksurvey.gpstest.util.GpsTestUtil.getGnssTimeoutIntervalMs;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.ScanRecord;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.GnssAutomaticGainControl;
import android.location.GnssMeasurement;
import android.location.GnssMeasurementsEvent;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationManager;
import android.net.wifi.ScanResult;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityCdma;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoCdma;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthCdma;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.SparseArray;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.ActivityCompat;
import androidx.preference.PreferenceManager;

import com.craxiom.messaging.BluetoothRecord;
import com.craxiom.messaging.BluetoothRecordData;
import com.craxiom.messaging.CdmaRecord;
import com.craxiom.messaging.CdmaRecordData;
import com.craxiom.messaging.ConnectionStatus;
import com.craxiom.messaging.DeviceStatus;
import com.craxiom.messaging.GnssRecord;
import com.craxiom.messaging.GnssRecordData;
import com.craxiom.messaging.GsmRecord;
import com.craxiom.messaging.GsmRecordData;
import com.craxiom.messaging.LteBandwidth;
import com.craxiom.messaging.LteRecord;
import com.craxiom.messaging.LteRecordData;
import com.craxiom.messaging.NrRecord;
import com.craxiom.messaging.NrRecordData;
import com.craxiom.messaging.PhoneState;
import com.craxiom.messaging.PhoneStateData;
import com.craxiom.messaging.UmtsRecord;
import com.craxiom.messaging.UmtsRecordData;
import com.craxiom.messaging.WifiBeaconRecord;
import com.craxiom.messaging.WifiBeaconRecordData;
import com.craxiom.messaging.bluetooth.SupportedTechnologies;
import com.craxiom.messaging.bluetooth.Technology;
import com.craxiom.messaging.gnss.Constellation;
import com.craxiom.messaging.phonestate.Domain;
import com.craxiom.messaging.phonestate.NetworkType;
import com.craxiom.messaging.phonestate.SimState;
import com.craxiom.messaging.wifi.EncryptionType;
import com.craxiom.messaging.wifi.Standard;
import com.craxiom.messaging.wifi.WifiBandwidth;
import com.craxiom.networksurvey.BuildConfig;
import com.craxiom.networksurvey.GpsListener;
import com.craxiom.networksurvey.NetworkSurveyActivity;
import com.craxiom.networksurvey.board.v1.ApObservation;
import com.craxiom.networksurvey.constants.BluetoothMessageConstants;
import com.craxiom.networksurvey.constants.CdmaMessageConstants;
import com.craxiom.networksurvey.constants.DeviceStatusMessageConstants;
import com.craxiom.networksurvey.constants.GnssMessageConstants;
import com.craxiom.networksurvey.constants.GsmMessageConstants;
import com.craxiom.networksurvey.constants.LteMessageConstants;
import com.craxiom.networksurvey.constants.NetworkSurveyConstants;
import com.craxiom.networksurvey.constants.NrMessageConstants;
import com.craxiom.networksurvey.constants.UmtsMessageConstants;
import com.craxiom.networksurvey.constants.WifiBeaconMessageConstants;
import com.craxiom.networksurvey.data.SsidExclusionManager;
import com.craxiom.networksurvey.gpstest.util.FormatUtils;
import com.craxiom.networksurvey.gpstest.util.GpsTestUtil;
import com.craxiom.networksurvey.gpstest.util.MathUtils;
import com.craxiom.networksurvey.listeners.IBluetoothSurveyRecordListener;
import com.craxiom.networksurvey.listeners.ICdrEventListener;
import com.craxiom.networksurvey.listeners.ICellularSurveyRecordListener;
import com.craxiom.networksurvey.listeners.IDeviceStatusListener;
import com.craxiom.networksurvey.listeners.IGnssSurveyRecordListener;
import com.craxiom.networksurvey.listeners.ILiveScanView;
import com.craxiom.networksurvey.listeners.IPrivacyZoneExempt;
import com.craxiom.networksurvey.listeners.IPhoneStateListener;
import com.craxiom.networksurvey.listeners.IWifiSurveyRecordListener;
import com.craxiom.networksurvey.model.CdrEvent;
import com.craxiom.networksurvey.model.CdrEventType;
import com.craxiom.networksurvey.model.CellularProtocol;
import com.craxiom.networksurvey.model.CellularRecordWrapper;
import com.craxiom.networksurvey.model.ConstellationFreqKey;
import com.craxiom.networksurvey.model.NetworkTechnologyInfo;
import com.craxiom.networksurvey.model.NrRecordWrapper;
import com.craxiom.networksurvey.model.TowerKey;
import com.craxiom.networksurvey.model.WifiRecordWrapper;
import com.craxiom.networksurvey.privacy.PrivacyZoneGate;
import com.craxiom.networksurvey.scout.wifi.ScoutBeaconRecordBuilder;
import com.craxiom.networksurvey.scout.wifi.ScoutHeard;
import com.craxiom.networksurvey.services.controller.CellularController;
import com.craxiom.networksurvey.survey.engine.SurveyFinds;
import com.craxiom.networksurvey.survey.model.RecordType;
import com.craxiom.networksurvey.ui.activesurvey.NewTowerDetector;
import com.craxiom.networksurvey.ui.activesurvey.NewTowerRegistry;
import com.craxiom.networksurvey.util.BluetoothNameUtils;
import com.craxiom.networksurvey.util.CellularBandwidthUtils;
import com.craxiom.networksurvey.util.CellularUtils;
import com.craxiom.networksurvey.util.LocationUtils;
import com.craxiom.networksurvey.util.NsUtils;
import com.craxiom.networksurvey.util.ParserUtils;
import com.craxiom.networksurvey.util.PreferenceUtils;
import com.craxiom.networksurvey.util.SatelliteNetworks;
import com.craxiom.networksurvey.util.WifiUtils;
import com.google.protobuf.BoolValue;
import com.google.protobuf.FloatValue;
import com.google.protobuf.GeneratedMessage;
import com.google.protobuf.Int32Value;
import com.google.protobuf.Int64Value;
import com.google.protobuf.StringValue;
import com.google.protobuf.UInt32Value;
import com.google.protobuf.UInt64Value;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import timber.log.Timber;

/**
 * Responsible for consuming {@link CellInfo} objects, converting them to records specific to a protocol, and then notifying any listeners
 * of the new record.
 *
 * @since 0.0.2
 */
public class SurveyRecordProcessor
{
    public static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault());
    private static final int UNSET_TX_POWER_LEVEL = 127;

    /**
     * It seems that every once in a while the RSSI value for a bluetooth record will be set to 127.
     * I'm not sure why this is, but we will just ignore those records.
     */
    private static final int UNSET_RSSI = 127;
    private static final int MAX_CDR_LOCATION_WAIT_TIME = 5_000;

    private static final String CELLULAR_LISTENER = "Cellular Survey Record Listener";
    private static final String WIFI_LISTENER = "Wi-Fi Survey Record Listener";
    private static final String PASSIVE_WIFI_LISTENER = "passive Wi-Fi Survey Record Listener";
    private static final String BLUETOOTH_LISTENER = "Bluetooth Survey Record Listener";
    private static final String GNSS_LISTENER = "GNSS Survey Record Listener";
    private static final String CDR_LISTENER = "CDR Event Listener";
    private static final String DEVICE_STATUS_LISTENER = "Device Status Listener";
    private static final String PHONE_STATE_LISTENER = "Phone State Listener";

    /**
     * Maximum age for cell info data in milliseconds (60 seconds).
     * Cell info older than this will be considered stale and ignored.
     */
    private static final long MAX_CELL_INFO_AGE_MS = 60_000L; // 60 seconds in milliseconds

    private final Object cellInfoProcessingLock = new Object();
    private final Object activityUpdateLock = new Object();

    private final GpsListener gpsListener;
    private final PrivacyZoneGate privacyZoneGate;
    private final PrivacyZoneHold privacyZoneHold;

    // Every listener set is a RecordListeners, the one way a record reaches a listener, so no sink
    // can get around the privacy zone hold (PrivacyZoneSinkWalkTest checks it stays that way).
    private final RecordListeners<ICellularSurveyRecordListener> cellularSurveyRecordListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    private final RecordListeners<IWifiSurveyRecordListener> wifiSurveyRecordListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    /**
     * Passive Wi-Fi listeners (currently just the Watchlist detector) observe every Wi-Fi scan the
     * app processes, whatever started it (a survey that includes Wi-Fi, or an open Wi-Fi list,
     * details, or spectrum screen), but unlike normal listeners they do NOT cause Wi-Fi scanning to
     * start and do NOT keep the service alive. They always receive unfiltered records, inside a
     * privacy zone too, because the Watchlist is exempt ({@link IPrivacyZoneExempt}).
     */
    private final RecordListeners<IWifiSurveyRecordListener> passiveWifiSurveyRecordListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    private final RecordListeners<IBluetoothSurveyRecordListener> bluetoothSurveyRecordListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    private final RecordListeners<IGnssSurveyRecordListener> gnssSurveyRecordListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    private final RecordListeners<ICdrEventListener> cdrListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    /**
     * Device status is never held: inside a privacy zone it still goes out, with its locations
     * cleared ({@link PrivacyZoneHold#withoutLocationInZone}).
     */
    private final RecordListeners<IDeviceStatusListener> deviceStatusListeners = new RecordListeners<>(() -> false);
    private final RecordListeners<IPhoneStateListener> phoneStateListeners = new RecordListeners<>(this::isHoldingForPrivacyZone);
    private volatile NetworkSurveyActivity networkSurveyActivity;

    private final ExecutorService executorService;
    private final String deviceId;
    private final Context context;
    private NetworkSurveyService networkSurveyService;
    private final SsidExclusionManager ssidExclusionManager;
    private final NewTowerDetector newTowerDetector;
    private volatile TowerKey lastServingCellKey = null;

    private final AtomicInteger cellularRecordNumber = new AtomicInteger(1);
    private final AtomicInteger cellularGroupNumber = new AtomicInteger(0); // This will be incremented to 1 the first time it is used.

    private final AtomicInteger wifiRecordNumber = new AtomicInteger(1);
    private final ScoutBeaconRecordBuilder scoutBeacons;
    private final AtomicInteger bluetoothRecordNumber = new AtomicInteger(1);

    private final AtomicInteger gnssRecordNumber = new AtomicInteger(1);
    private final AtomicInteger gnssGroupNumber = new AtomicInteger(0); // This will be incremented to 1 the first time it is used.

    private final AtomicInteger phoneStateRecordNumber = new AtomicInteger(1);
    private final AtomicInteger deviceStatusRecordNumber = new AtomicInteger(1);
    private final AtomicInteger cdrRecordNumber = new AtomicInteger(1);

    private long lastGnssLogTimeMs;
    private int gnssScanRateMs;

    /**
     * The satellites the receiver reported as used in its most recent fix, keyed by
     * {@link #createSatelliteKey(int, int)}, together with the instant that status arrived.
     * Replaced wholesale on each {@link GnssStatus} update so that readers always see a self
     * consistent snapshot, and left null until the first status arrives so that a record can leave
     * usedInSolution unset rather than claim false.
     */
    private volatile UsedInFixSnapshot usedInFixSnapshot = null;

    private int currentCallState = TelephonyManager.CALL_STATE_IDLE;
    private CdrEvent currentCdrCellIdentity = new CdrEvent(CdrEventType.LOCATION_UPDATE, "", "", CellularController.DEFAULT_SUBSCRIPTION_ID, "");

    /**
     * Creates a new processor that can consume the raw survey records in Android format and convert them to the
     * protobuf defined formats.
     *
     * @param gpsListener The GPS Listener that is used to retrieve the latest location.
     * @param deviceId    The Device ID associated with this phone.
     * @param context     The context that is used to get the app's default shared preferences.
     * @param privacyZoneGate Decides whether the phone is in a privacy zone, where records reach only
     *                        the live screens and the Watchlist.
     */
    SurveyRecordProcessor(GpsListener gpsListener, String deviceId, Context context, ExecutorService executorService,
                          PrivacyZoneGate privacyZoneGate)
    {
        this.gpsListener = gpsListener;
        this.privacyZoneGate = privacyZoneGate;
        this.privacyZoneHold = new PrivacyZoneHold(privacyZoneGate);
        this.deviceId = deviceId;
        this.executorService = executorService;
        this.context = context;

        gnssScanRateMs = PreferenceUtils.getScanRatePreferenceMs(NetworkSurveyConstants.PROPERTY_GNSS_SCAN_INTERVAL_SECONDS,
                NetworkSurveyConstants.DEFAULT_GNSS_SCAN_INTERVAL_SECONDS, context);

        ssidExclusionManager = new SsidExclusionManager(context);
        scoutBeacons = new ScoutBeaconRecordBuilder(wifiRecordNumber, deviceId, this::getMissionId, ssidExclusionManager::isExcluded);
        newTowerDetector = new NewTowerDetector(context);
    }

    /**
     * Set the reference to the NetworkSurveyService for session tracking.
     *
     * @param service The NetworkSurveyService instance
     */
    void setNetworkSurveyService(NetworkSurveyService service)
    {
        networkSurveyService = service;
    }

    /**
     * Gets the current Mission ID to stamp on a survey record. The value is owned by the
     * {@link NetworkSurveyService} so that it can roll per survey session. Returns an empty string
     * when no mission relevant survey has started yet (only OpenCelliD/BeaconDB upload scans are
     * stamped in that window, and they discard the Mission ID), or in the unexpected case where the
     * service reference has not been set yet.
     *
     * @return The current Mission ID, never null.
     */
    private String getMissionId()
    {
        return networkSurveyService != null ? networkSurveyService.getMissionIdForRecords() : "";
    }

    void registerCellularSurveyRecordListener(ICellularSurveyRecordListener surveyRecordListener)
    {
        cellularSurveyRecordListeners.add(surveyRecordListener);
    }

    void unregisterCellularSurveyRecordListener(ICellularSurveyRecordListener surveyRecordListener)
    {
        cellularSurveyRecordListeners.remove(surveyRecordListener);
    }

    void registerWifiSurveyRecordListener(IWifiSurveyRecordListener surveyRecordListener)
    {
        wifiSurveyRecordListeners.add(surveyRecordListener);
    }

    void unregisterWifiSurveyRecordListener(IWifiSurveyRecordListener surveyRecordListener)
    {
        wifiSurveyRecordListeners.remove(surveyRecordListener);
    }

    /**
     * Registers a passive Wi-Fi listener that observes scan results without triggering scanning or
     * keeping the service alive. Used by the Watchlist detector so it runs whenever something else
     * (a survey or an open Wi-Fi screen) is already scanning Wi-Fi.
     */
    void registerPassiveWifiSurveyRecordListener(IWifiSurveyRecordListener surveyRecordListener)
    {
        passiveWifiSurveyRecordListeners.add(surveyRecordListener);
    }

    void unregisterPassiveWifiSurveyRecordListener(IWifiSurveyRecordListener surveyRecordListener)
    {
        passiveWifiSurveyRecordListeners.remove(surveyRecordListener);
    }

    void registerBluetoothSurveyRecordListener(IBluetoothSurveyRecordListener surveyRecordListener)
    {
        bluetoothSurveyRecordListeners.add(surveyRecordListener);
    }

    void unregisterBluetoothSurveyRecordListener(IBluetoothSurveyRecordListener surveyRecordListener)
    {
        bluetoothSurveyRecordListeners.remove(surveyRecordListener);
    }

    /**
     * Adds a listener that will be notified of new GNSS Survey records whenever this class processes a new GNSS record.
     *
     * @param surveyRecordListener The listener to add.
     * @since 0.3.0
     */
    void registerGnssSurveyRecordListener(IGnssSurveyRecordListener surveyRecordListener)
    {
        gnssSurveyRecordListeners.add(surveyRecordListener);
    }

    /**
     * Removes a listener of GNSS records.
     *
     * @param surveyRecordListener The listener to remove.
     * @since 0.3.0
     */
    void unregisterGnssSurveyRecordListener(IGnssSurveyRecordListener surveyRecordListener)
    {
        gnssSurveyRecordListeners.remove(surveyRecordListener);
    }

    /**
     * Adds a listener that will be notified of new CDR events whenever this class processes a new event.
     *
     * @param listener The listener to add.
     * @since 1.11
     */
    void registerCdrEventListener(ICdrEventListener listener)
    {
        cdrListeners.add(listener);
    }

    /**
     * Removes a listener of CDR events.
     *
     * @param listener The listener to remove.
     * @since 1.11
     */
    void unregisterCdrEventListener(ICdrEventListener listener)
    {
        cdrListeners.remove(listener);
    }

    /**
     * Adds a listener that will be notified of new device status messages.
     *
     * @param deviceStatusListener The listener to add.
     * @since 1.1.0
     */
    void registerDeviceStatusListener(IDeviceStatusListener deviceStatusListener)
    {
        deviceStatusListeners.add(deviceStatusListener);
    }

    /**
     * Removes a listener of Device Status messages.
     *
     * @param deviceStatusListener The listener to remove.
     * @since 1.1.0
     */
    void unregisterDeviceStatusListener(IDeviceStatusListener deviceStatusListener)
    {
        deviceStatusListeners.remove(deviceStatusListener);
    }

    /**
     * Adds a listener that will be notified of new phone state messages.
     *
     * @param phoneStateListener The listener to add.
     */
    void registerPhoneStateListener(IPhoneStateListener phoneStateListener)
    {
        phoneStateListeners.add(phoneStateListener);
    }

    /**
     * Removes a listener of Phone State messages.
     *
     * @param phoneStateListener The listener to remove.
     */
    void unregisterPhoneStateListener(IPhoneStateListener phoneStateListener)
    {
        phoneStateListeners.remove(phoneStateListener);
    }

    /**
     * Whenever the UI is visible, we need to pass information to it so it can be displayed to the user.
     *
     * @param networkSurveyActivity The activity that is now visible to the user.
     */
    void onUiVisible(NetworkSurveyActivity networkSurveyActivity)
    {
        synchronized (activityUpdateLock)
        {
            this.networkSurveyActivity = networkSurveyActivity;
        }
    }

    /**
     * The UI is no longer visible, so don't send any updates to the UI.
     */
    void onUiHidden()
    {
        synchronized (activityUpdateLock)
        {
            networkSurveyActivity = null;
        }
    }

    /**
     * @return True if either the UI or a listener needs this survey record processor.  False if the UI is hidden and
     * there are not any listeners.
     * <p>
     * Need to synchronize because of the usage of cellularDbSink.
     */
    synchronized boolean isBeingUsed()
    {
        return networkSurveyActivity != null
                || !cellularSurveyRecordListeners.isEmpty()
                || !wifiSurveyRecordListeners.isEmpty()
                || !bluetoothSurveyRecordListeners.isEmpty()
                || !gnssSurveyRecordListeners.isEmpty()
                || !cdrListeners.isEmpty()
                || !deviceStatusListeners.isEmpty()
                || !phoneStateListeners.isEmpty();
    }

    /**
     * @return True if there are any registered Cellular survey record listeners, false otherwise.
     * @noinspection BooleanMethodIsAlwaysInverted
     * @since 0.3.0
     */
    boolean isCellularBeingUsed()
    {
        return !cellularSurveyRecordListeners.isEmpty() || networkSurveyActivity != null;
    }

    /**
     * @return True while a survey sink takes Wi-Fi records, not counting live screens.
     */
    public boolean hasWifiSurveySinks()
    {
        return wifiSurveyRecordListeners.hasSinks();
    }

    /**
     * @return True if there are any registered Wi-Fi survey record listeners, false otherwise.
     */
    boolean isWifiBeingUsed()
    {
        return !wifiSurveyRecordListeners.isEmpty();
    }

    /**
     * @return True if there are any registered Bluetooth survey record listeners, false otherwise.
     * @since 1.0.0
     */
    boolean isBluetoothBeingUsed()
    {
        return !bluetoothSurveyRecordListeners.isEmpty();
    }

    /**
     * @return True if there are any registered GNSS survey record listeners, false otherwise.
     * @since 0.3.0
     */
    boolean isGnssBeingUsed()
    {
        return !gnssSurveyRecordListeners.isEmpty();
    }

    /**
     * @return True if there are any registered CDR event listeners, false otherwise.
     * @since 1.11
     */
    boolean isCdrBeingUsed()
    {
        return !cdrListeners.isEmpty();
    }

    /**
     * @return True if there are any registered Device Status message listeners, false otherwise.
     * @noinspection BooleanMethodIsAlwaysInverted
     * @since 1.1.0
     */
    boolean isDeviceStatusBeingUsed()
    {
        return !deviceStatusListeners.isEmpty();
    }

    /**
     * @return True if there are any registered Phone State message listeners, false otherwise.
     */
    boolean isPhoneStateBeingUsed()
    {
        return !phoneStateListeners.isEmpty();
    }

    /**
     * Process the updated list of {@link CellInfo} objects from the {@link TelephonyManager}.  This list is converted to the appropriate ProtoBuf defined
     * survey records and any listeners are notified of the new records.
     *
     * @param allCellInfo         The List of {@link CellInfo} records to convert to survey records.
     * @param technologyInfo      The current network technology snapshot (voice bearer, data RAT, override,
     *                            NR mode, carrier aggregation) with pre-resolved display values.
     * @param subscriptionId      The subscription ID (aka SIM ID) associated with the cell info records.
     *                            This allows for multi-sim support in NS.
     * @param networkOperatorName The name of the network operator since it is sometimes not available in the CellInfo.
     * @param signalStrength      The signal strength object that contains the SNR value since it is sometimes not
     *                            available in the CellInfo object.
     */
    public void onCellInfoUpdate(List<CellInfo> allCellInfo, NetworkTechnologyInfo technologyInfo,
                                 int subscriptionId, String networkOperatorName, SignalStrength signalStrength)
            throws SecurityException
    {
        // synchronized to make sure that we are only processing one list of Cell Info objects at a time.
        synchronized (cellInfoProcessingLock)
        {
            try
            {
                notifyNetworkTypeListeners(technologyInfo, subscriptionId);

                if (allCellInfo != null && !allCellInfo.isEmpty())
                {
                    cellularGroupNumber.getAndIncrement(); // Group all the records found in this scan iteration.
                    final List<CellularRecordWrapper> cellularRecords = new ArrayList<>(allCellInfo.size());

                    final boolean includeNeighborCells = PreferenceManager.getDefaultSharedPreferences(context)
                            .getBoolean(NetworkSurveyConstants.PROPERTY_INCLUDE_NEIGHBOR_CELLS,
                                    NetworkSurveyConstants.DEFAULT_INCLUDE_NEIGHBOR_CELLS);

                    // The per-carrier bandwidths describe the device's data connection for this
                    // scan, not any single cell, so they are computed once per scan and stamped
                    // only on the records for cells the device is actively using.
                    final int[] scanBandwidthsKhz = CellularBandwidthUtils.validBandwidthsKhz(
                            technologyInfo == null ? null : technologyInfo.cellBandwidthsKhz());

                    // Computed once per scan: the NR signal-strength fallback may only engage
                    // when the scan contains exactly one connected NR cell (see the fallback in
                    // generateNrSurveyRecord for why).
                    final int fallbackEligibleNrCells = countFallbackEligibleNrCells(allCellInfo);
                    final Set<String> satelliteCodes = technologyInfo == null ? Set.of() : technologyInfo.satelliteCodes();

                    for (CellInfo cellInfo : allCellInfo)
                    {
                        final CellularRecordWrapper cellularRecord = processCellInfo(cellInfo, subscriptionId, networkOperatorName, signalStrength, includeNeighborCells, scanBandwidthsKhz, fallbackEligibleNrCells, satelliteCodes);
                        if (cellularRecord != null) cellularRecords.add(cellularRecord);
                    }

                    // processCellInfo notifies listeners of the individual records, but we also
                    // want to notify the batch listeners (eg. the UI) of the entire batch.
                    notifyCellularListeners(cellularRecords, subscriptionId);
                } else
                {
                    notifyCellularListeners(Collections.emptyList(), subscriptionId);
                }
            } catch (Exception e)
            {
                Timber.e(e, "Unable to display and log Survey Record(s)");
                notifyCellularListeners(Collections.emptyList(), subscriptionId);
            }
        }
    }

    /**
     * Notification for when a new set of Wi-Fi scan results are available to process.
     *
     * @param apScanResults The list of results coming from the Android wifi scanning API.
     * @since 0.1.2
     */
    public void onWifiScanUpdate(List<ScanResult> apScanResults)
    {
        execute(() -> processAccessPoints(apScanResults));
    }

    /**
     * One window of access point records from an NS Scout, for every Wi-Fi listener except the live
     * views (they get {@link #onScoutSnapshot(List)} instead, so the list never shows one channel's
     * worth of access points). Each record keeps the time and place the Scout heard it.
     *
     * @param beacons The Scout's observations, at most one per access point.
     */
    public void onScoutBeacons(List<ScoutHeard<ApObservation>> beacons)
    {
        execute(() -> notifyWifiBeaconRecordListeners(scoutBeacons.closed(beacons), false));
    }

    /**
     * Every access point an NS Scout heard in its last sweep, for the live views only. Not counted
     * and takes no record numbers, like {@link #onBluetoothLiveUpdate}.
     *
     * @param beacons The latest observation of each access point.
     */
    public void onScoutSnapshot(List<ScoutHeard<ApObservation>> beacons)
    {
        execute(() -> notifyLiveWifiListeners(scoutBeacons.live(beacons)));
    }

    /**
     * Gives one listener that is about to leave a part of the NS Scout's open window, on the calling
     * thread so the listener still takes it before it closes. Each record takes the number it keeps
     * when the window closes, so the leaving and the staying sinks agree and no number is skipped.
     * <p>
     * Counted only when the listener is the last sink: while others stay, the whole window is
     * counted when it closes for them. When the last one leaves (a Stop), the window closes with no
     * sink to take it, so this is its one count, made while the survey's session is still open.
     *
     * @param listener The leaving listener.
     * @param beacons  What the Scout has heard so far in one open window.
     */
    public void deliverScoutBeaconsTo(IWifiSurveyRecordListener listener, List<ScoutHeard<ApObservation>> beacons)
    {
        final List<WifiRecordWrapper> all = scoutBeacons.peeked(beacons);
        if (all.isEmpty()) return;
        final List<WifiRecordWrapper> sinkRecords =
                withoutRecordsHeardInZone(all.stream().filter(record -> !record.isExcluded()).collect(Collectors.toList()));
        final List<WifiRecordWrapper> records = listener.wantsExcludedRecords() ? all : sinkRecords;
        if (records.isEmpty()) return;
        final boolean lastSink = wifiSurveyRecordListeners.isOnlySink(listener);
        if (wifiSurveyRecordListeners.deliverTo(listener, WIFI_LISTENER, l -> l.onWifiBeaconSurveyRecords(records)) && lastSink)
        {
            countRecords(RecordType.WIFI, sinkRecords.size());
            if (networkSurveyService != null) networkSurveyService.onRecordsKept(finds -> finds.onWifi(sinkRecords));
        }
    }

    /**
     * Notification for when a new single Bluetooth Classic scan result is available to process.
     *
     * @param device The Bluetooth device object associated with the scan.
     * @param rssi   The RSSI value associated with the scan.
     * @since 1.0.0
     */
    public void onBluetoothClassicScanUpdate(BluetoothDevice device, int rssi)
    {
        execute(() -> processBluetoothClassicResult(device, rssi));
    }

    /**
     * Notification for when a new single Bluetooth scan result is available to process.
     *
     * @param result A single Bluetooth scan result coming from the Android Bluetooth scanning API.
     * @since 1.0.0
     */
    public void onBluetoothScanUpdate(android.bluetooth.le.ScanResult result)
    {
        execute(() -> processBluetoothResult(result));
    }

    /**
     * Notification for when a new set of Bluetooth scan results are available to process.
     *
     * @param results The list of results coming from the Android Bluetooth scanning API.
     * @since 1.0.0
     */
    public void onBluetoothScanUpdate(List<android.bluetooth.le.ScanResult> results)
    {
        execute(() -> processBluetoothResults(results));
    }

    /**
     * Notification of a Bluetooth sighting the survey's duplicate filter dropped, sent only to the
     * open live views (see {@link ILiveScanView}) so their signal strengths stay current. No other
     * listener receives it, it is not counted, and it takes no record number.
     *
     * @param result The scan result from the Android Bluetooth scanning API.
     */
    public void onBluetoothLiveUpdate(android.bluetooth.le.ScanResult result)
    {
        execute(() -> notifyLiveBluetoothListeners(generateBluetoothSurveyRecord(result, result.getDevice(),
                result.getRssi(), result.getTxPower(), ZonedDateTime.now(), SystemClock.elapsedRealtime(), false)));
    }

    /**
     * The Bluetooth Classic version of {@link #onBluetoothLiveUpdate(android.bluetooth.le.ScanResult)}.
     *
     * @param device The Bluetooth device object associated with the scan.
     * @param rssi   The RSSI value associated with the scan.
     */
    public void onBluetoothClassicLiveUpdate(BluetoothDevice device, int rssi)
    {
        execute(() -> notifyLiveBluetoothListeners(generateBluetoothSurveyRecord(null, device, rssi,
                UNSET_TX_POWER_LEVEL, ZonedDateTime.now(), SystemClock.elapsedRealtime(), false)));
    }

    /**
     * Notification for when the latest set of GNSS measurements are available to process.
     *
     * @param event The latest set of GNSS measurements.
     * @since 0.3.0
     */
    public void onGnssMeasurements(GnssMeasurementsEvent event)
    {
        execute(() -> processGnssMeasurements(event));
    }

    /**
     * Notification for when the latest {@link GnssStatus} is available.
     * <p>
     * The status is the only place Android reports which satellites the receiver actually used in
     * its position solution. The raw {@link GnssMeasurement}s that the survey records are built
     * from carry no such flag, so the latest status is cached here and joined onto the measurements
     * as they are converted. The status arrives about once a second, which is at least as often as
     * the fastest GNSS scan rate, so the cached map is never far behind the measurements it is
     * applied to.
     *
     * @param status The latest GNSS status, which may be null.
     * @since 1.58
     */
    public void onGnssStatus(GnssStatus status)
    {
        if (status == null) return;

        usedInFixSnapshot = new UsedInFixSnapshot(buildUsedInFixMap(status), SystemClock.elapsedRealtime());
    }

    /**
     * Forgets the cached {@link GnssStatus}, so that records generated after GNSS scanning restarts
     * are not stamped with the used in fix flags from the previous survey.
     * <p>
     * Called when scanning stops rather than when the status callback is unregistered, because the
     * battery optimized scan mode unregisters the callback in the middle of the very batch of
     * measurements it is about to record, and that batch still needs the flags. A status that
     * outlives its callback for longer than that is caught by {@link #USED_IN_FIX_MAX_AGE_MS}
     * instead, so a scan cycle that produced no status at all cannot inherit the previous one's.
     *
     * @since 1.58
     */
    public void clearGnssStatus()
    {
        usedInFixSnapshot = null;
    }

    /**
     * Builds the map of satellites the receiver used in its most recent fix.
     * <p>
     * A satellite can appear more than once in a status when it is tracked on several frequencies
     * (for example GPS L1 and L5), and the used in fix flag is reported per signal. The entries are
     * therefore combined with a logical OR: a satellite counts as used in the solution if any of
     * its signals was used. That matches the messaging API, where usedInSolution describes the
     * satellite rather than an individual signal.
     *
     * @param status The status to read, which must not be null.
     * @return An immutable map from {@link #createSatelliteKey(int, int)} to the used in fix flag.
     */
    static Map<Long, Boolean> buildUsedInFixMap(GnssStatus status)
    {
        final int satelliteCount = status.getSatelliteCount();
        final Map<Long, Boolean> map = new HashMap<>(satelliteCount);

        for (int i = 0; i < satelliteCount; i++)
        {
            final Long key = createSatelliteKey(status.getConstellationType(i), status.getSvid(i));
            final Boolean existing = map.get(key);
            map.put(key, (existing != null && existing) || status.usedInFix(i));
        }

        return Collections.unmodifiableMap(map);
    }

    /**
     * A {@link GnssStatus} derived used in fix map paired with the {@link SystemClock#elapsedRealtime()}
     * instant it was captured, so that a reader can tell how old the flags are.
     * <p>
     * The age matters because the battery optimized scan mode unregisters the status callback in
     * the middle of the batch of measurements it is about to record, and that batch still needs the
     * flags, so the map deliberately outlives its callback. Without a timestamp there would be
     * nothing to distinguish that intended one second overlap from a map left over from a scan
     * cycle a minute earlier that produced no status at all.
     */
    private record UsedInFixSnapshot(Map<Long, Boolean> usedInFix, long capturedAtMs)
    {
    }

    /**
     * How stale a {@link GnssStatus} may be before its used in fix flags stop being applied.
     * <p>
     * The status arrives about once a second while the callback is registered, so anything within
     * a few seconds is contemporaneous with the measurements it is stamped on. Beyond that the
     * receiver's satellite set may have changed, and reporting a flag the receiver never asserted
     * for these measurements is worse than reporting nothing.
     */
    private static final long USED_IN_FIX_MAX_AGE_MS = 5_000L;

    /**
     * Returns the used in fix flags to stamp on the measurements being processed right now, or
     * null if there are none recent enough to trust.
     *
     * @param elapsedTimeMillis The {@link SystemClock#elapsedRealtime()} reading for this scan.
     * @return The satellite key to used in fix map, or null when no fresh status is available.
     */
    private Map<Long, Boolean> currentUsedInFixMap(long elapsedTimeMillis)
    {
        final UsedInFixSnapshot snapshot = usedInFixSnapshot;
        if (snapshot == null) return null;
        if (elapsedTimeMillis - snapshot.capturedAtMs() > USED_IN_FIX_MAX_AGE_MS) return null;

        return snapshot.usedInFix();
    }

    /**
     * Creates the key that ties a {@link GnssStatus} entry to a {@link GnssMeasurement}. Both APIs
     * report the same {@code GnssStatus.CONSTELLATION_*} value and the same space vehicle ID
     * numbering, so the pair identifies one satellite across the two.
     *
     * @param constellationType The Android constellation type.
     * @param svid              The space vehicle ID.
     * @return A key that is unique for the constellation and space vehicle ID pair.
     */
    static Long createSatelliteKey(int constellationType, int svid)
    {
        return ((long) constellationType << 32) | (svid & 0xFFFFFFFFL);
    }

    /**
     * Notification for when the latest device status is available to process.
     *
     * @param deviceStatus The latest device status.
     * @since 1.1.0
     */
    void onDeviceStatus(DeviceStatus deviceStatus)
    {
        execute(() -> notifyDeviceStatusListeners(deviceStatus));
    }

    /**
     * Notification that the cellular service state has changed.
     *
     * @param serviceState     The new service state.
     * @param telephonyManager The Android telephony manager to get some more details from.
     * @since 1.4.0
     */
    @SuppressLint({"NewApi", "ObsoleteSdkInt"})
    @RequiresApi(api = Build.VERSION_CODES.Q)
    public void onServiceStateChanged(ServiceState serviceState, TelephonyManager telephonyManager, int subscriptionId)
    {
        notifyPhoneStateListeners(createPhoneStateMessage(telephonyManager, subscriptionId, serviceState,
                builder -> {
                    // The documentation indicates the getNetworkRegistrationInfoList method was added in API level 30,
                    // but I found it works for API level 29 as well. I filed a bug: https://issuetracker.google.com/issues/190809962
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    {
                        serviceState.getNetworkRegistrationInfoList()
                                .forEach(info -> builder.addNetworkRegistrationInfo(ParserUtils.convertNetworkInfo(info)));
                    }
                }));
    }

    public void onCdrServiceStateChanged(ServiceState serviceState, TelephonyManager telephonyManager, int subscriptionId)
    {
        CdrEvent cdrEvent = new CdrEvent(CdrEventType.LOCATION_UPDATE, "", "", subscriptionId, deviceId);
        setCellInfo(cdrEvent, serviceState);

        if (currentCdrCellIdentity.locationAreaChanged(cdrEvent))
        {
            currentCdrCellIdentity = cdrEvent;
            finishCdrEvent(cdrEvent);
        }
    }

    /**
     * Handles creating and sending a {@link CdrEvent} to any listeners.
     *
     * @param state            The new state.
     * @param otherPhoneNumber The phone number. Only present if the READ_CALL_LOG permission is granted.
     * @param telephonyManager Used to get the cell identity of the current cell.
     * @param myPhoneNumber    This device's phone number. Only present if the READ_PHONE_NUMBERS permission is granted.
     */
    public void onCallStateChanged(int state, String otherPhoneNumber, TelephonyManager telephonyManager, String myPhoneNumber, int subscriptionId)
    {
        Timber.d("Current call state=%s, new call state=%s", currentCallState, state);
        CdrEvent cdrEvent = null;
        switch (state)
        {
            case TelephonyManager.CALL_STATE_IDLE: // Hangup
                break;

            case TelephonyManager.CALL_STATE_OFFHOOK: // Outgoing
                // The state has to transition from idle to offhook for it to be an outgoing call. The offhook state
                // will also be set on an incoming call, but it will transition from ringing to offhook.
                if (currentCallState == TelephonyManager.CALL_STATE_IDLE)
                {
                    cdrEvent = new CdrEvent(CdrEventType.OUTGOING_CALL, myPhoneNumber, otherPhoneNumber, subscriptionId, deviceId);
                    setCellInfo(cdrEvent, telephonyManager);
                }
                break;

            case TelephonyManager.CALL_STATE_RINGING: // Incoming
                cdrEvent = new CdrEvent(CdrEventType.INCOMING_CALL, otherPhoneNumber, myPhoneNumber, subscriptionId, deviceId);
                setCellInfo(cdrEvent, telephonyManager);
                break;

            default:
                break;
        }

        currentCallState = state;
        finishCdrEvent(cdrEvent);
    }

    /**
     * Creates a CDR event for a messaging (SMS or MMS) event.
     *
     * @param messageEventType   One of the SMS or MMS {@link CdrEventType} values.
     * @param originatingAddress The sender. For outgoing messages this is this device's number.
     * @param telephonyManager   Used to get the cell identity of the current cell.
     * @param destinationAddress The recipient(s). For incoming messages this is this device's number.
     * @param subscriptionId     The subscription (SIM) the message was sent or received on.
     */
    public void onMessageEvent(CdrEventType messageEventType, String originatingAddress, TelephonyManager telephonyManager,
                               String destinationAddress, int subscriptionId)
    {
        if (cdrListeners.isEmpty()) return;

        Timber.d("onMessageEvent type=%s, originatingAddress=%s, destinationAddress=%s", messageEventType, originatingAddress, destinationAddress);
        CdrEvent cdrEvent = new CdrEvent(messageEventType, originatingAddress, destinationAddress, subscriptionId, deviceId);
        setCellInfo(cdrEvent, telephonyManager);
        finishCdrEvent(cdrEvent);
    }

    /**
     * This javadoc has been taken and modified from
     * {@link android.telephony.PhoneStateListener#onRegistrationFailed(CellIdentity, String, int, int, int)}.
     * <p>
     * Report that Registration or a Location/Routing/Tracking Area update has failed.
     *
     * <p>Indicate whenever a registration procedure, including a location, routing, or tracking
     * area update fails. This includes procedures that do not necessarily result in a change of
     * the modem's registration status.
     *
     * @param cellIdentity        the CellIdentity, which must include the globally unique identifier
     *                            for the cell (for example, all components of the CGI or ECGI).
     * @param domain              DOMAIN_CS, DOMAIN_PS or both in case of a combined procedure.
     * @param causeCode           the primary failure cause code of the procedure.
     *                            For GSM/UMTS (MM), values are in TS 24.008 Sec 10.5.95
     *                            For GSM/UMTS (GMM), values are in TS 24.008 Sec 10.5.147
     *                            For LTE (EMM), cause codes are TS 24.301 Sec 9.9.3.9
     *                            For NR (5GMM), cause codes are TS 24.501 Sec 9.11.3.2
     *                            Integer.MAX_VALUE if this value is unused.
     * @param additionalCauseCode the cause code of any secondary/combined procedure if appropriate.
     *                            For UMTS, if a combined attach succeeds for PS only, then the GMM cause code shall be
     *                            included as an additionalCauseCode. For LTE (ESM), cause codes are in
     *                            TS 24.301 9.9.4.4. Integer.MAX_VALUE if this value is unused.
     * @since 1.4.0
     */
    void onRegistrationFailed(@NonNull CellIdentity cellIdentity, int domain,
                              int causeCode, int additionalCauseCode, TelephonyManager telephonyManager,
                              int subscriptionId, ServiceState serviceState)
    {
        notifyPhoneStateListeners(createPhoneStateMessage(telephonyManager, subscriptionId, serviceState,
                builder -> builder.addNetworkRegistrationInfo(ParserUtils.convertNetworkInfo(cellIdentity, domain, causeCode))));
    }

    private PhoneState createPhoneStateMessage(TelephonyManager telephonyManager, int subscriptionId,
                                               ServiceState serviceState, Consumer<PhoneStateData.Builder> networkRegistrationInfoFunction)
    {
        final PhoneStateData.Builder dataBuilder = PhoneStateData.newBuilder();
        final ZonedDateTime deviceTime = ZonedDateTime.now();
        final long elapsedTimeMillis = SystemClock.elapsedRealtime();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));

        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(phoneStateRecordNumber.getAndIncrement());

        SimState simState = SimState.forNumber(telephonyManager.getSimState());
        if (simState != null) dataBuilder.setSimState(simState);
        dataBuilder.setSimOperator(telephonyManager.getSimOperator());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM)
        {
            // Not ServiceState#isUsingNonTerrestrialNetwork, which stays true without service on Android 17
            dataBuilder.setNonTerrestrialNetwork(BoolValue.of(SatelliteNetworks.isConnected(serviceState)));
        }

        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.of(subscriptionId));
        }

        networkRegistrationInfoFunction.accept(dataBuilder);

        final PhoneState.Builder messageBuilder = PhoneState.newBuilder();
        messageBuilder.setMessageType(DeviceStatusMessageConstants.PHONE_STATE_MESSAGE_TYPE);
        messageBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        messageBuilder.setData(dataBuilder);

        return messageBuilder.build();
    }

    /**
     * Sets the GNSS scan interval so that we can control how often this processor creates {@link GnssRecord}s from the
     * incoming GNSS events.
     *
     * @param gnssScanIntervalMs The new GNSS Scan rate in milliseconds.
     * @since 0.3.0
     */
    void setGnssScanRateMs(int gnssScanIntervalMs)
    {
        gnssScanRateMs = gnssScanIntervalMs;
    }

    /**
     * Given a {@link CellInfo} record, convert it to the appropriate ProtoBuf defined message.  Then, notify any
     * listeners so it can be written to a log file and/or sent to any servers if those services are enabled.
     *
     * @param cellInfo                The Cell Info object with the details.
     * @param subscriptionId          The subscription ID (aka SIM ID) associated with the cell info record.
     * @param includeNeighborCells    If false, non-registered (neighbor) cells are skipped and null is returned.
     * @param scanBandwidthsKhz       The validated per-carrier bandwidths for this scan's data connection,
     *                                stamped on LTE/NR records for actively used cells; may be empty.
     * @param fallbackEligibleNrCells The number of connected NR cells in this scan, which gates
     *                                the NR signal-strength fallback.
     * @param satelliteCodes          The networks known to be satellites for this SIM, stamped on LTE/NR
     *                                records.
     * @since 0.0.5
     */
    private CellularRecordWrapper processCellInfo(CellInfo cellInfo, int subscriptionId, String networkOperatorName, SignalStrength signalStrength, boolean includeNeighborCells, int[] scanBandwidthsKhz, int fallbackEligibleNrCells, Set<String> satelliteCodes)
    {
        // We only want to take the time to process a record if we are going to do something with it.  Currently, that
        // means logging, sending to a server, or updating the UI with the latest LTE information.
        if (!cellularSurveyRecordListeners.isEmpty())
        {
            // Check if the CellInfo data is stale (older than 60 seconds), but only on SDK 30+ where the timestamp is reliable.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            {
                long cellInfoAgeMs = SystemClock.elapsedRealtime() - cellInfo.getTimestampMillis();
                if (cellInfoAgeMs > MAX_CELL_INFO_AGE_MS)
                {
                    Timber.w("Ignoring stale cellular record. Age: %d ms, subscriptionId: %d",
                            cellInfoAgeMs, subscriptionId);
                    Timber.w("Current elapsed realtime ms is %d, CellInfo timestamp ms is %d, cellInfoAgeMs is %d",
                            SystemClock.elapsedRealtime(), cellInfo.getTimestampMillis(), cellInfoAgeMs);
                    return null;
                }
            }

            // Skip neighbor cells if the user preference is disabled. A secondary serving cell
            // (e.g. the NR data leg of a 5G NSA connection) is exempt because the phone is
            // actively connected to it; it is not registered only because registration happens on
            // the anchor cell. The exemption is technology-agnostic on purpose: any cell the
            // device reports as SECONDARY_SERVING is one the phone is actively using.
            if (!includeNeighborCells && !cellInfo.isRegistered() && !isSecondaryServingCell(cellInfo))
            {
                return null;
            }

            final String carrierName = getCarrierName(cellInfo, networkOperatorName);
            final ZonedDateTime deviceTime = ZonedDateTime.now();
            final long elapsedTimeMillis = SystemClock.elapsedRealtime();

            if (cellInfo instanceof CellInfoLte)
            {
                final LteRecord lteSurveyRecord = generateLteSurveyRecord((CellInfoLte) cellInfo, subscriptionId, carrierName, signalStrength, deviceTime, elapsedTimeMillis, scanBandwidthsKhz, satelliteCodes);
                if (lteSurveyRecord != null)
                {
                    notifyLteRecordListeners(lteSurveyRecord);
                    return new CellularRecordWrapper(CellularProtocol.LTE, lteSurveyRecord);
                }
            } else if (cellInfo instanceof CellInfoGsm)
            {
                final GsmRecord gsmRecord = generateGsmSurveyRecord((CellInfoGsm) cellInfo, subscriptionId, carrierName, deviceTime, elapsedTimeMillis);
                if (gsmRecord != null)
                {
                    notifyGsmRecordListeners(gsmRecord);
                    return new CellularRecordWrapper(CellularProtocol.GSM, gsmRecord);
                }
            } else if (cellInfo instanceof CellInfoCdma)
            {
                final CdmaRecord cdmaRecord = generateCdmaSurveyRecord((CellInfoCdma) cellInfo, subscriptionId, carrierName, deviceTime, elapsedTimeMillis);
                if (cdmaRecord != null)
                {
                    notifyCdmaRecordListeners(cdmaRecord);
                    return new CellularRecordWrapper(CellularProtocol.CDMA, cdmaRecord);
                }
            } else if (cellInfo instanceof CellInfoWcdma)
            {
                final UmtsRecord umtsRecord = generateUmtsSurveyRecord((CellInfoWcdma) cellInfo, subscriptionId, carrierName, deviceTime, elapsedTimeMillis);
                if (umtsRecord != null)
                {
                    notifyUmtsRecordListeners(umtsRecord);
                    return new CellularRecordWrapper(CellularProtocol.UMTS, umtsRecord);
                }
            } else if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cellInfo instanceof CellInfoNr)
            {
                final NrRecordWrapper nrRecordWrapper = generateNrSurveyRecord((CellInfoNr) cellInfo, subscriptionId, carrierName, signalStrength, deviceTime, elapsedTimeMillis, scanBandwidthsKhz, fallbackEligibleNrCells, satelliteCodes);
                if (nrRecordWrapper != null)
                {
                    notifyNrRecordListeners((NrRecord) nrRecordWrapper.cellularRecord);
                    return nrRecordWrapper;
                }
            }
        }

        return null;
    }

    /**
     * Tries to get the carrier name from the provided cellInfo object.  If the carrier name is not available from the
     * cellInfo object, then the provided network operator name is used.
     */
    private String getCarrierName(CellInfo cellInfo, String networkOperatorName)
    {
        String carrierName = "";
        if (android.os.Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            CharSequence operatorAlphaLong = cellInfo.getCellIdentity().getOperatorAlphaLong();
            if (operatorAlphaLong != null)
            {
                carrierName = operatorAlphaLong.toString().trim();
            }
        }

        if (carrierName.isEmpty() && networkOperatorName != null)
        {
            carrierName = networkOperatorName;
        }

        return carrierName;
    }

    /**
     * Given a group of 802.11 scan results, create the protobuf objects from it and notify any listeners.
     *
     * @param apScanResults The list of Scan Results.
     * @since 0.1.2
     */
    private void processAccessPoints(List<ScanResult> apScanResults)
    {
        final ZonedDateTime deviceTime = ZonedDateTime.now();
        final long elapsedTimeMillis = SystemClock.elapsedRealtime();
        final List<WifiRecordWrapper> wifiBeaconRecords = apScanResults.stream()
                .map(apScanResult -> generateWiFiBeaconSurveyRecord(apScanResult, deviceTime, elapsedTimeMillis))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
        notifyWifiBeaconRecordListeners(wifiBeaconRecords);
    }

    /**
     * Given a Bluetooth classic scan result, create the protobuf objects from it and notify any listeners.
     *
     * @param device The Bluetooth device object associated with the scan.
     * @param rssi   The RSSI value associated with the scan.
     * @since 1.0.0
     */
    private void processBluetoothClassicResult(BluetoothDevice device, int rssi)
    {
        BluetoothRecord bluetoothRecord = generateBluetoothSurveyRecord(null, device, rssi, UNSET_TX_POWER_LEVEL, ZonedDateTime.now(), SystemClock.elapsedRealtime(), true);
        if (bluetoothRecord != null)
        {
            notifyBluetoothRecordListeners(bluetoothRecord);
        }
    }

    /**
     * Given a single Bluetooth scan result, create the protobuf object from it and notify any listeners.
     *
     * @param result The Scan Results.
     * @since 1.0.0
     */
    private void processBluetoothResult(android.bluetooth.le.ScanResult result)
    {
        BluetoothRecord bluetoothRecord = generateBluetoothSurveyRecord(result, ZonedDateTime.now(), SystemClock.elapsedRealtime());
        if (bluetoothRecord != null)
        {
            notifyBluetoothRecordListeners(bluetoothRecord);
        }
    }

    /**
     * Given a group of Bluetooth scan results, create the protobuf objects from it and notify any listeners.
     *
     * @param results The list of Scan Results.
     * @since 1.0.0
     */
    private void processBluetoothResults(List<android.bluetooth.le.ScanResult> results)
    {
        final ZonedDateTime deviceTime = ZonedDateTime.now();
        final long elapsedTimeMillis = SystemClock.elapsedRealtime();
        final List<BluetoothRecord> bluetoothRecords = new ArrayList<>();
        for (android.bluetooth.le.ScanResult scanResult : results)
        {
            BluetoothRecord bluetoothRecord = generateBluetoothSurveyRecord(scanResult, deviceTime, elapsedTimeMillis);
            if (bluetoothRecord != null)
            {
                bluetoothRecords.add(bluetoothRecord);
            }
        }
        notifyBluetoothRecordListeners(bluetoothRecords);
    }

    /**
     * Given a {@link GnssMeasurementsEvent}, convert it to the appropriate ProtoBuf defined message.  Then,
     * notify any listeners so it can be written to a log file and/or sent to any servers if those services are enabled.
     * <p>
     * This method does nothing if the user preference defined GNSS Scan Interval time has not elapsed since the last
     * log time.
     *
     * @param event The event that contains all the GNSS measurement information.
     * @since 0.3.0
     */
    private void processGnssMeasurements(GnssMeasurementsEvent event)
    {
        // Ideally we would tell the Android OS that we only want GNSS Measurement Events every n seconds, but since
        // there does not seem to be any option for that we simply ignore any updates until the interval has been reached
        if (lastGnssLogTimeMs + gnssScanRateMs > System.currentTimeMillis()) return;

        lastGnssLogTimeMs = System.currentTimeMillis();

        final Collection<GnssMeasurement> gnssMeasurements = event.getMeasurements();

        final Map<ConstellationFreqKey, Float> agcMap = new HashMap<>();
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU)
        {
            Collection<GnssAutomaticGainControl> gnssAgcs = event.getGnssAutomaticGainControls();
            //Timber.i("GnssAutomaticGainControls length=%s", (long) gnssAgcs.size());
            //gnssAgcs.forEach(g -> Timber.i("GnssAutomaticGainControl: Constellation=%s, CarrierFreq=%s, AGC=%s", GnssMessageConstants.getProtobufConstellation(g.getConstellationType()), g.getCarrierFrequencyHz(), g.getLevelDb()));

            for (GnssAutomaticGainControl agc : gnssAgcs)
            {
                ConstellationFreqKey key = new ConstellationFreqKey(agc.getConstellationType(), agc.getCarrierFrequencyHz());
                agcMap.put(key, (float) agc.getLevelDb());
            }
        }

        gnssGroupNumber.getAndIncrement(); // Group all the records found in this scan iteration.

        final ZonedDateTime deviceTime = ZonedDateTime.now();
        final long elapsedTimeMillis = SystemClock.elapsedRealtime();

        // Read once for the whole batch. The status callback can run on a different thread than
        // this one, so reading per measurement would let one scan group be stamped from two
        // different status snapshots.
        final Map<Long, Boolean> usedInFixMap = currentUsedInFixMap(elapsedTimeMillis);

        for (final GnssMeasurement gnssMeasurement : gnssMeasurements)
        {
            final GnssRecord gnssRecord = generateGnssSurveyRecord(gnssMeasurement, agcMap, usedInFixMap, deviceTime, elapsedTimeMillis);
            notifyGnssRecordListeners(gnssRecord);
        }
    }

    /**
     * Generates an empty GNSS message in cases where the Location Provider is enabled, we are given
     * permissions to access the device location, but we don't receive a location update within the GNSS Timeout
     * interval as defined in {@link GpsTestUtil#getGnssTimeoutIntervalMs(long)}.
     *
     * @since 1.8.0
     */
    public void checkForMissedGnssMeasurement()
    {
        if (isLocationAllowed() && lastGnssLogTimeMs < System.currentTimeMillis() - getGnssTimeoutIntervalMs(gnssScanRateMs))
        {
            Timber.d("Generating an empty GNSS message");
            final GnssRecord gnssRecord = generateEmptyGnssSurveyRecord();
            notifyGnssRecordListeners(gnssRecord);
        }
    }

    /**
     * @return True if the {@link Manifest.permission#ACCESS_FINE_LOCATION} permission has been granted and location
     * provider is enabled.  False otherwise.
     */
    private boolean isLocationAllowed()
    {
        LocationManager locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) &&
                ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Gets the age of a location fix in milliseconds, where 0 means the age is unknown.
     * <p>
     * This is derived from {@link Location#getElapsedRealtimeNanos()} rather than from
     * {@link Location#getElapsedRealtimeAgeMillis(long)}, because the latter is only public API
     * from Android 13 and using it would leave the age unreported on every older device. The
     * elapsed realtime clock has been available since API 17, so the age can be reported on every
     * version this app supports, which matters because the age is what tells a consumer whether a
     * repeated position is a live fix or a frozen one.
     * <p>
     * Three cases deliberately collapse to 0, which the messaging API defines as unknown:
     * <ul>
     *     <li>A fix that never had its elapsed realtime set. Reporting the difference would give
     *     back the entire device uptime as the age, which is worse than saying nothing.</li>
     *     <li>A fix that is newer than the reference instant. The caller reads the clock once and
     *     then reads several listeners, so a fresher fix can land in between.</li>
     *     <li>An age beyond {@link Integer#MAX_VALUE}, which is clamped rather than allowed to
     *     overflow. Anything approaching 24 days of staleness is equally useless at any precision,
     *     and an overflowed value would wrap to a small number that looks fresh.</li>
     * </ul>
     *
     * @param lastKnownLocation The location to get the age of.
     * @param elapsedTimeMillis The {@link SystemClock#elapsedRealtime()} reading to measure
     *                          against. Callers reading several locations for one message should
     *                          pass the same value to all of them so the ages stay comparable.
     * @return The age in milliseconds, always >= 0, where 0 means unknown.
     */
    public static int getLocationAgeMs(Location lastKnownLocation, long elapsedTimeMillis)
    {
        final long fixRealtimeMs = lastKnownLocation.getElapsedRealtimeNanos() / 1_000_000L;
        if (fixRealtimeMs <= 0) return 0;

        final long ageMs = elapsedTimeMillis - fixRealtimeMs;
        if (ageMs <= 0) return 0;

        return (int) Math.min(ageMs, Integer.MAX_VALUE);
    }

    /**
     * Wraps the execute command for the executor service in a try catch to prevent the app from crashing if something
     * goes wrong with submitting the runnable. The most common crash I am seeing seems to be from the executor service
     * shutting down but some scan results are coming in. Hopefully that is the only case because otherwise we are
     * losing some survey results.
     *
     * @param runnable The runnable to execute on the executor service.
     * @since 1.5.0
     */
    private void execute(Runnable runnable)
    {
        try
        {
            executorService.execute(runnable);
        } catch (Throwable t)
        {
            Timber.w(t, "Could not submit to the executor service");
        }
    }

    /**
     * Given a {@link CellInfoGsm} object, pull out the values and generate a {@link GsmRecord}.
     *
     * @param cellInfoGsm The object that contains the GSM Cell info.  This can be a serving cell or a neighbor cell.
     * @return The survey record.
     */
    private GsmRecord generateGsmSurveyRecord(CellInfoGsm cellInfoGsm, int subscriptionId, String carrierName, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        final CellIdentityGsm cellIdentity = cellInfoGsm.getCellIdentity();
        final int mcc = cellIdentity.getMcc();
        final int mnc = cellIdentity.getMnc();
        final int lac = cellIdentity.getLac();
        final int cid = cellIdentity.getCid();
        final int arfcn = cellIdentity.getArfcn();
        final int bsic = cellIdentity.getBsic();

        CharSequence provider = null;
        if (!carrierName.isEmpty())
        {
            provider = carrierName;
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
        {
            provider = cellIdentity.getOperatorAlphaLong();
        }

        CellSignalStrengthGsm cellSignalStrength = cellInfoGsm.getCellSignalStrength();
        final int signalStrength = cellSignalStrength.getDbm();
        final int timingAdvance = cellSignalStrength.getTimingAdvance();

        // Validate that the required fields are present before proceeding further
        if (!validateGsmFields(arfcn, bsic, signalStrength)) return null;

        final GsmRecordData.Builder dataBuilder = GsmRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(cellularRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(cellularGroupNumber.get());
        dataBuilder.setServingCell(BoolValue.newBuilder().setValue(cellInfoGsm.isRegistered()).build());
        if (provider != null) dataBuilder.setProvider(provider.toString());

        // Even though the Android Javadocs indicate that an unset value is represented by Integer.MAX_VALUE, I found that a -1 is sometimes used for TA and CID.
        // I also found that 0 is used as unset for MCC, MNC, LAC, ARFCN, and BSIC.

        if (mcc != Integer.MAX_VALUE && mcc != 0)
        {
            dataBuilder.setMcc(Int32Value.newBuilder().setValue(mcc).build());
        }
        String mccStr = null;
        String mncStr = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            mccStr = cellIdentity.getMccString();
            mncStr = cellIdentity.getMncString();
            if (mccStr != null && mncStr != null)
            {
                dataBuilder.setPlmn(StringValue.of(mccStr + "-" + mncStr));
            }
        }
        // 0 is also a real MNC (China Mobile 460-00, NTT docomo 440-00), so where the MNC string
        // exists it decides whether the MNC is set; otherwise 0 means unset.
        if (mnc != Integer.MAX_VALUE && (mnc != 0 || mncStr != null))
        {
            dataBuilder.setMnc(Int32Value.newBuilder().setValue(mnc).build());
        }
        if (lac != Integer.MAX_VALUE && lac != 0)
        {
            dataBuilder.setLac(Int32Value.newBuilder().setValue(lac).build());
        }
        if (cid != Integer.MAX_VALUE && cid != -1)
        {
            dataBuilder.setCi(Int32Value.newBuilder().setValue(cid).build());
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.newBuilder().setValue(subscriptionId).build());
        }

        dataBuilder.setArfcn(Int32Value.newBuilder().setValue(arfcn).build());
        dataBuilder.setBsic(Int32Value.newBuilder().setValue(bsic).build());
        dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(signalStrength).build());

        if (timingAdvance != Integer.MAX_VALUE && timingAdvance != -1)
        {
            dataBuilder.setTa(Int32Value.newBuilder().setValue(timingAdvance).build());
        }

        final GsmRecord.Builder recordBuilder = GsmRecord.newBuilder();
        recordBuilder.setMessageType(GsmMessageConstants.GSM_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Given a {@link CellInfoCdma} object, pull out the values and generate a {@link CdmaRecord}.
     *
     * @param cellInfoCdma The object that contains the GSM Cell info.  This can be a serving cell or a neighbor cell.
     * @return The survey record.
     */
    private CdmaRecord generateCdmaSurveyRecord(CellInfoCdma cellInfoCdma, int subscriptionId, String carrierName, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        final CellIdentityCdma cellIdentity = cellInfoCdma.getCellIdentity();
        final int sid = cellIdentity.getSystemId();
        final int nid = cellIdentity.getNetworkId();
        final int bsid = cellIdentity.getBasestationId();

        CharSequence provider = null;
        if (!carrierName.isEmpty())
        {
            provider = carrierName;
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
        {
            provider = cellIdentity.getOperatorAlphaLong();
        }

        CellSignalStrengthCdma cellSignalStrength = cellInfoCdma.getCellSignalStrength();
        final int signalStrength = cellSignalStrength.getCdmaDbm();
        final int ecio = cellSignalStrength.getCdmaEcio();

        // Validate that the required fields are present before proceeding further
        if (!validateCdmaFields(signalStrength, ecio)) return null;

        // Convert the Ec/Io to the actual value.  The Android Javadocs indicate:  "Get the CDMA Ec/Io value in dB*10".  So we need to divide by 10.
        final float ecioFloat = ecio / 10.0f;

        final CdmaRecordData.Builder dataBuilder = CdmaRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(cellularRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(cellularGroupNumber.get());
        dataBuilder.setServingCell(BoolValue.newBuilder().setValue(cellInfoCdma.isRegistered()).build());
        if (provider != null) dataBuilder.setProvider(provider.toString());

        if (sid != Integer.MAX_VALUE)
        {
            dataBuilder.setSid(Int32Value.newBuilder().setValue(sid).build());
        }
        if (nid != Integer.MAX_VALUE)
        {
            dataBuilder.setNid(Int32Value.newBuilder().setValue(nid).build());
        }
        if (bsid != Integer.MAX_VALUE)
        {
            dataBuilder.setBsid(Int32Value.newBuilder().setValue(bsid).build());
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.newBuilder().setValue(subscriptionId).build());
        }

        dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(signalStrength).build());
        dataBuilder.setEcio(FloatValue.newBuilder().setValue(ecioFloat).build());

        final CdmaRecord.Builder recordBuilder = CdmaRecord.newBuilder();
        recordBuilder.setMessageType(CdmaMessageConstants.CDMA_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Given a {@link CellInfoWcdma} object, pull out the values and generate an {@link UmtsRecord}.
     *
     * @param cellInfoWcdma The object that contains the UMTS Cell info.  This can be a serving cell, or a neighbor cell.
     * @return The survey record.
     */
    private UmtsRecord generateUmtsSurveyRecord(CellInfoWcdma cellInfoWcdma, int subscriptionId, String carrierName, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        final CellIdentityWcdma cellIdentity = cellInfoWcdma.getCellIdentity();
        final int mcc = cellIdentity.getMcc();
        final int mnc = cellIdentity.getMnc();
        final int lac = cellIdentity.getLac();
        final int ci = cellIdentity.getCid();
        final int uarfcn = cellIdentity.getUarfcn();
        final int psc = cellIdentity.getPsc();

        CharSequence provider = null;
        if (!carrierName.isEmpty())
        {
            provider = carrierName;
        } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
        {
            provider = cellIdentity.getOperatorAlphaLong();
        }

        final CellSignalStrengthWcdma cellSignalStrengthUmts = cellInfoWcdma.getCellSignalStrength();

        final int signalStrength = ParserUtils.extractIntFromToString(cellSignalStrengthUmts.toString(), ParserUtils.RSSI_KEY);
        final int rscp = ParserUtils.extractIntFromToString(cellSignalStrengthUmts.toString(), ParserUtils.RSCP_KEY);

        // Validate that the required fields are present before proceeding further
        if (!validateUmtsFields(uarfcn, psc)) return null;

        final UmtsRecordData.Builder dataBuilder = UmtsRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(cellularRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(cellularGroupNumber.get());
        dataBuilder.setServingCell(BoolValue.newBuilder().setValue(cellInfoWcdma.isRegistered()).build());
        if (provider != null) dataBuilder.setProvider(provider.toString());

        if (mcc != Integer.MAX_VALUE)
        {
            dataBuilder.setMcc(Int32Value.newBuilder().setValue(mcc).build());
        }
        if (mnc != Integer.MAX_VALUE)
        {
            dataBuilder.setMnc(Int32Value.newBuilder().setValue(mnc).build());
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            String mccStr = cellIdentity.getMccString();
            String mncStr = cellIdentity.getMncString();
            if (mccStr != null && mncStr != null)
            {
                dataBuilder.setPlmn(StringValue.of(mccStr + "-" + mncStr));
            }
        }
        if (lac != Integer.MAX_VALUE)
        {
            dataBuilder.setLac(Int32Value.newBuilder().setValue(lac).build());
        }
        if (ci != Integer.MAX_VALUE)
        {
            dataBuilder.setCid(Int32Value.newBuilder().setValue(ci).build());
        }

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
        {
            final int ecNo = cellSignalStrengthUmts.getEcNo();
            if (ecNo != CellInfo.UNAVAILABLE)
            {
                dataBuilder.setEcno(FloatValue.newBuilder().setValue(ecNo).build());
            }
        }

        if (signalStrength != Integer.MAX_VALUE)
        {
            dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(signalStrength).build());
        }
        if (rscp != Integer.MAX_VALUE)
        {
            dataBuilder.setRscp(FloatValue.newBuilder().setValue(rscp).build());
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.newBuilder().setValue(subscriptionId).build());
        }

        dataBuilder.setUarfcn(Int32Value.newBuilder().setValue(uarfcn).build());
        dataBuilder.setPsc(Int32Value.newBuilder().setValue(psc).build());

        final UmtsRecord.Builder recordBuilder = UmtsRecord.newBuilder();
        recordBuilder.setMessageType(UmtsMessageConstants.UMTS_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Given a {@link CellInfoLte} object, pull out the values and generate an {@link LteRecord}.
     *
     * @param cellInfoLte The object that contains the LTE Cell info.  This can be a serving cell, or a neighbor cell.
     * @return The survey record.
     */
    private LteRecord generateLteSurveyRecord(CellInfoLte cellInfoLte, int subscriptionId, String carrierName, SignalStrength signalStrength, ZonedDateTime deviceTime, long elapsedTimeMillis, int[] scanBandwidthsKhz, Set<String> satelliteCodes)
    {
        final CellIdentityLte cellIdentity = cellInfoLte.getCellIdentity();
        final int mcc = cellIdentity.getMcc();
        final int mnc = cellIdentity.getMnc();
        final int tac = cellIdentity.getTac();
        final int ci = cellIdentity.getCi();
        final int earfcn = cellIdentity.getEarfcn();
        final int pci = cellIdentity.getPci();

        CharSequence provider = null;
        if (!carrierName.isEmpty())
        {
            provider = carrierName;
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            provider = cellIdentity.getOperatorAlphaLong();
        }

        CellSignalStrengthLte cellSignalStrengthLte = cellInfoLte.getCellSignalStrength();
        final int rsrp = cellSignalStrengthLte.getRsrp();
        final int rsrq = cellSignalStrengthLte.getRsrq();
        final int timingAdvance = cellSignalStrengthLte.getTimingAdvance();
        final int cqi = cellSignalStrengthLte.getCqi();

        int rssi = Integer.MAX_VALUE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        {
            rssi = cellSignalStrengthLte.getRssi();
        }

        // Validate that the required fields are present before proceeding further
        if (!validateLteFields(earfcn, pci, rsrp)) return null;

        final LteRecordData.Builder dataBuilder = LteRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(cellularRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(cellularGroupNumber.get());
        dataBuilder.setServingCell(BoolValue.newBuilder().setValue(cellInfoLte.isRegistered()).build());
        dataBuilder.setConnectionStatus(toConnectionStatus(cellInfoLte));
        setCellBandwidthsIfActive(scanBandwidthsKhz, cellInfoLte, dataBuilder::addCellBandwidthsKhz);
        if (provider != null) dataBuilder.setProvider(provider.toString());

        if (mcc != Integer.MAX_VALUE)
        {
            dataBuilder.setMcc(Int32Value.newBuilder().setValue(mcc).build());
        }
        if (mnc != Integer.MAX_VALUE)
        {
            dataBuilder.setMnc(Int32Value.newBuilder().setValue(mnc).build());
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            String mccStr = cellIdentity.getMccString();
            String mncStr = cellIdentity.getMncString();
            if (mccStr != null && mncStr != null)
            {
                dataBuilder.setPlmn(StringValue.of(mccStr + "-" + mncStr));
            }
        }
        if (SatelliteNetworks.isSatelliteNetwork(dataBuilder.getPlmn().getValue(), satelliteCodes))
        {
            dataBuilder.setNonTerrestrialNetwork(BoolValue.of(true)); // Only ever sent as true
        }
        if (tac != Integer.MAX_VALUE)
        {
            dataBuilder.setTac(Int32Value.newBuilder().setValue(tac).build());
        }
        if (ci != Integer.MAX_VALUE)
        {
            dataBuilder.setEci(Int32Value.newBuilder().setValue(ci).build());
        }

        dataBuilder.setEarfcn(Int32Value.newBuilder().setValue(earfcn).build());
        dataBuilder.setPci(Int32Value.newBuilder().setValue(pci).build());
        dataBuilder.setRsrp(FloatValue.newBuilder().setValue(rsrp).build());

        if (rsrq != Integer.MAX_VALUE)
        {
            dataBuilder.setRsrq(FloatValue.newBuilder().setValue(rsrq).build());
        }
        if (timingAdvance != Integer.MAX_VALUE)
        {
            dataBuilder.setTa(Int32Value.newBuilder().setValue(timingAdvance).build());
        }
        if (rssi != Integer.MAX_VALUE)
        {
            dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(rssi).build());
        }

        // A CQI of 0 is considered "out of range" per 3GPP TS 36.213, and Android will return 0 for
        // neighbor cells.
        if (cqi != Integer.MAX_VALUE && cqi != 0)
        {
            dataBuilder.setCqi(Int32Value.newBuilder().setValue(cqi).build());
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.newBuilder().setValue(subscriptionId).build());
        }

        // The signalStrength object is only for the serving cell
        if (cellInfoLte.isRegistered())
        {
            int signalStrengthSnr = getLteRssnr(signalStrength);
            if (signalStrengthSnr != Integer.MIN_VALUE && signalStrengthSnr != CellInfo.UNAVAILABLE)
            {
                dataBuilder.setSnr(FloatValue.newBuilder().setValue(signalStrengthSnr).build());
            }
        }

        // I can't trust the rssnr value from the cellSignalStrengthLte object because it has always been 0 or 1.
        // Looking at the NetMonster Core source code, they indicate on certain devices the SNR value coming from
        // cellSignalStrengthLte is divided by 10, but the SignalStrength object has the correct value, so we will
        // use that value instead.
        /*int rssnr = cellSignalStrengthLte.getRssnr();
        if (rssnr != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setSnr(FloatValue.newBuilder().setValue(rssnr).build());
        }*/

        setBandwidth(dataBuilder, cellIdentity);

        final LteRecord.Builder recordBuilder = LteRecord.newBuilder();
        recordBuilder.setMessageType(LteMessageConstants.LTE_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    private int getLteRssnr(SignalStrength signalStrengths)
    {
        if (signalStrengths != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
        {
            List<CellSignalStrength> cellSignalStrengths = signalStrengths.getCellSignalStrengths();

            int rssnrValue = Integer.MIN_VALUE; // Initialize with a default invalid value

            for (CellSignalStrength signalStrength : cellSignalStrengths)
            {
                // Check if the CellSignalStrength instance is LTE
                if (signalStrength instanceof CellSignalStrengthLte lteStrength)
                {
                    rssnrValue = lteStrength.getRssnr();

                    break;
                }
            }

            return rssnrValue;
        } else
        {
            return Integer.MIN_VALUE;
        }
    }

    /**
     * Given a {@link CellInfoNr} object, pull out the values and generate a {@link NrRecord}.
     *
     * @param cellInfoNr              The object that contains the NR(5G) Cell info.  This can be a serving cell, or a neighbor cell.
     * @param fallbackEligibleNrCells The number of connected NR cells in this scan; the
     *                                signal-strength fallback only engages when it is exactly 1.
     * @return The survey record.
     * @since 1.5.0
     */
    @SuppressLint("Range")
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private NrRecordWrapper generateNrSurveyRecord(CellInfoNr cellInfoNr, int subscriptionId, String carrierName, SignalStrength signalStrength, ZonedDateTime deviceTime, long elapsedTimeMillis, int[] scanBandwidthsKhz, int fallbackEligibleNrCells, Set<String> satelliteCodes)
    {
        // safe to cast as per: https://developer.android.com/reference/android/telephony/CellInfoNr#getCellIdentity()
        final CellIdentityNr cellIdentity = (CellIdentityNr) cellInfoNr.getCellIdentity();

        // default to CellInfoNr.UNAVAILABLE for lambdas below and because it's the return value for the other int fields
        final String mccStr = cellIdentity.getMccString();
        final String mncStr = cellIdentity.getMncString();
        final int mcc = ParserUtils.parseInt(mccStr, CellInfoNr.UNAVAILABLE);
        final int mnc = ParserUtils.parseInt(mncStr, CellInfoNr.UNAVAILABLE);
        final int nrarfcn = cellIdentity.getNrarfcn();
        final int pci = cellIdentity.getPci();
        final int tac = cellIdentity.getTac();
        final long nci = cellIdentity.getNci();
        int[] bands = new int[0];
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
        {
            bands = cellIdentity.getBands();
        }

        CharSequence provider = null;
        if (!carrierName.isEmpty())
        {
            provider = carrierName;
        } else
        {
            provider = cellIdentity.getOperatorAlphaLong();
        }

        CellSignalStrengthNr cellSignalStrength = (CellSignalStrengthNr) cellInfoNr.getCellSignalStrength();
        final int csiRsrp = cellSignalStrength.getCsiRsrp();
        final int csiRsrq = cellSignalStrength.getCsiRsrq();
        final int csiSinr = cellSignalStrength.getCsiSinr();
        int ssRsrp = cellSignalStrength.getSsRsrp();
        int ssRsrq = cellSignalStrength.getSsRsrq();
        int ssSinr = cellSignalStrength.getSsSinr();

        // Some devices report UNAVAILABLE for the SS values on the CellInfoNr object, especially
        // for the 5G NSA secondary serving cell. The SignalStrength object describes the cells the
        // phone is actively connected to, so fall back to it for those cells only. The fallback is
        // all-or-nothing: it engages only when the CellInfoNr contributed no SS values at all, and
        // then all three come from the one fallback measurement. Patching individual gaps would
        // blend two measurement objects taken at different instants into a single record, and a
        // downstream consumer could never detect the mix. Note this differs from the LTE SNR
        // handling above, which wholesale-replaces a value the code explicitly distrusts.
        // The fallback also requires this scan to contain exactly one connected NR cell:
        // CellSignalStrengthNr carries no PCI to match on, so with two or more connected NR cells
        // (e.g. NR CA under SA) the borrowed measurement cannot be attributed to a specific cell,
        // and every qualifying record would silently receive the same values.
        if (signalStrength != null && fallbackEligibleNrCells == 1
                && (cellInfoNr.isRegistered() || isSecondaryServingCell(cellInfoNr))
                && ssRsrp == CellInfo.UNAVAILABLE && ssRsrq == CellInfo.UNAVAILABLE && ssSinr == CellInfo.UNAVAILABLE)
        {
            final List<CellSignalStrengthNr> nrSignalStrengths = signalStrength.getCellSignalStrengths(CellSignalStrengthNr.class);
            if (!nrSignalStrengths.isEmpty())
            {
                final CellSignalStrengthNr fallback = nrSignalStrengths.get(0);
                ssRsrp = fallback.getSsRsrp();
                ssRsrq = fallback.getSsRsrq();
                ssSinr = fallback.getSsSinr();
            }
        }

        int timingAdvanceMicros = CellInfo.UNAVAILABLE;
        if (android.os.Build.VERSION.SDK_INT >= 34)
        {
            timingAdvanceMicros = cellSignalStrength.getTimingAdvanceMicros();
        }

        if (!validateNrFields(nrarfcn, pci)) return null;

        final NrRecordData.Builder dataBuilder = NrRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(cellularRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(cellularGroupNumber.get());
        dataBuilder.setServingCell(BoolValue.newBuilder().setValue(cellInfoNr.isRegistered()).build());
        dataBuilder.setConnectionStatus(toConnectionStatus(cellInfoNr));
        setCellBandwidthsIfActive(scanBandwidthsKhz, cellInfoNr, dataBuilder::addCellBandwidthsKhz);
        if (provider != null) dataBuilder.setProvider(provider.toString());

        // vals from CellIdentity
        if (mcc != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setMcc(Int32Value.newBuilder().setValue(mcc).build());
        }
        if (mnc != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setMnc(Int32Value.newBuilder().setValue(mnc).build());
        }
        if (mccStr != null && mncStr != null)
        {
            dataBuilder.setPlmn(StringValue.of(mccStr + "-" + mncStr));
        }
        if (SatelliteNetworks.isSatelliteNetwork(dataBuilder.getPlmn().getValue(), satelliteCodes))
        {
            dataBuilder.setNonTerrestrialNetwork(BoolValue.of(true)); // Only ever sent as true
        }
        if (tac != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setTac(Int32Value.newBuilder().setValue(tac).build());
        }
        if (nci != CellInfo.UNAVAILABLE_LONG)
        {
            dataBuilder.setNci(Int64Value.newBuilder().setValue(nci).build());
        }
        if (nrarfcn != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setNarfcn(Int32Value.newBuilder().setValue(nrarfcn).build());
        }
        if (pci != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setPci(Int32Value.newBuilder().setValue(pci).build());
        }

        // vals from CellSignalStrength
        if (ssRsrp != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setSsRsrp(FloatValue.newBuilder().setValue(ssRsrp).build());
        }
        if (ssRsrq != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setSsRsrq(FloatValue.newBuilder().setValue(ssRsrq).build());
        }
        if (ssSinr != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setSsSinr(FloatValue.newBuilder().setValue(ssSinr).build());
        }
        if (csiRsrp != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setCsiRsrp(FloatValue.newBuilder().setValue(csiRsrp).build());
        }
        if (csiRsrq != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setCsiRsrq(FloatValue.newBuilder().setValue(csiRsrq).build());
        }
        if (csiSinr != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setCsiSinr(FloatValue.newBuilder().setValue(csiSinr).build());
        }
        if (timingAdvanceMicros != CellInfo.UNAVAILABLE)
        {
            dataBuilder.setTa(Int32Value.newBuilder().setValue(timingAdvanceMicros).build());
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subscriptionId != SubscriptionManager.DEFAULT_SUBSCRIPTION_ID)
        {
            dataBuilder.setSlot(Int32Value.newBuilder().setValue(subscriptionId).build());
        }

        final NrRecord.Builder recordBuilder = NrRecord.newBuilder();

        recordBuilder.setMessageType(NrMessageConstants.NR_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return new NrRecordWrapper(recordBuilder.build(), bands);
    }

    /**
     * Maps the Android cell connection status to the messaging API's {@link ConnectionStatus}
     * enum. Android's NONE (a measured but unconnected cell) maps to NEIGHBOR.
     */
    private static ConnectionStatus toConnectionStatus(CellInfo cellInfo)
    {
        return switch (getConnectionStatus(cellInfo))
        {
            case CellInfo.CONNECTION_PRIMARY_SERVING -> ConnectionStatus.PRIMARY_SERVING;
            case CellInfo.CONNECTION_SECONDARY_SERVING -> ConnectionStatus.SECONDARY_SERVING;
            case CellInfo.CONNECTION_NONE -> ConnectionStatus.NEIGHBOR;
            default -> ConnectionStatus.UNKNOWN;
        };
    }

    /**
     * Stamps the scan's validated per-carrier bandwidths onto a record builder, but only for cells
     * the device is actively using (registered, or reported as a secondary serving cell). The
     * bandwidths describe the device's data connection rather than any single cell, so stamping
     * them on neighbor records would be misleading. Keying the registered case on
     * {@link CellInfo#isRegistered()} instead of a PRIMARY_SERVING connection status matters:
     * some devices never report a connection status, and the anchor cell must still carry the
     * bandwidths on those devices.
     *
     * @param scanBandwidthsKhz The validated bandwidths for this scan; may be empty.
     * @param cellInfo          The cell the record represents.
     * @param bandwidthConsumer The record builder's repeated-field adder (one call per carrier).
     */
    private static void setCellBandwidthsIfActive(int[] scanBandwidthsKhz, CellInfo cellInfo, IntConsumer bandwidthConsumer)
    {
        if (scanBandwidthsKhz == null || scanBandwidthsKhz.length == 0) return;
        if (!cellInfo.isRegistered() && !isSecondaryServingCell(cellInfo)) return;

        for (int bandwidthKhz : scanBandwidthsKhz)
        {
            bandwidthConsumer.accept(bandwidthKhz);
        }
    }

    /**
     * Counts the connected NR cells (registered or secondary serving) in a scan. The NR
     * signal-strength fallback in {@code generateNrSurveyRecord} may only engage when this is
     * exactly 1, because the borrowed {@link SignalStrength} measurement carries no cell identity
     * and can only be attributed to a record when there is a single candidate.
     * <p>
     * Visible for testing.
     *
     * @param allCellInfo The scan's cell list; may be null.
     * @return The number of NR cells the phone is actively connected to.
     */
    static int countFallbackEligibleNrCells(List<CellInfo> allCellInfo)
    {
        if (allCellInfo == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0;

        int count = 0;
        for (CellInfo cellInfo : allCellInfo)
        {
            if (cellInfo instanceof CellInfoNr && (cellInfo.isRegistered() || isSecondaryServingCell(cellInfo)))
            {
                count++;
            }
        }
        return count;
    }

    /**
     * @return True when the cell reported {@link CellInfo#CONNECTION_SECONDARY_SERVING}, meaning
     * the phone is actively connected to it as a secondary cell (e.g. the NR data leg of a 5G NSA
     * connection). Always false below API 28 where the connection status is not available.
     */
    private static boolean isSecondaryServingCell(CellInfo cellInfo)
    {
        return getConnectionStatus(cellInfo) == CellInfo.CONNECTION_SECONDARY_SERVING;
    }

    /**
     * @return The {@link CellInfo} {@code CONNECTION_*} status for the cell, or
     * {@link CellInfo#CONNECTION_UNKNOWN} below API 28 where the API is not available.
     */
    private static int getConnectionStatus(CellInfo cellInfo)
    {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
        {
            return cellInfo.getCellConnectionStatus();
        }

        return CellInfo.CONNECTION_UNKNOWN;
    }

    /**
     * Pull out the appropriate values from the {@link ScanResult}, and create a {@link WifiBeaconRecord}.
     *
     * @param apScanResult The scan result to pull the Wi-Fi data from.
     * @return The Wi-Fi record to send to any listeners.
     * @since 0.1.2
     */
    private WifiRecordWrapper generateWiFiBeaconSurveyRecord(ScanResult apScanResult, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        final String bssid = apScanResult.BSSID;

        // Validate that the required fields are present before proceeding further
        if (!validateWifiBeaconFields(bssid)) return null;

        final WifiBeaconRecordData.Builder dataBuilder = WifiBeaconRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(wifiRecordNumber.getAndIncrement());

        dataBuilder.setBssid(bssid);
        setWifiSignalStrength(dataBuilder, apScanResult.level);

        final String ssid = apScanResult.SSID;
        if (ssid != null) dataBuilder.setSsid(ssid);

        final short channel = WifiBeaconMessageConstants.convertFrequencyToChannelNumber(apScanResult.frequency);
        if (channel != -1)
        {
            dataBuilder.setChannel(Int32Value.newBuilder().setValue(channel).build());
        }

        final int frequency = apScanResult.frequency;
        if (frequency != -1 && frequency != 0)
        {
            dataBuilder.setFrequencyMhz(Int32Value.newBuilder().setValue(frequency).build());
        }

        final String capabilities = apScanResult.capabilities;
        if (capabilities != null && !capabilities.isEmpty())
        {
            final EncryptionType encryptionType = WifiUtils.getEncryptionType(capabilities);
            if (encryptionType != EncryptionType.UNKNOWN)
            {
                dataBuilder.setEncryptionType(encryptionType);
            }

            dataBuilder.setWps(BoolValue.newBuilder().setValue(WifiUtils.supportsWps(capabilities)).build());
        }

        if (apScanResult.isPasspointNetwork())
        {
            dataBuilder.setPasspoint(BoolValue.newBuilder().setValue(true).build());
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        {
            setWifiStandard(dataBuilder, apScanResult.getWifiStandard());
        }

        setWifiBandwidth(dataBuilder, apScanResult.channelWidth);

        final WifiBeaconRecord.Builder recordBuilder = WifiBeaconRecord.newBuilder();
        recordBuilder.setMessageType(WifiBeaconMessageConstants.WIFI_BEACON_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        // Check if this SSID is in the exclusion list
        final boolean isExcluded = ssidExclusionManager.isExcluded(ssid);

        final int centerFrequency = WifiUtils.getCenterFrequency(frequency, dataBuilder.getBandwidth(),
                apScanResult.centerFreq0, apScanResult.centerFreq1);

        return new WifiRecordWrapper(recordBuilder.build(), apScanResult.capabilities, isExcluded, centerFrequency);
    }

    /**
     * Sets the record's signal strength only when Android measured one. An access point listed
     * without a reading (see {@link WifiUtils#isMeasuredRssi(int)}) keeps the record, since it was
     * heard, but leaves the field unset so no sink stores or streams a false 0 dBm.
     * <p>
     * Visible for testing.
     *
     * @param dataBuilder The record builder to set the signal strength on.
     * @param rssiDbm     The {@link ScanResult#level} reported by Android.
     */
    static void setWifiSignalStrength(WifiBeaconRecordData.Builder dataBuilder, int rssiDbm)
    {
        if (WifiUtils.isMeasuredRssi(rssiDbm))
        {
            dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(rssiDbm).build());
        } else
        {
            Timber.v("Wi-Fi scan listed %s with no signal measurement (level %d)", dataBuilder.getBssid(), rssiDbm);
        }
    }

    /**
     * Pull out the appropriate values from the {@link android.bluetooth.le.ScanResult}, and create a {@link BluetoothRecord}.
     *
     * @param result The scan result to pull the Bluetooth data from.
     * @return The Bluetooth record to send to any listeners.
     * @since 1.0.0
     */
    private BluetoothRecord generateBluetoothSurveyRecord(android.bluetooth.le.ScanResult result, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        return generateBluetoothSurveyRecord(result, result.getDevice(), result.getRssi(), result.getTxPower(), deviceTime, elapsedTimeMillis, true);
    }

    /**
     * Pull out the appropriate values, and create a {@link BluetoothRecord}.
     *
     * @param scanResult Will be null for classic scan results, but will be present in the new approach.
     * @param numbered   True to give the record the next record number; false for a record only the
     *                   live views see, so the survey's record numbers stay sequential.
     * @return The Bluetooth record to send to any listeners.
     * @since 1.0.0
     */
    private BluetoothRecord generateBluetoothSurveyRecord(android.bluetooth.le.ScanResult scanResult, BluetoothDevice device, int rssi, int txPowerLevel, ZonedDateTime deviceTime, long elapsedTimeMillis, boolean numbered)
    {
        final String sourceAddress = device.getAddress();

        // Validate that the required fields are present before proceeding further
        if (!validateBluetoothFields(sourceAddress)) return null;

        final boolean hasBluetoothConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || ActivityCompat.checkSelfPermission(context,
                Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;

        final BluetoothRecordData.Builder dataBuilder = BluetoothRecordData.newBuilder();

        if (gpsListener != null)
        {
            @SuppressLint("MissingPermission") final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        if (numbered) dataBuilder.setRecordNumber(bluetoothRecordNumber.getAndIncrement());

        dataBuilder.setSourceAddress(sourceAddress);

        if (rssi != UNSET_RSSI)
        {
            dataBuilder.setSignalStrength(FloatValue.newBuilder().setValue(rssi).build());
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && hasBluetoothConnect)
        {
            dataBuilder.setAddressType(BluetoothMessageConstants.mapOsAddressTypeToProto(device.getAddressType()));
        }

        // The TX Power seems to never be set (a value of 127 indicates unset). However, I am including
        // the code here in case it starts being populated in a future version of Android, or if a specific phone model
        // reports it.
        if (txPowerLevel != UNSET_TX_POWER_LEVEL)
        {
            dataBuilder.setTxPower(FloatValue.newBuilder().setValue(txPowerLevel).build());
        }

        final ScanRecord scanRecord = scanResult != null ? scanResult.getScanRecord() : null;
        String otaDeviceName = scanRecord != null ? BluetoothNameUtils.clean(scanRecord.getDeviceName()) : "";
        if (otaDeviceName.isEmpty())
        {
            if (hasBluetoothConnect)
            {
                otaDeviceName = BluetoothNameUtils.clean(device.getName());
            } else
            {
                Timber.e("Unable to get the device name, missing BLUETOOTH_CONNECT permission");
            }
        }
        dataBuilder.setOtaDeviceName(otaDeviceName);

        // BluetoothLeScanner only ever reports LE advertisements, so a record built from a
        // ScanResult was definitively observed over LE. Note this is not gated on BLUETOOTH_CONNECT,
        // because it follows from which scanner produced the result rather than from a
        // permission-gated API call.
        //
        // The Classic path is deliberately left unset. Android's startDiscovery() also surfaces BLE
        // devices through ACTION_FOUND, and BluetoothDevice#getType() reports the stack's cached
        // idea of device capability rather than the radio a given packet arrived on, so BR/EDR
        // cannot be proven for those records. Do not "complete" this by setting BR_EDR there.
        final boolean observedOverLe = scanResult != null;
        if (observedOverLe)
        {
            dataBuilder.setTechnology(Technology.LE);
        }

        if (hasBluetoothConnect)
        {
            SupportedTechnologies supportedTech = BluetoothMessageConstants.getSupportedTechnologies(device.getType());

            // The stack caches what it has learned about an address, so a dual mode device that the
            // phone only ever met over BR/EDR keeps reporting DEVICE_TYPE_CLASSIC. Receiving an LE
            // advertisement from that same address proves it supports LE, so widen the value rather
            // than record one the observation itself contradicts. This only ever widens BR_EDR to
            // DUAL; every other value is passed through untouched.
            if (observedOverLe && supportedTech == SupportedTechnologies.BR_EDR)
            {
                supportedTech = SupportedTechnologies.DUAL;
            }

            if (supportedTech != null && supportedTech != SupportedTechnologies.UNKNOWN)
            {
                dataBuilder.setSupportedTechnologies(supportedTech);
            }
        }

        BluetoothClass bluetoothClass = null;
        if (hasBluetoothConnect)
        {
            bluetoothClass = device.getBluetoothClass();
        }
        if (bluetoothClass != null)
        {
            final int deviceClass = bluetoothClass.getDeviceClass();

            // First use the device class, and if it is -1, then use the major device class when setting it on the data builder
            int deviceClassToUse = (deviceClass == 0 || deviceClass == BluetoothClass.Device.Major.UNCATEGORIZED)
                    ? bluetoothClass.getMajorDeviceClass()
                    : deviceClass;
            if (deviceClassToUse != 0 && deviceClassToUse != BluetoothClass.Device.Major.UNCATEGORIZED)
            {
                dataBuilder.setDeviceClass(Integer.toHexString(deviceClassToUse));
            }
        }

        if (scanRecord != null)
        {
            List<String> uuid16Services = null;
            List<ParcelUuid> serviceUuids = scanRecord.getServiceUuids();
            if (null != serviceUuids && !serviceUuids.isEmpty())
            {
                uuid16Services = new ArrayList<>();
                for (ParcelUuid u : serviceUuids)
                {
                    uuid16Services.add(u.getUuid().toString());
                }
            }
            if (uuid16Services != null) dataBuilder.addAllServiceUuids(uuid16Services);

            Integer companyId = null;
            String mfgDataHex = null;

            /*
             * IMPORTANT: We use raw advertisement data instead of getManufacturerSpecificData() due to an
             * Android BLE API bug where getManufacturerSpecificData() sometimes returns data with extra bytes.
             *
             * Example from actual logs:
             * - Raw AD Type 0xFF data: A7 05 08 F5 EC 47 7F 80 33 92 E9 (11 bytes total)
             * - Expected: Company ID = 0x05A7, Data = 08 F5 EC 47 7F 80 33 92 E9
             * - But getManufacturerSpecificData() returns:
             *   Company ID: 05a7 (correct)
             *   Data: 060012202900ca0000080000000000000008f5ec477f803392e9 (wrong - has extra bytes)
             *
             * The API correctly extracts the company ID but the manufacturer data payload contains
             * extra bytes prepended that don't exist in the actual advertisement.
             *
             * Solution: Parse the raw advertisement data directly from getAdvertisingDataMap() (API 33+)
             * or fall back to the buggy API for older Android versions.
             */
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            {
                // Use raw advertisement data for accurate manufacturer data extraction
                Map<Integer, byte[]> advertisingDataMap = scanRecord.getAdvertisingDataMap();
                if (!advertisingDataMap.isEmpty())
                {
                    // AD Type 0xFF is manufacturer specific data
                    byte[] manufacturerRawData = advertisingDataMap.get(0xFF);
                    if (manufacturerRawData != null && manufacturerRawData.length >= 2)
                    {
                        // First 2 bytes are the company ID in little-endian format
                        companyId = ((manufacturerRawData[1] & 0xFF) << 8) | (manufacturerRawData[0] & 0xFF);

                        // Remaining bytes are the manufacturer data payload
                        if (manufacturerRawData.length > 2)
                        {
                            StringBuilder hexBuilder = new StringBuilder();
                            for (byte manufacturerRawDatum : manufacturerRawData)
                            {
                                hexBuilder.append(String.format("%02x", manufacturerRawDatum & 0xFF));
                            }
                            mfgDataHex = hexBuilder.toString();
                        }
                    }
                }
            } else
            {
                // Fall back to the potentially buggy API for older Android versions
                SparseArray<byte[]> manufacturerSpecificData = scanRecord.getManufacturerSpecificData();
                if (manufacturerSpecificData != null && manufacturerSpecificData.size() > 0)
                {
                    // It is expected that there will only be one entry for manufacturer specific data
                    for (int i = 0; i < manufacturerSpecificData.size(); i++)
                    {
                        companyId = manufacturerSpecificData.keyAt(i);
                        byte[] mfgDataBytes = manufacturerSpecificData.valueAt(i);
                        if (mfgDataBytes != null && mfgDataBytes.length > 0)
                        {
                            // Convert the manufacturer data payload to hex string
                            StringBuilder hexBuilder = new StringBuilder();
                            for (byte b : mfgDataBytes)
                            {
                                hexBuilder.append(String.format("%02x", b & 0xFF));
                            }
                            mfgDataHex = hexBuilder.toString();
                        }
                    }
                }
            }

            if (companyId != null) dataBuilder.setCompanyId(Integer.toHexString(companyId));
            if (mfgDataHex != null) dataBuilder.setMfgData(mfgDataHex);
        }

        final BluetoothRecord.Builder recordBuilder = BluetoothRecord.newBuilder();
        recordBuilder.setMessageType(BluetoothMessageConstants.BLUETOOTH_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Pull out the appropriate values from the {@link GnssMeasurement}, and create a {@link GnssRecord}.
     *
     * @param gnss   The GNSS measurement object to pull the data from.
     * @param agcMap The map of AGC values keyed by the constellation and frequency.
     * @return The GNSS record to send to any listeners.
     * @since 0.3.0
     */
    private GnssRecord generateGnssSurveyRecord(GnssMeasurement gnss, Map<ConstellationFreqKey, Float> agcMap, Map<Long, Boolean> usedInFixMap, ZonedDateTime deviceTime, long elapsedTimeMillis)
    {
        final GnssRecordData.Builder dataBuilder = GnssRecordData.newBuilder();

        if (gpsListener != null)
        {
            final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                if (lastKnownLocation.hasAccuracy())
                {
                    final FloatValue.Builder accuracy = FloatValue.newBuilder().setValue(lastKnownLocation.getAccuracy());
                    dataBuilder.setLatitudeStdDevM(accuracy);
                    dataBuilder.setLongitudeStdDevM(accuracy);
                }

                if (lastKnownLocation.hasVerticalAccuracy())
                {
                    dataBuilder.setAltitudeStdDevM(FloatValue.newBuilder()
                            .setValue(lastKnownLocation.getVerticalAccuracyMeters()));
                }

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapsedTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(gnssRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(gnssGroupNumber.get());
        dataBuilder.setDeviceModel(Build.MODEL);

        final Constellation constellation = GnssMessageConstants.getProtobufConstellation(gnss.getConstellationType());
        if (constellation != Constellation.UNKNOWN) dataBuilder.setConstellation(constellation);

        dataBuilder.setSpaceVehicleId(UInt32Value.newBuilder().setValue(gnss.getSvid()));

        // Left unset when no recent GnssStatus is available, or when the status did not mention
        // this satellite, so that an absent value keeps meaning "not reported" rather than "not
        // used".
        if (usedInFixMap != null)
        {
            final Boolean usedInFix = usedInFixMap.get(createSatelliteKey(gnss.getConstellationType(), gnss.getSvid()));
            if (usedInFix != null)
            {
                dataBuilder.setUsedInSolution(BoolValue.newBuilder().setValue(usedInFix));
            }
        }

        if (gnss.hasCarrierFrequencyHz())
        {
            dataBuilder.setCarrierFreqHz(UInt64Value.newBuilder().setValue((long) gnss.getCarrierFrequencyHz()));
        }

        if (gnss.hasAutomaticGainControlLevelDb())
        {
            dataBuilder.setAgcDb(FloatValue.newBuilder().setValue((float) gnss.getAutomaticGainControlLevelDb()));
        } else
        {
            Float agc = agcMap.get(new ConstellationFreqKey(gnss.getConstellationType(), (long) gnss.getCarrierFrequencyHz()));
            if (agc != null)
            {
                dataBuilder.setAgcDb(FloatValue.newBuilder().setValue(agc));
            }
        }

        dataBuilder.setCn0DbHz(FloatValue.newBuilder().setValue((float) gnss.getCn0DbHz()));

        final GnssRecord.Builder recordBuilder = GnssRecord.newBuilder();
        recordBuilder.setMessageType(GnssMessageConstants.GNSS_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Pull out the appropriate values from the cached location, and create a {@link GnssRecord}.
     *
     * @return The empty GNSS record to send to any listeners.
     * @since 1.8.0
     */
    private GnssRecord generateEmptyGnssSurveyRecord()
    {
        final GnssRecordData.Builder dataBuilder = GnssRecordData.newBuilder();
        final ZonedDateTime deviceTime = ZonedDateTime.now();
        final long elapseTimeMillis = SystemClock.elapsedRealtime();

        if (gpsListener != null)
        {
            final Location lastKnownLocation = gpsListener.getLatestLocation();
            if (lastKnownLocation != null)
            {
                dataBuilder.setLatitude(lastKnownLocation.getLatitude());
                dataBuilder.setLongitude(lastKnownLocation.getLongitude());
                dataBuilder.setAltitude((float) lastKnownLocation.getAltitude());
                dataBuilder.setAccuracy(MathUtils.roundAccuracy(lastKnownLocation.getAccuracy()));

                if (lastKnownLocation.hasAccuracy())
                {
                    final FloatValue.Builder accuracy = FloatValue.newBuilder().setValue(lastKnownLocation.getAccuracy());
                    dataBuilder.setLatitudeStdDevM(accuracy);
                    dataBuilder.setLongitudeStdDevM(accuracy);
                }

                if (lastKnownLocation.hasVerticalAccuracy())
                {
                    dataBuilder.setAltitudeStdDevM(FloatValue.newBuilder()
                            .setValue(lastKnownLocation.getVerticalAccuracyMeters()));
                }

                dataBuilder.setLocationAge(getLocationAgeMs(lastKnownLocation, elapseTimeMillis));

                if (lastKnownLocation.hasSpeed())
                {
                    float speed = FormatUtils.formatSpeed(lastKnownLocation.getSpeed());
                    if (speed != 0f)
                    {
                        dataBuilder.setSpeed(speed);
                    }
                }
            }
        }

        dataBuilder.setDeviceSerialNumber(deviceId);
        dataBuilder.setDeviceTime(NsUtils.getRfc3339String(deviceTime));
        dataBuilder.setMissionId(getMissionId());
        dataBuilder.setRecordNumber(gnssRecordNumber.getAndIncrement());
        dataBuilder.setGroupNumber(gnssGroupNumber.get());
        dataBuilder.setDeviceModel(Build.MODEL);

        final GnssRecord.Builder recordBuilder = GnssRecord.newBuilder();
        recordBuilder.setMessageType(GnssMessageConstants.GNSS_RECORD_MESSAGE_TYPE);
        recordBuilder.setVersion(BuildConfig.MESSAGING_API_VERSION);
        recordBuilder.setData(dataBuilder);

        return recordBuilder.build();
    }

    /**
     * Sets the LTE bandwidth on the record if it is valid, and if the current android version supports it.
     *
     * @param lteRecordBuilder The builder to set the bandwidth on.
     * @param cellIdentity     The {@link CellIdentityLte} to pull the bandwidth from.
     */
    private void setBandwidth(LteRecordData.Builder lteRecordBuilder, CellIdentityLte cellIdentity)
    {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P)
        {
            final int bandwidth = cellIdentity.getBandwidth();
            if (bandwidth != Integer.MAX_VALUE)
            {
                LteBandwidth lteBandwidth = switch (bandwidth)
                {
                    case 1_400 -> LteBandwidth.MHZ_1_4;
                    case 3_000 -> LteBandwidth.MHZ_3;
                    case 5_000 -> LteBandwidth.MHZ_5;
                    case 10_000 -> LteBandwidth.MHZ_10;
                    case 15_000 -> LteBandwidth.MHZ_15;
                    case 20_000 -> LteBandwidth.MHZ_20;
                    default -> null;
                };

                if (lteBandwidth != null) lteRecordBuilder.setLteBandwidth(lteBandwidth);
            }
        }
    }

    /**
     * Sets the Wi-Fi standard on the record if it is valid.
     *
     * @noinspection DuplicateBranchesInSwitch
     */
    private void setWifiStandard(WifiBeaconRecordData.Builder wifiBeaconBuilder, int androidWifiStandard)
    {
        Standard wifiStandard = switch (androidWifiStandard)
        {
            case ScanResult.WIFI_STANDARD_UNKNOWN, ScanResult.WIFI_STANDARD_LEGACY,
                 ScanResult.WIFI_STANDARD_11AD -> Standard.UNKNOWN;
            case ScanResult.WIFI_STANDARD_11N -> Standard.IEEE80211N;
            case ScanResult.WIFI_STANDARD_11AC -> Standard.IEEE80211AC;
            case ScanResult.WIFI_STANDARD_11AX -> Standard.IEEE80211AX;
            case ScanResult.WIFI_STANDARD_11BE -> Standard.IEEE80211BE;
            default -> Standard.UNKNOWN;
        };

        if (wifiStandard != Standard.UNKNOWN) wifiBeaconBuilder.setStandard(wifiStandard);
    }

    /**
     * Sets the Wi-Fi Bandwidth on the record.
     */
    private void setWifiBandwidth(WifiBeaconRecordData.Builder wifiBeaconBuilder, int androidWifiBandwidth)
    {
        WifiBandwidth wifiBandwidth = switch (androidWifiBandwidth)
        {
            case ScanResult.CHANNEL_WIDTH_20MHZ -> WifiBandwidth.MHZ_20;
            case ScanResult.CHANNEL_WIDTH_40MHZ -> WifiBandwidth.MHZ_40;
            case ScanResult.CHANNEL_WIDTH_80MHZ -> WifiBandwidth.MHZ_80;
            case ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> WifiBandwidth.MHZ_80_PLUS;
            case ScanResult.CHANNEL_WIDTH_160MHZ -> WifiBandwidth.MHZ_160;
            case ScanResult.CHANNEL_WIDTH_320MHZ -> WifiBandwidth.MHZ_320;
            default -> WifiBandwidth.UNKNOWN;
        };

        if (wifiBandwidth != WifiBandwidth.UNKNOWN) wifiBeaconBuilder.setBandwidth(wifiBandwidth);
    }

    /**
     * Extracts the current cell information from the service state and sets it on the provided
     * CDR event.
     */
    private void setCellInfo(CdrEvent cdrEvent, TelephonyManager telephonyManager)
    {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
                || ActivityCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
        {
            Timber.i("Don't have the required permissions for getting the current cell information for the CDR event");
            return;
        }

        setCellInfo(cdrEvent, telephonyManager.getServiceState());
    }

    private void setCellInfo(CdrEvent cdrEvent, ServiceState serviceState)
    {
        if (serviceState == null) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;

        serviceState.getNetworkRegistrationInfoList().forEach(info -> {
            final Domain domainEnum = DeviceStatusMessageConstants.convertDomain(info.getDomain());
            final NetworkType networkType = NetworkType.forNumber(info.getAccessNetworkTechnology());
            switch (domainEnum)
            {
                case PS:
                    // Ignore Wi-FI Packet Switched info
                    if (networkType == NetworkType.IWLAN)
                    {
                        return;
                    }
                    cdrEvent.setPacketSwitchedInformation(networkType, getCellIdentifier(info));
                    break;

                case CS:
                    cdrEvent.setCircuitSwitchedInformation(networkType, getCellIdentifier(info));
                    break;

                default:
                    Timber.i("Unhandled domain for the current service state domain=%s", info.getDomain());
            }
        });
    }

    /**
     * Pulls the cell identifying information from the provide info object and concatenates it into
     * a single string.
     *
     * @return The cell identity information in a string.
     */
    private String getCellIdentifier(android.telephony.NetworkRegistrationInfo info)
    {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
        {
            return "";
        }

        CellIdentity cellIdentity = info.getCellIdentity();
        if (cellIdentity instanceof CellIdentityNr nr)
        {
            return nr.getMccString() + "-" + nr.getMncString() + "-" + nr.getTac() + "-" + nr.getNci();
        } else if (cellIdentity instanceof CellIdentityLte lte)
        {
            return lte.getMccString() + "-" + lte.getMncString() + "-" + lte.getTac() + "-" + lte.getCi();
        } else if (cellIdentity instanceof CellIdentityWcdma wcdma)
        {
            return wcdma.getMccString() + "-" + wcdma.getMncString() + "-" + wcdma.getLac() + "-" + wcdma.getCid();
        } else if (cellIdentity instanceof CellIdentityCdma cdma)
        {
            return cdma.getSystemId() + "-" + cdma.getNetworkId() + "-" + cdma.getBasestationId();
        } else if (cellIdentity instanceof CellIdentityGsm gsm)
        {
            return gsm.getMccString() + "-" + gsm.getMncString() + "-" + gsm.getLac() + "-" + gsm.getCid();
        }

        return "";
    }

    /**
     * Validates the required fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     */
    private boolean validateGsmFields(int arfcn, int bsic, int signalStrength)
    {
        if (arfcn == Integer.MAX_VALUE || arfcn == -1)
        {
            Timber.v("The ARFCN is required to build a GSM Survey Record.");
            return false;
        }

        if (bsic == Integer.MAX_VALUE || bsic == -1)
        {
            Timber.v("The BSIC is required to build a GSM Survey Record.");
            return false;
        }

        if (signalStrength == Integer.MAX_VALUE)
        {
            Timber.v("The Signal Strength is required to build a GSM Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * Validates the required CDMA fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     */
    private boolean validateCdmaFields(int signalStrength, int ecio)
    {
        if (signalStrength == Integer.MAX_VALUE)
        {
            Timber.v("The Signal Strength is required to build a CDMA Survey Record.");
            return false;
        }

        if (ecio == Integer.MAX_VALUE)
        {
            Timber.v("The Ec/Io is required to build a CDMA Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * Validates the required fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     */
    private boolean validateUmtsFields(int uarfcn, int psc)
    {
        if (uarfcn == Integer.MAX_VALUE || uarfcn == -1)
        {
            Timber.v("The UARFCN is required to build a UMTS Survey Record.");
            return false;
        }

        if (psc == Integer.MAX_VALUE || psc == -1)
        {
            Timber.v("The PSC is required to build a UMTS Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * Validates the required fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     */
    private boolean validateLteFields(int earfcn, int pci, int rsrp)
    {
        if (earfcn == Integer.MAX_VALUE || earfcn == -1)
        {
            Timber.v("The EARFCN is required to build an LTE Survey Record.");
            return false;
        }

        if (pci == Integer.MAX_VALUE || pci == -1)
        {
            Timber.v("The PCI is required to build an LTE Survey Record.");
            return false;
        }

        if (rsrp == Integer.MAX_VALUE)
        {
            Timber.v("The RSRP is required to build an LTE Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * Validates the required arguments per:
     * <a href="https://messaging.networksurvey.app/#operation-publish-nr_message">NR Message Requirements</a>
     *
     * @return {@code true} if the provided fields are all valid, false if one or more is invalid.
     * @since 1.5.0
     */
    @RequiresApi(api = Build.VERSION_CODES.Q)
    private boolean validateNrFields(int nrarfcn, int pci)
    {
        if (nrarfcn == CellInfo.UNAVAILABLE)
        {
            Timber.v("NRARFCN is required to build an NR survey record");
            return false;
        }
        if (pci == CellInfo.UNAVAILABLE)
        {
            Timber.v("PCI is required to build an NR survey record");
            return false;
        }

        return true;
    }

    /**
     * Validates the required fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     * @since 0.1.2
     */
    private boolean validateWifiBeaconFields(String bssid)
    {
        if (bssid == null || bssid.isEmpty())
        {
            Timber.v("The BSSID is required to build a Wi-Fi Beacon Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * Validates the required fields.
     *
     * @return True if the provided fields are all valid, false if one or more is invalid.
     * @since 1.0.0
     */
    private boolean validateBluetoothFields(String sourceAddress)
    {
        if (sourceAddress == null || sourceAddress.isEmpty())
        {
            Timber.v("The Source Address is required to build a Bluetooth Survey Record.");
            return false;
        }

        return true;
    }

    /**
     * @return True while the phone is in a privacy zone, so records reach only the live screens and
     * the Watchlist.
     */
    private boolean isHoldingForPrivacyZone()
    {
        return privacyZoneHold.isHolding();
    }

    /**
     * Counts records that reached the survey's sinks, for the session totals. Records held for a
     * privacy zone are not counted: they are not recorded, and they are not "left out" either.
     */
    private void countRecords(RecordType type, int count)
    {
        if (networkSurveyService != null) networkSurveyService.onRecordsProcessed(type, count);
    }

    /**
     * Adds records that reached the survey's sinks to what the survey has found.
     *
     * @param listeners The listeners that got the records. Without a sink among them (only a live
     *                  screen is open) the records are not part of a survey.
     */
    private void keepFinds(RecordListeners<?> listeners, Consumer<SurveyFinds> add)
    {
        if (networkSurveyService != null && listeners.hasSinks()) networkSurveyService.onRecordsKept(add);
    }

    /**
     * Notify all the listeners that we have a new GSM Record available.
     *
     * @param gsmRecord The new GSM Survey Record to send to the listeners.
     */
    private void notifyGsmRecordListeners(GsmRecord gsmRecord)
    {
        if (gsmRecord == null) return;

        if (cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onGsmSurveyRecord(gsmRecord)))
        {
            countRecords(RecordType.CELLULAR, 1);
        }
    }

    /**
     * Notify all the listeners that we have a new CDMA Record available.
     *
     * @param cdmaRecord The new CDMA Survey Record to send to the listeners.
     */
    private void notifyCdmaRecordListeners(CdmaRecord cdmaRecord)
    {
        if (cdmaRecord == null) return;

        if (cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onCdmaSurveyRecord(cdmaRecord)))
        {
            countRecords(RecordType.CELLULAR, 1);
        }
    }

    /**
     * Notify all the listeners that we have a new UMTS Record available.
     *
     * @param umtsRecord The new UMTS Survey Record to send to the listeners.
     */
    private void notifyUmtsRecordListeners(UmtsRecord umtsRecord)
    {
        if (umtsRecord == null) return;

        if (cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onUmtsSurveyRecord(umtsRecord)))
        {
            countRecords(RecordType.CELLULAR, 1);
        }
    }

    /**
     * Notify all the listeners that we have a new LTE Record available.
     *
     * @param lteRecord The new LTE Survey Record to send to the listeners.
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyLteRecordListeners(LteRecord lteRecord)
    {
        if (lteRecord == null) return;

        if (cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onLteSurveyRecord(lteRecord)))
        {
            countRecords(RecordType.CELLULAR, 1);
        }
    }

    /**
     * Notify {@link #cellularSurveyRecordListeners} of a new NR record
     *
     * @param nrRecord The new NR Survey Record to send to the listeners
     * @since 1.5.0
     */
    private void notifyNrRecordListeners(NrRecord nrRecord)
    {
        if (nrRecord == null) return;

        if (cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onNrSurveyRecord(nrRecord)))
        {
            countRecords(RecordType.CELLULAR, 1);
        }
    }

    /**
     * Notifies all the listeners of a new batch of cellular records. This batch represents a single scan of the
     * towers this device can see. It can contain multiple technologies (e.g. NR and LTE), which is why it is a list of
     * generic messages and not a specific cellular protocol message.
     *
     * @param cellularRecords The batch of cellular records.
     * @param subscriptionId  The subscription ID (aka SIM ID) that the records are associated with.
     * @since 1.6.0
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyCellularListeners(List<CellularRecordWrapper> cellularRecords, int subscriptionId)
    {
        // The records in this batch were already counted, one by one, when each per-protocol
        // listener notify ran, so they are not counted again here.
        final boolean reachedSinks = cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER,
                l -> l.onCellularBatch(cellularRecords, subscriptionId));

        // Check for new towers if the preference is enabled and upload scanning is active. Inside a
        // privacy zone nothing is saved, the New towers list included.
        if (reachedSinks)
        {
            checkForNewTowers(cellularRecords);
            keepFinds(cellularSurveyRecordListeners, finds -> finds.onCellular(cellularRecords));
        }
    }

    /**
     * Notify {@link #cellularSurveyRecordListeners} of the current cellular network technology.
     *
     * @param technologyInfo The current network technology snapshot with pre-resolved display values.
     * @param subscriptionId The subscription ID (aka SIM ID) that the info is associated with.
     * @since 1.6.0
     */
    private void notifyNetworkTypeListeners(NetworkTechnologyInfo technologyInfo, int subscriptionId)
    {
        cellularSurveyRecordListeners.deliver(CELLULAR_LISTENER, l -> l.onNetworkType(technologyInfo, subscriptionId));
    }

    /**
     * Check if the serving cell is a new tower and show notification if enabled.
     *
     * @param cellularRecords The batch of cellular records to check
     */
    private void checkForNewTowers(List<CellularRecordWrapper> cellularRecords)
    {
        if (cellularRecords == null || cellularRecords.isEmpty()) return;

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        boolean newTowerAlertsEnabled = prefs.getBoolean(NetworkSurveyConstants.PROPERTY_NEW_TOWER_ALERTS_ENABLED, NetworkSurveyConstants.DEFAULT_NEW_TOWER_ALERTS_ENABLED);
        boolean uploadRunning = networkSurveyService != null && networkSurveyService.isUploadScanningActive();
        if (!NewTowerRegistry.shouldCheck(newTowerAlertsEnabled, uploadRunning)) return;

        // Find the serving cell
        for (CellularRecordWrapper cellularRecord : cellularRecords)
        {
            if (CellularUtils.isServingCell(cellularRecord.cellularRecord))
            {
                checkServingCellForNewTower(cellularRecord);
                break; // Only process the first serving cell
            }
        }
    }

    /**
     * Forgets the last serving cell checked, so the next upload session checks the cell the phone
     * is already on. A tower already on the New towers list never alerts again, and the tower
     * service's answers stay cached, so a cell checked recently is not asked about again.
     */
    void resetNewTowerDetection()
    {
        lastServingCellKey = null;
    }

    /**
     * Checks the serving cell against the tower service when it differs from the last one checked.
     * A check that fails is deliberately not retried on the next scan, so a tower service outage
     * does not spend the shared API quota on every scan: the tower is asked about again the next
     * time the phone connects to it after being on another cell, or in the next survey.
     *
     * @param cellularRecord The serving cell record to check
     */
    private void checkServingCellForNewTower(CellularRecordWrapper cellularRecord)
    {
        final TowerKey key = TowerKey.from(cellularRecord);

        // Only a cell that can be identified, and only when it differs from the last one checked
        if (key == null || key.equals(lastServingCellKey)) return;
        lastServingCellKey = key;

        newTowerDetector.check(key, cellularRecord);
    }

    /**
     * Notify all the listeners that we have a new group of 802.11 Beacon Records available.
     *
     * @param wifiBeaconRecords The new list 802.11 Beacon Survey Records to send to the listeners.
     * @since 0.1.2
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyWifiBeaconRecordListeners(List<WifiRecordWrapper> wifiBeaconRecords)
    {
        notifyWifiBeaconRecordListeners(wifiBeaconRecords, true);
    }

    /**
     * Gives Wi-Fi records to the listeners. The live views and the Watchlist get every record; the
     * sinks (files, streams, uploads) never get an excluded SSID, nothing at all while the phone is
     * in a privacy zone, and no NS Scout record heard inside a privacy zone.
     *
     * @param includeLiveViews False for NS Scout windows, whose live views get snapshots instead.
     */
    private void notifyWifiBeaconRecordListeners(List<WifiRecordWrapper> wifiBeaconRecords, boolean includeLiveViews)
    {
        if (wifiBeaconRecords == null || wifiBeaconRecords.isEmpty()) return;

        // Filter out excluded SSIDs for persistence and streaming
        final List<WifiRecordWrapper> nonExcludedRecords = wifiBeaconRecords.stream()
                .filter(record -> !record.isExcluded())
                .collect(Collectors.toList());
        final List<WifiRecordWrapper> sinkRecords = withoutRecordsHeardInZone(nonExcludedRecords);

        // Send ALL records (including excluded) to listeners that want them (UI display); send only
        // non-excluded records outside a privacy zone to logging/streaming listeners.
        final boolean reachedSinks = wifiSurveyRecordListeners.deliver(WIFI_LISTENER, listener -> {
            if (!includeLiveViews && listener instanceof ILiveScanView) return;
            if (!RecordListeners.reachesWhileHeld(listener))
            {
                listener.onWifiBeaconSurveyRecords(sinkRecords);
            } else
            {
                listener.onWifiBeaconSurveyRecords(listener.wantsExcludedRecords() ? wifiBeaconRecords : nonExcludedRecords);
            }
        });

        // Count only what the sinks got. An NS Scout window that closes after the last sink left
        // (the drain at Stop) reaches none; that sink's early copy already counted it.
        if (reachedSinks && (includeLiveViews || wifiSurveyRecordListeners.hasSinks()))
        {
            countRecords(RecordType.WIFI, sinkRecords.size());
            keepFinds(wifiSurveyRecordListeners, finds -> finds.onWifi(sinkRecords));
        }

        // Passive listeners (the Watchlist detector) always get all records, including excluded
        // SSIDs, so the user can be alerted on a network even when it is excluded from logging.
        passiveWifiSurveyRecordListeners.deliver(PASSIVE_WIFI_LISTENER, l -> l.onWifiBeaconSurveyRecords(wifiBeaconRecords));
    }

    /**
     * @return The records without the NS Scout records whose own capture-time fix puts them in a
     * privacy zone, or that arrived late with no place to check. A Scout record can be heard long
     * before it arrives, so the phone's current place alone does not decide it. The phone's own scans carry the phone's fix, which the
     * privacy zone hold already judges.
     */
    private List<WifiRecordWrapper> withoutRecordsHeardInZone(List<WifiRecordWrapper> records)
    {
        return records.stream().filter(record -> !isScoutRecordHeardInZone(record)).collect(Collectors.toList());
    }

    private boolean isScoutRecordHeardInZone(WifiRecordWrapper record)
    {
        if (record.getScoutDetails() == null) return false;
        final WifiBeaconRecordData data = record.getWifiBeaconRecord().getData();
        return privacyZoneHold.holdsPlace(data.getLatitude(), data.getLongitude(), (float) data.getAccuracy(), record.isLate());
    }

    /**
     * Notifies only the Wi-Fi listeners that are live views. Not counted as processed records.
     * Live views show excluded SSIDs too, so they get every record.
     *
     * @param wifiBeaconRecords The records, possibly empty.
     */
    private void notifyLiveWifiListeners(List<WifiRecordWrapper> wifiBeaconRecords)
    {
        if (wifiBeaconRecords.isEmpty()) return;

        wifiSurveyRecordListeners.deliverToLiveViews(WIFI_LISTENER, l -> l.onWifiBeaconSurveyRecords(wifiBeaconRecords));
    }

    /**
     * Notify all the listeners that we have a new single Bluetooth Record available.
     *
     * @param bluetoothRecord The new Bluetooth Survey Record to send to the listeners.
     * @since 1.0.0
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyBluetoothRecordListeners(BluetoothRecord bluetoothRecord)
    {
        if (bluetoothRecord == null) return;

        if (bluetoothSurveyRecordListeners.deliver(BLUETOOTH_LISTENER, l -> l.onBluetoothSurveyRecord(bluetoothRecord)))
        {
            countRecords(RecordType.BLUETOOTH, 1);
            keepFinds(bluetoothSurveyRecordListeners, finds -> finds.onBluetooth(Collections.singletonList(bluetoothRecord)));
        }
    }

    /**
     * Notifies only the listeners that are live views of a Bluetooth record the survey does not keep.
     * It is not counted as a processed record.
     *
     * @param bluetoothRecord The record, or null when it could not be built.
     */
    private void notifyLiveBluetoothListeners(BluetoothRecord bluetoothRecord)
    {
        if (bluetoothRecord == null) return;

        bluetoothSurveyRecordListeners.deliverToLiveViews(BLUETOOTH_LISTENER, l -> l.onBluetoothSurveyRecord(bluetoothRecord));
    }

    /**
     * Notify all the listeners that we have a new group of Bluetooth Records available.
     *
     * @param bluetoothRecords The new list Bluetooth Survey Records to send to the listeners.
     * @since 1.0.0
     */
    private void notifyBluetoothRecordListeners(List<BluetoothRecord> bluetoothRecords)
    {
        if (bluetoothRecords == null || bluetoothRecords.isEmpty()) return;

        if (bluetoothSurveyRecordListeners.deliver(BLUETOOTH_LISTENER, l -> l.onBluetoothSurveyRecords(bluetoothRecords)))
        {
            countRecords(RecordType.BLUETOOTH, bluetoothRecords.size());
            keepFinds(bluetoothSurveyRecordListeners, finds -> finds.onBluetooth(bluetoothRecords));
        }
    }

    /**
     * Notify all the listeners that we have a new GNSS Record available.
     *
     * @param gnssRecord The new GNSS Survey Record to send to the listeners.
     * @since 0.3.0
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyGnssRecordListeners(GnssRecord gnssRecord)
    {
        if (gnssRecord == null) return;

        if (gnssSurveyRecordListeners.deliver(GNSS_LISTENER, l -> l.onGnssSurveyRecord(gnssRecord)))
        {
            countRecords(RecordType.GNSS, 1);
            keepFinds(gnssSurveyRecordListeners, finds -> finds.onGnss(gnssRecord));
        }
    }

    private void finishCdrEvent(CdrEvent cdrEvent)
    {
        if (cdrEvent == null) return;

        cdrEvent.setMissionId(getMissionId());
        cdrEvent.setRecordNumber(cdrRecordNumber.getAndIncrement());
        setLocationAndNotifyListeners(cdrEvent, context);
    }

    /**
     * Notify all the listeners that we have a new CDR event available. Inside a privacy zone the
     * event is dropped, like any other record.
     *
     * @param cdrEvent The new CDR event to send to the listeners.
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyCdrListeners(CdrEvent cdrEvent)
    {
        if (cdrEvent == null) return;

        if (cdrListeners.deliver(CDR_LISTENER, l -> l.onCdrEvent(cdrEvent)))
        {
            countRecords(RecordType.CDR, 1);
        }
    }

    /**
     * Stamps the event with the location it got and sends it. The location also goes to the privacy
     * zone gate first: when only CDR runs the service requests no location updates, so this may be
     * the only fix the gate sees. The gate judges its age and accuracy like any other fix.
     */
    private void notifyCdrListenersAt(CdrEvent cdrEvent, Location location)
    {
        cdrEvent.setLocation(location);
        privacyZoneGate.onLocation(location);
        notifyCdrListeners(cdrEvent);
    }

    /**
     * Tries to get the current location and set it on the CDR event. If the current location is not ready, then an
     * async task is created and we try to wait for that to complete before sending the CDR event to listeners. If
     * the task does not finish in {@link #MAX_CDR_LOCATION_WAIT_TIME}, then we send the CDR event to listeners without
     * a location.
     * <p>
     * There is an edge case here where a user could turn off CDR logging while we are waiting for a location. If that
     * happens the CSV logging listener will be removed, so the CDR event would never be notified of the event. This
     * is why I am trying to keep the max wait time low.
     */
    private void setLocationAndNotifyListeners(CdrEvent cdrEvent, Context context)
    {
        // If the regular listener has a location that is not too old, then use that and don't worry about requesting one
        Location listenerLocation = gpsListener.getLatestLocation();
        if (listenerLocation != null)
        {
            long ageMs = SystemClock.elapsedRealtime() - NANOSECONDS.toMillis(listenerLocation.getElapsedRealtimeNanos());
            if (ageMs < 30_000)
            {
                notifyCdrListenersAt(cdrEvent, listenerLocation);
                return;
            }
        }

        // We could not get an existing location, request a new one
        final CancellationSignal cancellationSignal = new CancellationSignal();

        // Schedule a timer task that will cancel the location task if the location is not returned in `n` seconds
        final Timer cancellationTimer = new Timer();
        cancellationTimer.schedule(new TimerTask()
        {
            @Override
            public void run()
            {
                notifyCdrListeners(cdrEvent);
                Timber.i("Cancelling the CDR location request because the timeout of %d ms was reached", MAX_CDR_LOCATION_WAIT_TIME);
                cancellationSignal.cancel();
            }
        }, MAX_CDR_LOCATION_WAIT_TIME);

        Consumer<Location> locationConsumer = location -> {
            cancellationTimer.cancel();
            notifyCdrListenersAt(cdrEvent, location);
        };

        requestLocation(context, cancellationSignal, executorService, locationConsumer);
    }

    /**
     * Ask the Android API for this device's location as long as we have the right permissions.
     *
     * @param context            The context to use to check permissions.
     * @param cancellationSignal The cancellation signal that can be used to cancel the location request.
     * @param consumer           The consumer that will be passed the location once it is available.
     */
    private static void requestLocation(Context context,
                                        CancellationSignal cancellationSignal,
                                        ExecutorService executorService,
                                        Consumer<Location> consumer)
    {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
        {
            Timber.i("Location permissions not granted so the report's sent location could not be populated");
            return;
        }

        final LocationManager locationManager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
        if (locationManager != null)
        {
            final String provider = LocationUtils.getLocationProvider(locationManager);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            {
                try
                {
                    locationManager.getCurrentLocation(provider, cancellationSignal, executorService, consumer);
                } catch (SecurityException | OperationCanceledException e)
                {
                    // Fallback to getLastKnownLocation if getCurrentLocation fails due to security issues or a timeout cancellation
                    // This can happen on devices with certain security software (e.g., VLite SDK) or
                    // just because of a regular timeout.
                    Timber.w(e, "SecurityException when calling getCurrentLocation, falling back to getLastKnownLocation");
                    try
                    {
                        consumer.accept(locationManager.getLastKnownLocation(provider));
                    } catch (Exception fallbackException)
                    {
                        Timber.e(fallbackException, "Failed to get last known location as fallback");
                        consumer.accept(null);
                    }
                }
            } else
            {
                try
                {
                    consumer.accept(locationManager.getLastKnownLocation(provider));
                } catch (SecurityException e)
                {
                    Timber.w(e, "SecurityException when calling getLastKnownLocation");
                    consumer.accept(null);
                }
            }
        }
    }

    /**
     * Notify all the listeners that we have a new Device Status available. Device status is never
     * held for a privacy zone, so the fleet heartbeat keeps going; inside a zone it goes out with
     * every location cleared. Outside a zone each location (primary, GNSS, network) that lies
     * inside one is still cleared on its own, because the GNSS and network locations are each
     * provider's last fix, kept indefinitely, and can still be one taken inside a zone.
     *
     * @param deviceStatus The new Device Status Message to send to the listeners.
     * @since 1.1.0
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyDeviceStatusListeners(DeviceStatus deviceStatus)
    {
        if (deviceStatus == null) return;

        final DeviceStatus.Builder statusBuilder = deviceStatus.toBuilder();
        statusBuilder.setData(statusBuilder.getDataBuilder()
                .setMissionId(getMissionId())
                .setRecordNumber(deviceStatusRecordNumber.getAndIncrement()));
        final DeviceStatus status = privacyZoneHold.withoutLocationInZone(statusBuilder.build());

        deviceStatusListeners.deliver(DEVICE_STATUS_LISTENER, l -> l.onDeviceStatus(status));
    }

    /**
     * Notify all the listeners that we have a new Phone State available.
     *
     * @param phoneState The new Phone State Message to send to the listeners.
     */
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    void notifyPhoneStateListeners(PhoneState phoneState)
    {
        if (phoneState == null) return;

        if (phoneStateListeners.deliver(PHONE_STATE_LISTENER, l -> l.onPhoneState(phoneState)))
        {
            countRecords(RecordType.PHONE_STATE, 1);
        }
    }
}
