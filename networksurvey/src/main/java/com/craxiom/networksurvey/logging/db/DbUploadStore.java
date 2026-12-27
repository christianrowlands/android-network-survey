package com.craxiom.networksurvey.logging.db;

import android.content.Context;

import com.craxiom.messaging.GsmRecord;
import com.craxiom.messaging.GsmRecordData;
import com.craxiom.messaging.LteRecord;
import com.craxiom.messaging.LteRecordData;
import com.craxiom.messaging.NrRecord;
import com.craxiom.messaging.NrRecordData;
import com.craxiom.messaging.UmtsRecord;
import com.craxiom.messaging.UmtsRecordData;
import com.craxiom.messaging.WifiBeaconRecordData;
import com.craxiom.networksurvey.listeners.ICellularSurveyRecordListener;
import com.craxiom.networksurvey.listeners.IUploadRecordCountListener;
import com.craxiom.networksurvey.listeners.IWifiSurveyRecordListener;
import com.craxiom.networksurvey.logging.db.model.CdmaRecordEntity;
import com.craxiom.networksurvey.logging.db.model.GsmRecordEntity;
import com.craxiom.networksurvey.logging.db.model.LteRecordEntity;
import com.craxiom.networksurvey.logging.db.model.NrRecordEntity;
import com.craxiom.networksurvey.logging.db.model.SurveyedPointEntity;
import com.craxiom.networksurvey.logging.db.model.UmtsRecordEntity;
import com.craxiom.networksurvey.logging.db.model.WifiBeaconRecordEntity;
import com.craxiom.networksurvey.logging.db.uploader.beacondb.WifiOptOut;
import com.craxiom.networksurvey.model.CellularRecordWrapper;
import com.craxiom.networksurvey.model.WifiRecordWrapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import timber.log.Timber;

public class DbUploadStore implements ICellularSurveyRecordListener, IWifiSurveyRecordListener
{
    public static final int DISTANCE_MOVED_THRESHOLD_METERS = 35;
    public static final int ACCURACY_THRESHOLD_METERS = 100;
    public static final int EARTH_RADIUS_METERS = 6371000; // Earth's radius in meters
    private final SurveyDatabase database;
    private final ExecutorService executorService;
    private final SurveyedPointStore surveyedPointStore;

    // Store last known location per subscription ID
    private final Map<Integer, kotlin.Pair<Double, Double>> lastKnownCellularLocations = new HashMap<>();

    private volatile double lastWifiLatitude = Double.NaN;
    private volatile double lastWifiLongitude = Double.NaN;

    private IUploadRecordCountListener uploadRecordCountListener;

    public DbUploadStore(Context context)
    {
        database = SurveyDatabase.getInstance(context);
        executorService = Executors.newSingleThreadExecutor();
        surveyedPointStore = new SurveyedPointStore(database.surveyedPointDao(), SurveyedPointEntity.SOURCE_COMMUNITY);

        // Force database to open immediately to avoid race condition at boot time
        // Room databases are lazily opened - they don't open until the first DB operation
        // At boot, records can arrive before any operation triggers opening, causing isOpen() to return false
        executorService.execute(() -> {
            try
            {
                // Force database to open by accessing the underlying SQLite database
                database.getOpenHelper().getWritableDatabase();
                // Uploads may never run (targets disabled, auto upload off), so the surveyed
                // places cap is also enforced whenever a survey starts.
                SurveyedPointStore.trimIfNeeded(database.surveyedPointDao());
            } catch (Exception e)
            {
                Timber.e(e, "Failed to open database during initialization");
            }
        });
    }

    /**
     * Set the listener to be notified when records are written to the upload database.
     *
     * @param listener The listener to notify of upload counts
     */
    public void setUploadRecordCountListener(IUploadRecordCountListener listener)
    {
        uploadRecordCountListener = listener;
    }

