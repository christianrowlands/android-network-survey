package com.craxiom.networksurvey.mqtt;

import android.content.Context;

import com.craxiom.messaging.BluetoothRecord;
import com.craxiom.messaging.CdmaRecord;
import com.craxiom.messaging.DeviceStatus;
import com.craxiom.messaging.GnssRecord;
import com.craxiom.messaging.GsmRecord;
import com.craxiom.messaging.LteRecord;
import com.craxiom.messaging.NrRecord;
import com.craxiom.messaging.PhoneState;
import com.craxiom.messaging.UmtsRecord;
import com.craxiom.messaging.WatchlistEntryUpdate;
import com.craxiom.messaging.WatchlistMatch;
import com.craxiom.messaging.WifiBeaconRecord;
import com.craxiom.messaging.WifiClientRecord;
import com.craxiom.messaging.WifiProbeRequestRecord;
import com.craxiom.mqttlibrary.connection.BrokerConnectionInfo;
import com.craxiom.mqttlibrary.connection.DefaultMqttConnection;
import com.craxiom.networksurvey.constants.NetworkSurveyConstants;
import com.craxiom.networksurvey.listeners.IBluetoothSurveyRecordListener;
import com.craxiom.networksurvey.listeners.ICellularSurveyRecordListener;
import com.craxiom.networksurvey.listeners.IDeviceStatusListener;
import com.craxiom.networksurvey.listeners.IGnssSurveyRecordListener;
import com.craxiom.networksurvey.listeners.IPhoneStateListener;
import com.craxiom.networksurvey.listeners.IWatchlistListener;
import com.craxiom.networksurvey.listeners.IWifiClientSurveyRecordListener;
import com.craxiom.networksurvey.listeners.IWifiSurveyRecordListener;
import com.craxiom.networksurvey.model.WifiRecordWrapper;
import com.craxiom.networksurvey.util.DeviceNameStamper;
import com.google.protobuf.MessageOrBuilder;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import timber.log.Timber;

/**
 * Class for creating a connection to an MQTT server.
 * <p>
 * With a batch interval set ({@link #setBatchIntervalSeconds(int)}), survey records and device status
 * are held and sent together by a {@link MqttRecordBatcher} while a connection is open; watchlist
 * messages always go at once.
 *
 * @since 0.1.1
 */