    @Override
    public void onCellularBatch(List<CellularRecordWrapper> cellularGroup, int subscriptionId)
    {
        final long observedAt = System.currentTimeMillis();
        executorService.execute(() -> {
            // Surveyed places are gated on their own, independent of the upload thinning below.
            surveyedPointStore.observeCellular(cellularGroup, observedAt);

            final List<GsmRecordEntity> gsmRecords = new ArrayList<>();
            final List<CdmaRecordEntity> cdmaRecords = new ArrayList<>();
            final List<UmtsRecordEntity> umtsRecords = new ArrayList<>();
            final List<LteRecordEntity> lteRecords = new ArrayList<>();
            final List<NrRecordEntity> nrRecords = new ArrayList<>();

            // Every record in a batch carries the same location, so the location of the last
            // qualifying record stands in for the whole batch in the movement check below.
            double batchLatitude = 0d;
            double batchLongitude = 0d;

            for (CellularRecordWrapper cellularRecordWrapper : withoutSatellites(cellularGroup))
            {
                switch (cellularRecordWrapper.cellularProtocol)
                {
                    case NONE:
                        break;
                    case GSM:
                        GsmRecordData gsmRecordData = ((GsmRecord) cellularRecordWrapper.cellularRecord).getData();
                        if (shouldWriteGsmRecord(gsmRecordData))
                        {
                            GsmRecordEntity gsmEntity = mapGsmRecordToEntity(gsmRecordData);
                            gsmRecords.add(gsmEntity);
                            batchLatitude = gsmRecordData.getLatitude();
                            batchLongitude = gsmRecordData.getLongitude();
                        }
                        break;
                    case CDMA:
                        // Skip save CDMA records since we don't upload them
                        break;
                    case UMTS:
                        UmtsRecordData umtsRecordData = ((UmtsRecord) cellularRecordWrapper.cellularRecord).getData();
                        if (shouldWriteUmtsRecord(umtsRecordData))
                        {
                            UmtsRecordEntity umtsEntity = mapUmtsRecordToEntity(umtsRecordData);
                            umtsRecords.add(umtsEntity);
                            batchLatitude = umtsRecordData.getLatitude();
                            batchLongitude = umtsRecordData.getLongitude();
                        }
                        break;
                    case LTE:
                        LteRecordData lteRecordData = ((LteRecord) cellularRecordWrapper.cellularRecord).getData();
                        if (shouldWriteLteRecord(lteRecordData))
                        {
                            LteRecordEntity lteEntity = mapLteRecordToEntity(lteRecordData);
                            lteRecords.add(lteEntity);
                            batchLatitude = lteRecordData.getLatitude();
                            batchLongitude = lteRecordData.getLongitude();
                        }
                        break;
                    case NR:
                        NrRecordData nrRecordData = ((NrRecord) cellularRecordWrapper.cellularRecord).getData();
                        if (shouldWriteNrRecord(nrRecordData))
                        {
                            NrRecordEntity nrEntity = mapNrRecordToEntity(nrRecordData);
                            nrRecords.add(nrEntity);
                            batchLatitude = nrRecordData.getLatitude();
                            batchLongitude = nrRecordData.getLongitude();
                        }
                        break;
                }
            }

            // The movement check runs once per batch, mirroring the Wi-Fi path below. It used to
            // run inside each shouldWrite* check with an immediate write-back to
            // lastKnownCellularLocations, which meant the first qualifying record in a batch
            // claimed the location and every sibling record from the same scan (which shares that
            // location) was silently discarded. Which record won was vendor list order, so an NR
            // secondary cell could displace the LTE serving cell from uploads entirely.
            boolean hasCandidates = !gsmRecords.isEmpty() || !umtsRecords.isEmpty()
                    || !lteRecords.isEmpty() || !nrRecords.isEmpty();
            if (hasCandidates)
            {
                kotlin.Pair<Double, Double> lastLocation = lastKnownCellularLocations.get(subscriptionId);
                if (!hasMovedEnough(batchLatitude, batchLongitude, lastLocation))
                {
                    // Same effective location as the last stored batch, so skip all the records.
                    return;
                }
                lastKnownCellularLocations.put(subscriptionId, new kotlin.Pair<>(batchLatitude, batchLongitude));
            }

            if (!gsmRecords.isEmpty())
            {
                if (database.isOpen()) database.gsmRecordDao().insertRecords(gsmRecords);
            }
            if (!cdmaRecords.isEmpty())
            {
                if (database.isOpen()) database.cdmaRecordDao().insertRecords(cdmaRecords);
            }
            if (!umtsRecords.isEmpty())
            {
                if (database.isOpen()) database.umtsRecordDao().insertRecords(umtsRecords);
            }
            if (!lteRecords.isEmpty())
            {
                if (database.isOpen()) database.lteRecordDao().insertRecords(lteRecords);
            }
            if (!nrRecords.isEmpty())
            {
                if (database.isOpen()) database.nrRecordDao().insertRecords(nrRecords);
            }

            // Notify listener of total cellular records written
            if (uploadRecordCountListener != null)
            {
                int totalCellularRecords = gsmRecords.size() + cdmaRecords.size() +
                        umtsRecords.size() + lteRecords.size() + nrRecords.size();
                if (totalCellularRecords > 0)
                {
                    uploadRecordCountListener.onCellularUploadRecordsWritten(totalCellularRecords);
                }
            }
        });
    }

    @Override
    public void onWifiBeaconSurveyRecords(List<WifiRecordWrapper> allWifiBeaconRecords)
    {
        final long observedAt = System.currentTimeMillis();
        executorService.execute(() -> {
            // A point is marked as sent to BeaconDB later, so it only stands for networks BeaconDB may get
            surveyedPointStore.observeWifi(withoutOptedOut(allWifiBeaconRecords), observedAt);

            // BeaconDB takes what was heard where the phone is now; an NS Scout's backlog from
            // while it was out of range is saved to the other destinations only.
            final List<WifiRecordWrapper> wifiBeaconRecords = WifiRecordWrapper.withoutLate(allWifiBeaconRecords);

            final List<WifiBeaconRecordEntity> wifiRecords = new ArrayList<>();

            // The movement gate looks at the first record that may be uploaded
            final List<WifiRecordWrapper> located = uploadable(wifiBeaconRecords);

            if (!located.isEmpty())
            {
                WifiBeaconRecordData data = located.get(0).getWifiBeaconRecord().getData();

                double latitude = data.getLatitude();
                double longitude = data.getLongitude();

                if (hasMovedEnough(latitude, longitude, new kotlin.Pair<>(lastWifiLatitude, lastWifiLongitude)))
                {
                    lastWifiLatitude = latitude;
                    lastWifiLongitude = longitude;
                } else
                {
                    // Skip all the records because the location should be the same on all of them.
                    return;
                }
            }

            for (WifiRecordWrapper wifiRecordWrapper : located)
            {
                WifiBeaconRecordData wifiRecord = wifiRecordWrapper.getWifiBeaconRecord().getData();
                WifiBeaconRecordEntity wifiEntity = mapWifiRecordToEntity(wifiRecord);
                wifiRecords.add(wifiEntity);
            }

            if (!wifiRecords.isEmpty())
            {
                if (database.isOpen()) database.wifiRecordDao().insertRecords(wifiRecords);

                // Notify listener of Wi-Fi records written
                if (uploadRecordCountListener != null)
                {
                    uploadRecordCountListener.onWifiUploadRecordsWritten(wifiRecords.size());
                }
            }
        });
    }

    public void resetLastLocations()
    {
        executorService.execute(surveyedPointStore::reset);
        lastKnownCellularLocations.clear();
        lastWifiLatitude = Double.NaN;
        lastWifiLongitude = Double.NaN;
    }

    /**
     * The community databases work out where a tower stands from where phones heard it. A satellite
     * moves, so its cells would only add false towers. They are left out of these uploads alone; every
     * other destination still gets them.
     *
     * @return The records that are not known to be satellite cells, in their order.
     */
    static List<CellularRecordWrapper> withoutSatellites(List<CellularRecordWrapper> records)
    {
        final List<CellularRecordWrapper> towers = new ArrayList<>(records.size());
        for (CellularRecordWrapper wrapper : records)
        {
            if (!wrapper.isSatellite()) towers.add(wrapper);
        }
        return towers;
    }