public class MqttConnection extends DefaultMqttConnection implements ICellularSurveyRecordListener, IWifiSurveyRecordListener,
        IBluetoothSurveyRecordListener, IGnssSurveyRecordListener, IDeviceStatusListener, IPhoneStateListener, IWatchlistListener,
        IWifiClientSurveyRecordListener
{
    /**
     * When true, incoming survey records will be dropped instead of being queued for MQTT publishing.
     * This is used when the MQTT queue is full but other outputs (file logging, gRPC, etc.) are active
     * and should continue receiving data. This is the single source of truth for drop mode state.
     */
    private final AtomicBoolean dropMessages = new AtomicBoolean(false);

    private String effectiveDeviceName;
    private static final String MQTT_GSM_MESSAGE_TOPIC = "gsm_message";
    private static final String MQTT_CDMA_MESSAGE_TOPIC = "cdma_message";
    private static final String MQTT_UMTS_MESSAGE_TOPIC = "umts_message";
    private static final String MQTT_LTE_MESSAGE_TOPIC = "lte_message";
    private static final String MQTT_NR_MESSAGE_TOPIC = "nr_message";
    private static final String MQTT_WIFI_BEACON_MESSAGE_TOPIC = "80211_beacon_message";
    private static final String MQTT_WIFI_CLIENT_MESSAGE_TOPIC = "80211_client_message";
    private static final String MQTT_WIFI_PROBE_REQUEST_MESSAGE_TOPIC = "80211_probe_request_message";
    private static final String MQTT_BLUETOOTH_MESSAGE_TOPIC = "bluetooth_message";
    private static final String MQTT_GNSS_MESSAGE_TOPIC = "gnss_message";
    private static final String MQTT_DEVICE_STATUS_MESSAGE_TOPIC = "device_status_message";
    private static final String MQTT_WATCHLIST_MATCH_MESSAGE_TOPIC = "watchlist_match_message";
    private static final String MQTT_WATCHLIST_ENTRY_MESSAGE_TOPIC = "watchlist_entry_message";

    private final MqttRecordBatcher batcher = new MqttRecordBatcher(
            (topic, message) -> super.publishMessage(topic, message), this::getBatchCapacity);

    /** Seconds between batches, 0 to send each message as it is made. */
    private volatile int batchIntervalSeconds = NetworkSurveyConstants.DEFAULT_MQTT_BATCH_INTERVAL_SECONDS;

    /** True from a {@link #connect} until the next {@link #disconnect}, the span batching runs in. */
    private volatile boolean connectionOpen = false;

    @Override
    public void connect(Context context, BrokerConnectionInfo brokerConnectionInfo)
    {
        super.connect(context, brokerConnectionInfo);
        connectionOpen = true;
        batcher.start(batchIntervalSeconds);

        // Extract device name from MqttConnectionInfo if available and compute effective device name once
        String deviceName = null;
        if (brokerConnectionInfo instanceof MqttConnectionInfo)
        {
            deviceName = ((MqttConnectionInfo) brokerConnectionInfo).getDeviceName();
        }

        // Determine effective device name once during connection
        if (deviceName != null && !deviceName.isEmpty())
        {
            effectiveDeviceName = deviceName;
        } else
        {
            effectiveDeviceName = mqttClientId;
        }
    }

    /**
     * Sends whatever is held for the next batch, then disconnects.
     */
    @Override
    public synchronized void disconnect()
    {
        connectionOpen = false;
        batcher.stop();
        super.disconnect();
    }

    /**
     * Sets how often held messages are sent. A change applies at once to an open connection, which
     * first sends what it held.
     *
     * @param seconds Seconds between batches, 0 to send each message as it is made.
     */
    public synchronized void setBatchIntervalSeconds(int seconds)
    {
        if (seconds == batchIntervalSeconds) return;
        batchIntervalSeconds = seconds;
        if (connectionOpen) batcher.start(seconds);
    }

    /**
     * Holds survey records and device status for the next batch when batching is on, and sends
     * watchlist messages, and everything when batching is off, at once.
     */
    @Override
    protected void publishMessage(String mqttMessageTopic, MessageOrBuilder message)
    {
        if (sendsAtOnce(mqttMessageTopic) || !batcher.offer(mqttMessageTopic, message))
        {
            super.publishMessage(mqttMessageTopic, message);
        }
    }

    /** Watchlist messages are alerts and the device's watchlist, so they never wait for a batch. */
    private static boolean sendsAtOnce(String topic)
    {
        return MQTT_WATCHLIST_MATCH_MESSAGE_TOPIC.equals(topic) || MQTT_WATCHLIST_ENTRY_MESSAGE_TOPIC.equals(topic);
    }

    /** A batch is sent early once it holds as many messages as the queue allows. */
    private int getBatchCapacity()
    {
        final int limit = getStreamingQueueLimit();
        return limit > 0 ? limit : DEFAULT_HOLD_LIMIT;
    }

    /**
     * Sets whether MQTT messages should be dropped instead of queued.
     * This is used when the MQTT queue is full but other data outputs (file logging, gRPC, etc.)
     * are active and should continue receiving data.
     *
     * @param drop true to drop messages, false to resume normal operation
     */
    public void setDropMessages(boolean drop)
    {
        dropMessages.set(drop);
        if (drop)
        {
            Timber.d("MQTT drop mode enabled - messages will be dropped");
        } else
        {
            Timber.d("MQTT drop mode disabled - messages will be queued normally");
        }
    }

    /**
     * Atomically sets the drop mode state and returns the previous value.
     * This is used by the service to coordinate state transitions.
     *
     * @param drop the new drop mode state
     * @return the previous drop mode state
     */
    public boolean getAndSetDropMessages(boolean drop)
    {
        boolean wasDropping = dropMessages.getAndSet(drop);
        if (drop && !wasDropping)
        {
            Timber.d("MQTT drop mode enabled - messages will be dropped");
        } else if (!drop && wasDropping)
        {
            Timber.d("MQTT drop mode disabled - messages will be queued normally");
        }
        return wasDropping;
    }

    /**
     * @return true if messages are currently being dropped due to queue backpressure
     */
    public boolean isDropping()
    {
        return dropMessages.get();
    }

    @Override
    public void onGsmSurveyRecord(GsmRecord gsmRecord)
    {
        if (dropMessages.get()) return;

        gsmRecord = DeviceNameStamper.stamp(gsmRecord, effectiveDeviceName);

        publishMessage(MQTT_GSM_MESSAGE_TOPIC, gsmRecord);
    }

    @Override
    public void onCdmaSurveyRecord(CdmaRecord cdmaRecord)
    {
        if (dropMessages.get()) return;

        cdmaRecord = DeviceNameStamper.stamp(cdmaRecord, effectiveDeviceName);

        publishMessage(MQTT_CDMA_MESSAGE_TOPIC, cdmaRecord);
    }

    @Override
    public void onUmtsSurveyRecord(UmtsRecord umtsRecord)
    {
        if (dropMessages.get()) return;

        umtsRecord = DeviceNameStamper.stamp(umtsRecord, effectiveDeviceName);

        publishMessage(MQTT_UMTS_MESSAGE_TOPIC, umtsRecord);
    }

    @Override
    public void onLteSurveyRecord(LteRecord lteRecord)
    {
        if (dropMessages.get()) return;

        lteRecord = DeviceNameStamper.stamp(lteRecord, effectiveDeviceName);

        publishMessage(MQTT_LTE_MESSAGE_TOPIC, lteRecord);
    }

    @Override
    public void onNrSurveyRecord(NrRecord nrRecord)
    {
        if (dropMessages.get()) return;

        nrRecord = DeviceNameStamper.stamp(nrRecord, effectiveDeviceName);

        publishMessage(MQTT_NR_MESSAGE_TOPIC, nrRecord);
    }

    @Override
    public void onWifiBeaconSurveyRecords(List<WifiRecordWrapper> wifiBeaconRecords)
    {
        if (dropMessages.get()) return;

        wifiBeaconRecords.forEach(wifiRecord -> {
            WifiBeaconRecord wifiBeaconRecord = wifiRecord.getWifiBeaconRecord();
            wifiBeaconRecord = DeviceNameStamper.stamp(wifiBeaconRecord, effectiveDeviceName);
            publishMessage(MQTT_WIFI_BEACON_MESSAGE_TOPIC, wifiBeaconRecord);
        });
    }

    @Override
    public void onWifiClientRecords(List<WifiClientRecord> clientRecords)
    {
        if (dropMessages.get()) return;

        clientRecords.forEach(record -> publishMessage(MQTT_WIFI_CLIENT_MESSAGE_TOPIC,
                DeviceNameStamper.stamp(record, effectiveDeviceName)));
    }

    @Override
    public void onWifiProbeRequestRecords(List<WifiProbeRequestRecord> probeRecords)
    {
        if (dropMessages.get()) return;

        probeRecords.forEach(record -> publishMessage(MQTT_WIFI_PROBE_REQUEST_MESSAGE_TOPIC,
                DeviceNameStamper.stamp(record, effectiveDeviceName)));
    }

    @Override
    public void onBluetoothSurveyRecord(BluetoothRecord bluetoothRecord)
    {
        if (dropMessages.get()) return;

        bluetoothRecord = DeviceNameStamper.stamp(bluetoothRecord, effectiveDeviceName);

        publishMessage(MQTT_BLUETOOTH_MESSAGE_TOPIC, bluetoothRecord);
    }

    @Override
    public void onBluetoothSurveyRecords(List<BluetoothRecord> bluetoothRecords)
    {
        if (dropMessages.get()) return;

        bluetoothRecords.forEach(bluetoothRecord -> {
            bluetoothRecord = DeviceNameStamper.stamp(bluetoothRecord, effectiveDeviceName);
            publishMessage(MQTT_BLUETOOTH_MESSAGE_TOPIC, bluetoothRecord);
        });
    }

    @Override
    public void onGnssSurveyRecord(GnssRecord gnssRecord)
    {
        if (dropMessages.get()) return;

        gnssRecord = DeviceNameStamper.stamp(gnssRecord, effectiveDeviceName);

        publishMessage(MQTT_GNSS_MESSAGE_TOPIC, gnssRecord);
    }

    @Override
    public void onDeviceStatus(DeviceStatus deviceStatus)
    {
        if (dropMessages.get()) return;

        deviceStatus = DeviceNameStamper.stamp(deviceStatus, effectiveDeviceName);

        publishMessage(MQTT_DEVICE_STATUS_MESSAGE_TOPIC, deviceStatus);
    }

    @Override
    public void onPhoneState(PhoneState phoneState)
    {
        if (dropMessages.get()) return;

        phoneState = DeviceNameStamper.stamp(phoneState, effectiveDeviceName);

        // There are historical reasons as to why the phone state message rides on the device status topic
        // Might change this to its own topic in the NS Messaging API version 3 as a breaking change
        publishMessage(MQTT_DEVICE_STATUS_MESSAGE_TOPIC, phoneState);
    }

    @Override
    public void onWatchlistMatch(WatchlistMatch watchlistMatch)
    {
        if (dropMessages.get()) return;

        watchlistMatch = DeviceNameStamper.stamp(watchlistMatch, effectiveDeviceName);

        publishMessage(MQTT_WATCHLIST_MATCH_MESSAGE_TOPIC, watchlistMatch);
    }

    @Override
    public void onWatchlistEntryUpdate(WatchlistEntryUpdate watchlistEntryUpdate)
    {
        // Intentionally NOT gated by the app-level dropMessages flag: watchlist entry updates are tiny,
        // infrequent config events, not the cause of queue backpressure. The MQTT library can still drop
        // a message when its streaming queue limit is exceeded; a backend is healed by the snapshot
        // published on the next watchlist change or (re)connect.
        watchlistEntryUpdate = DeviceNameStamper.stamp(watchlistEntryUpdate, effectiveDeviceName);

        publishMessage(MQTT_WATCHLIST_ENTRY_MESSAGE_TOPIC, watchlistEntryUpdate);
    }
}