    private boolean shouldWriteGsmRecord(GsmRecordData data)
    {
        if (isAccuracyBad(data.getAccuracy())) return false;

        // Yes, I know that 0.0 is a valid location, but I am filtering on 0.0 anyway
        double latitude = data.getLatitude();
        double longitude = data.getLongitude();
        boolean hasLocation = latitude != 0d && longitude != 0d;

        // First, check for a valid location
        if (!hasLocation) return false;

        // Finally, check if the record is complete. Neighbor records won't be complete.
        return data.hasMcc() &&
                data.hasMnc() &&
                data.hasLac() &&
                data.hasCi() &&
                data.hasSignalStrength();
    }

    private boolean shouldWriteUmtsRecord(UmtsRecordData data)
    {
        if (isAccuracyBad(data.getAccuracy())) return false;

        // Yes, I know that 0.0 is a valid location, but I am filtering on 0.0 anyway
        double latitude = data.getLatitude();
        double longitude = data.getLongitude();
        boolean hasLocation = latitude != 0d && longitude != 0d;

        // First, check for a valid location
        if (!hasLocation) return false;

        // Finally, check if the record is complete. Neighbor records won't be complete.
        return data.hasMcc() &&
                data.hasMnc() &&
                data.hasLac() &&
                data.hasCid() &&
                data.hasRscp();
    }

    private boolean shouldWriteLteRecord(LteRecordData data)
    {
        if (isAccuracyBad(data.getAccuracy())) return false;

        // Yes, I know that 0.0 is a valid location, but I am filtering on 0.0 anyway
        double latitude = data.getLatitude();
        double longitude = data.getLongitude();
        boolean hasLocation = latitude != 0d && longitude != 0d;

        // First, check for a valid location
        if (!hasLocation) return false;

        // Finally, check if the record is complete. Neighbor records won't be complete.
        return data.hasMcc() &&
                data.hasMnc() &&
                data.hasTac() &&
                data.hasEci() &&
                data.hasRsrp();
    }

    private boolean shouldWriteNrRecord(NrRecordData data)
    {
        if (isAccuracyBad(data.getAccuracy())) return false;

        // Yes, I know that 0.0 is a valid location, but I am filtering on 0.0 anyway
        double latitude = data.getLatitude();
        double longitude = data.getLongitude();
        boolean hasLocation = latitude != 0d && longitude != 0d;

        // First, check for a valid location
        if (!hasLocation) return false;

        // Finally, check if the record is complete. Neighbor records won't be complete.
        return data.hasMcc() &&
                data.hasMnc() &&
                data.hasTac() &&
                data.hasNci() &&
                data.hasSsRsrp();
    }

    /**
     * @return True if the record has moved at least {@link #DISTANCE_MOVED_THRESHOLD_METERS} from
     * the last location, false otherwise.
     */
    public static boolean hasMovedEnough(double latitude, double longitude, kotlin.Pair<Double, Double> lastLocation)
    {
        return hasMovedEnough(latitude, longitude, lastLocation, DISTANCE_MOVED_THRESHOLD_METERS);
    }

    /**
     * @return True if the record has moved at least {@code thresholdMeters} from the last
     * location (or there is no last location), false otherwise.
     */
    public static boolean hasMovedEnough(double latitude, double longitude, kotlin.Pair<Double, Double> lastLocation, int thresholdMeters)
    {
        if (lastLocation == null || Double.isNaN(lastLocation.getFirst()) || Double.isNaN(lastLocation.getSecond()))
        {
            return true; // Always allow first record
        }

        double lastLatitude = lastLocation.getFirst();
        double lastLongitude = lastLocation.getSecond();

        double dLat = Math.toRadians(latitude - lastLatitude);
        double dLon = Math.toRadians(longitude - lastLongitude);

        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lastLatitude)) * Math.cos(Math.toRadians(latitude)) *
                        Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));

        double distance = EARTH_RADIUS_METERS * c;

        return distance >= thresholdMeters;
    }

    /**
     * A phone scan shares one location across the batch. An NS Scout window spans seconds and each
     * record has the place it was heard (or none when no phone fix was close), so every record is
     * checked on its own: it needs a location and a good accuracy. Hidden and opted-out networks
     * (see {@link WifiOptOut}) are never queued.
     *
     * @return The records that may be uploaded to BeaconDB, in their order.
     */
    static List<WifiRecordWrapper> uploadable(List<WifiRecordWrapper> records)
    {
        final List<WifiRecordWrapper> eligible = new ArrayList<>();
        for (WifiRecordWrapper wrapper : records)
        {
            final WifiBeaconRecordData data = wrapper.getWifiBeaconRecord().getData();
            if (data.getLatitude() != 0d && data.getLongitude() != 0d && !isAccuracyBad(data.getAccuracy())
                    && !isOptedOut(wrapper))
            {
                eligible.add(wrapper);
            }
        }
        return eligible;
    }

    /**
     * The community survey point for a Wi-Fi batch is later marked as sent to BeaconDB, so it is
     * built only from the networks BeaconDB may get. A batch of only hidden or opted-out networks
     * makes no community point.
     *
     * @return The records without the hidden and opted-out networks (see {@link WifiOptOut}), in
     * their order.
     */
    static List<WifiRecordWrapper> withoutOptedOut(List<WifiRecordWrapper> records)
    {
        final List<WifiRecordWrapper> kept = new ArrayList<>(records.size());
        for (WifiRecordWrapper wrapper : records)
        {
            if (wrapper.getWifiBeaconRecord() == null || !isOptedOut(wrapper)) kept.add(wrapper);
        }
        return kept;
    }

    private static boolean isOptedOut(WifiRecordWrapper wrapper)
    {
        return WifiOptOut.isExcludedFromBeaconDb(wrapper.getWifiBeaconRecord().getData().getSsid());
    }

    /**
     * Checks to see if the accuracy is within the acceptable range.
     *
     * @return True if the accuracy is bad, false otherwise.
     */
    private static boolean isAccuracyBad(int accuracy)
    {
        return accuracy <= 0 || accuracy > ACCURACY_THRESHOLD_METERS;
    }

    private GsmRecordEntity mapGsmRecordToEntity(GsmRecordData record)
    {
        GsmRecordEntity entity = new GsmRecordEntity();
        entity.deviceSerialNumber = record.getDeviceSerialNumber();
        entity.deviceName = record.getDeviceName();
        entity.deviceTime = record.getDeviceTime();
        entity.latitude = record.getLatitude();
        entity.longitude = record.getLongitude();
        entity.altitude = record.getAltitude();
        entity.missionId = record.getMissionId();
        entity.recordNumber = record.getRecordNumber();
        entity.groupNumber = record.getGroupNumber();
        entity.accuracy = record.getAccuracy();
        entity.locationAge = record.getLocationAge();
        entity.speed = record.getSpeed();

        entity.mcc = record.hasMcc() ? record.getMcc().getValue() : null;
        entity.mnc = record.hasMnc() ? record.getMnc().getValue() : null;
        entity.lac = record.hasLac() ? record.getLac().getValue() : null;
        entity.ci = record.hasCi() ? record.getCi().getValue() : null;
        entity.arfcn = record.hasArfcn() ? record.getArfcn().getValue() : null;
        entity.bsic = record.hasBsic() ? record.getBsic().getValue() : null;
        entity.signalStrength = record.hasSignalStrength() ? record.getSignalStrength().getValue() : null;
        entity.ta = record.hasTa() ? record.getTa().getValue() : null;
        entity.servingCell = record.hasServingCell() ? record.getServingCell().getValue() : null;
        entity.provider = record.getProvider();
        entity.slot = record.hasSlot() ? record.getSlot().getValue() : null;

        return entity;
    }

    private UmtsRecordEntity mapUmtsRecordToEntity(UmtsRecordData record)
    {
        UmtsRecordEntity entity = new UmtsRecordEntity();
        entity.deviceSerialNumber = record.getDeviceSerialNumber();
        entity.deviceName = record.getDeviceName();
        entity.deviceTime = record.getDeviceTime();
        entity.latitude = record.getLatitude();
        entity.longitude = record.getLongitude();
        entity.altitude = record.getAltitude();
        entity.missionId = record.getMissionId();
        entity.recordNumber = record.getRecordNumber();
        entity.groupNumber = record.getGroupNumber();
        entity.accuracy = record.getAccuracy();
        entity.locationAge = record.getLocationAge();
        entity.speed = record.getSpeed();

        entity.mcc = record.hasMcc() ? record.getMcc().getValue() : null;
        entity.mnc = record.hasMnc() ? record.getMnc().getValue() : null;
        entity.lac = record.hasLac() ? record.getLac().getValue() : null;
        entity.cid = record.hasCid() ? record.getCid().getValue() : null;
        entity.uarfcn = record.hasUarfcn() ? record.getUarfcn().getValue() : null;
        entity.psc = record.hasPsc() ? record.getPsc().getValue() : null;
        entity.rscp = record.hasRscp() ? record.getRscp().getValue() : null;
        entity.signalStrength = record.hasSignalStrength() ? record.getSignalStrength().getValue() : null;
        entity.ecno = record.hasEcno() ? record.getEcno().getValue() : null;
        entity.servingCell = record.hasServingCell() ? record.getServingCell().getValue() : null;
        entity.provider = record.getProvider();
        entity.slot = record.hasSlot() ? record.getSlot().getValue() : null;

        return entity;
    }

    private LteRecordEntity mapLteRecordToEntity(LteRecordData record)
    {
        LteRecordEntity entity = new LteRecordEntity();
        entity.deviceSerialNumber = record.getDeviceSerialNumber();
        entity.deviceName = record.getDeviceName();
        entity.deviceTime = record.getDeviceTime();
        entity.latitude = record.getLatitude();
        entity.longitude = record.getLongitude();
        entity.altitude = record.getAltitude();
        entity.missionId = record.getMissionId();
        entity.recordNumber = record.getRecordNumber();
        entity.groupNumber = record.getGroupNumber();
        entity.accuracy = record.getAccuracy();
        entity.locationAge = record.getLocationAge();
        entity.speed = record.getSpeed();

        entity.mcc = record.hasMcc() ? record.getMcc().getValue() : null;
        entity.mnc = record.hasMnc() ? record.getMnc().getValue() : null;
        entity.tac = record.hasTac() ? record.getTac().getValue() : null;
        entity.eci = record.hasEci() ? record.getEci().getValue() : null;
        entity.earfcn = record.hasEarfcn() ? record.getEarfcn().getValue() : null;
        entity.pci = record.hasPci() ? record.getPci().getValue() : null;
        entity.rsrp = record.hasRsrp() ? record.getRsrp().getValue() : null;
        entity.rsrq = record.hasRsrq() ? record.getRsrq().getValue() : null;
        entity.ta = record.hasTa() ? record.getTa().getValue() : null;
        entity.servingCell = record.hasServingCell() ? record.getServingCell().getValue() : null;
        entity.lteBandwidth = record.getLteBandwidth().name();
        entity.provider = record.getProvider();
        entity.signalStrength = record.hasSignalStrength() ? record.getSignalStrength().getValue() : null;
        entity.cqi = record.hasCqi() ? record.getCqi().getValue() : null;
        entity.slot = record.hasSlot() ? record.getSlot().getValue() : null;
        entity.snr = record.hasSnr() ? record.getSnr().getValue() : null;

        return entity;
    }

    private NrRecordEntity mapNrRecordToEntity(NrRecordData record)
    {
        NrRecordEntity entity = new NrRecordEntity();
        entity.deviceSerialNumber = record.getDeviceSerialNumber();
        entity.deviceName = record.getDeviceName();
        entity.deviceTime = record.getDeviceTime();
        entity.latitude = record.getLatitude();
        entity.longitude = record.getLongitude();
        entity.altitude = record.getAltitude();
        entity.missionId = record.getMissionId();
        entity.recordNumber = record.getRecordNumber();
        entity.groupNumber = record.getGroupNumber();
        entity.accuracy = record.getAccuracy();
        entity.locationAge = record.getLocationAge();
        entity.speed = record.getSpeed();

        entity.mcc = record.hasMcc() ? record.getMcc().getValue() : null;
        entity.mnc = record.hasMnc() ? record.getMnc().getValue() : null;
        entity.tac = record.hasTac() ? record.getTac().getValue() : null;
        entity.nci = record.hasNci() ? record.getNci().getValue() : null;
        entity.narfcn = record.hasNarfcn() ? record.getNarfcn().getValue() : null;
        entity.pci = record.hasPci() ? record.getPci().getValue() : null;
        entity.ssRsrp = record.hasSsRsrp() ? record.getSsRsrp().getValue() : null;
        entity.ssRsrq = record.hasSsRsrq() ? record.getSsRsrq().getValue() : null;
        entity.ssSinr = record.hasSsSinr() ? record.getSsSinr().getValue() : null;
        entity.csiRsrp = record.hasCsiRsrp() ? record.getCsiRsrp().getValue() : null;
        entity.csiRsrq = record.hasCsiRsrq() ? record.getCsiRsrq().getValue() : null;
        entity.csiSinr = record.hasCsiSinr() ? record.getCsiSinr().getValue() : null;
        entity.ta = record.hasTa() ? record.getTa().getValue() : null;
        entity.servingCell = record.hasServingCell() ? record.getServingCell().getValue() : null;
        entity.provider = record.getProvider();
        entity.slot = record.hasSlot() ? record.getSlot().getValue() : null;

        return entity;
    }

    private WifiBeaconRecordEntity mapWifiRecordToEntity(WifiBeaconRecordData record)
    {
        WifiBeaconRecordEntity entity = new WifiBeaconRecordEntity();
        entity.deviceSerialNumber = record.getDeviceSerialNumber();
        entity.deviceName = record.getDeviceName();
        entity.deviceTime = record.getDeviceTime();
        entity.latitude = record.getLatitude();
        entity.longitude = record.getLongitude();
        entity.altitude = record.getAltitude();
        entity.missionId = record.getMissionId();
        entity.recordNumber = record.getRecordNumber();
        entity.accuracy = record.getAccuracy();
        entity.locationAge = record.getLocationAge();
        entity.speed = record.getSpeed();

        entity.sourceAddress = record.getSourceAddress();
        entity.destinationAddress = record.getDestinationAddress();
        entity.bssid = record.getBssid();

        entity.beaconInterval = record.hasBeaconInterval() ? record.getBeaconInterval().getValue() : null;
        entity.serviceSetType = record.getServiceSetType().name();
        entity.ssid = record.getSsid();
        entity.supportedRates = record.getSupportedRates();
        entity.extendedSupportedRates = record.getExtendedSupportedRates();
        entity.cipherSuites = record.getCipherSuitesList().toString();
        entity.akmSuites = record.getAkmSuitesList().toString();
        entity.encryptionType = record.getEncryptionType().name();
        entity.wps = record.hasWps() ? record.getWps().getValue() : null;
        entity.passpoint = record.hasPasspoint() ? record.getPasspoint().getValue() : null;
        entity.bandwidth = record.getBandwidth().name();

        entity.channel = record.hasChannel() ? record.getChannel().getValue() : null;
        entity.frequencyMhz = record.hasFrequencyMhz() ? record.getFrequencyMhz().getValue() : null;
        entity.signalStrength = record.hasSignalStrength() ? record.getSignalStrength().getValue() : null;
        entity.snr = record.hasSnr() ? record.getSnr().getValue() : null;
        entity.nodeType = record.getNodeType().name();
        entity.standard = record.getStandard().name();

        return entity;
    }
}

