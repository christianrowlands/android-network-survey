package com.craxiom.networksurvey.notification

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import com.craxiom.mqttlibrary.connection.ConnectionState
import com.craxiom.networksurvey.survey.engine.SkipReason
import com.craxiom.networksurvey.survey.model.Destination
import com.craxiom.networksurvey.survey.model.RecordType
import com.craxiom.networksurvey.survey.status.DestinationStatus
import com.craxiom.networksurvey.survey.status.LeftOutItem
import com.craxiom.networksurvey.survey.status.ScoutOutage
import com.craxiom.networksurvey.survey.status.StatusWord
import com.craxiom.networksurvey.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * One test per row of the survey notification state table: title, collapsed text, expanded text,
 * small icon, and chronometer for every state the service can be in.
 */
@RunWith(RobolectricTestRunner::class)
class SurveyNotificationBuilderTest {

    private lateinit var context: Context
    private lateinit var builder: SurveyNotificationBuilder

    private val sessionStart = 1_700_000_000_000L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        builder = SurveyNotificationBuilder(context)
    }

    private fun title(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
    private fun text(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
    private fun bigText(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)?.toString()
    private fun chronometer(n: Notification) = n.extras.getBoolean(NotificationCompat.EXTRA_SHOW_CHRONOMETER)
    private fun icon(n: Notification) = n.smallIcon.resId

    @Test
    fun idleService_showsSurveyInactiveWithNoTextOrChronometer() {
        val n = builder.build(SurveyNotificationState())

        assertEquals("Ready", title(n))
        assertNull(text(n))
        assertNull(bigText(n))
        assertFalse(chronometer(n))
        assertEquals(R.drawable.ic_notification_survey, icon(n))
    }

    @Test
    fun scoutOutForTenMinutes_titleSaysNoWifiAndTheLineSaysWhy() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true,
                scanningWifi = true,
                sessionStartMs = sessionStart,
                leftOut = listOf(LeftOutItem.Scout("NS-ABCD", ScoutOutage.OUT_OF_RANGE)),
                noWifiMinutes = 10,
            )
        )

        assertEquals("No Wi-Fi for 10 min", title(n))
        assertEquals("NS-ABCD is out of range, so Wi-Fi isn't being collected", text(n))
    }

    @Test
    fun scoutAndBluetoothOff_isOneMergedLine() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true,
                sessionStartMs = sessionStart,
                leftOut = listOf(LeftOutItem.Scout("NS-ABCD", ScoutOutage.BLUETOOTH_OFF, alsoBluetooth = true)),
            )
        )

        assertEquals("Surveying", title(n))
        assertEquals("Bluetooth is off, so Wi-Fi from NS-ABCD and Bluetooth aren't being collected", text(n))
    }

    @Test
    fun scoutOutage_comesBeforeTheDestinations_andNamesEveryScoutType() {
        val scoutTypes = listOf(RecordType.WIFI, RecordType.WIFI_CLIENTS, RecordType.WIFI_RAW)
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, communitySurvey = true, scanningCellular = true, scanningWifi = true,
                scanningWifiClients = true, savingRawFrames = true, sessionStartMs = sessionStart,
                destinationStatuses = mapOf(Destination.COMMUNITY to DestinationStatus(StatusWord.CANT_CONNECT)),
                leftOut = listOf(LeftOutItem.Scout("NS-ABCD", ScoutOutage.OUT_OF_RANGE, types = scoutTypes)),
            )
        )

        assertEquals("NS-ABCD is out of range, so Wi-Fi, Wi-Fi clients and Raw frames aren't being collected", text(n))
        // Nothing of the Scout's types is being collected, so Scanning lists Cellular alone
        assertTrue(bigText(n)!!, bigText(n)!!.endsWith("Scanning: Cellular"))
    }

    @Test
    fun aScoutTypeAlone_usesThePluralSentence() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, sessionStartMs = sessionStart,
                leftOut = listOf(LeftOutItem.Scout("NS-ABCD", ScoutOutage.OUT_OF_RANGE, types = listOf(RecordType.WIFI_CLIENTS))),
            )
        )

        assertEquals("NS-ABCD is out of range, so Wi-Fi clients aren't being collected", text(n))
    }

    @Test
    fun bluetoothOffMidSurvey_namesTheScoutTypesAndBluetooth() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, sessionStartMs = sessionStart, scanningBluetooth = true,
                leftOut = listOf(
                    LeftOutItem.Scout(
                        "NS-ABCD", ScoutOutage.BLUETOOTH_OFF, alsoBluetooth = true,
                        types = listOf(RecordType.WIFI, RecordType.WIFI_CLIENTS, RecordType.WIFI_RAW),
                    ),
                ),
            )
        )

        assertEquals("Bluetooth is off, so Wi-Fi from NS-ABCD, Wi-Fi clients, Raw frames and Bluetooth aren't being collected", text(n))
        assertFalse(bigText(n)!!, bigText(n)!!.contains("Scanning:"))
    }

    @Test
    fun theScoutTypes_areListedWhileRecorded() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, scanningWifi = true, scanningWifiClients = true, savingRawFrames = true, sessionStartMs = sessionStart,
            )
        )

        assertEquals("Log files\nScanning: Wi-Fi, Wi-Fi clients, Raw frames", bigText(n))
    }

    @Test
    fun fileLoggingOnly_listsLogFilesAndScannedProtocols() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, scanningCellular = true, scanningWifi = true, scanningGnss = true,
                phoneStateActive = true, sessionStartMs = sessionStart
            )
        )

        assertEquals("Surveying", title(n))
        assertEquals("Log files", text(n))
        assertEquals("Log files\nScanning: Cellular, Phone state, Wi-Fi, GNSS", bigText(n))
        assertTrue(chronometer(n))
        assertEquals(sessionStart, n.`when`)
        assertEquals(R.drawable.ic_notification_survey, icon(n))
    }

    @Test
    fun phoneWifiOff_staysBelowMqttDropping_andWifiStaysInTheScanningLine() {
        val n = builder.build(
            SurveyNotificationState(
                mqttState = ConnectionState.CONNECTED, mqttDropping = true, scanningWifi = true, sessionStartMs = sessionStart,
                leftOut = listOf(LeftOutItem.Type(RecordType.WIFI, SkipReason.RADIO_OFF)),
            )
        )

        assertEquals("MQTT messages dropping", text(n))
        assertEquals(
            "MQTT messages dropping\nWi-Fi is off, so Wi-Fi isn't being collected\nMQTT stream\nScanning: Wi-Fi",
            bigText(n),
        )
    }

    @Test
    fun scoutOutage_comesBeforeMqttDropping_andOtherLeftOutItemsAfterIt() {
        val state = SurveyNotificationState(
            mqttState = ConnectionState.CONNECTED, mqttDropping = true, scanningCellular = true, sessionStartMs = sessionStart,
            leftOut = listOf(
                LeftOutItem.Type(RecordType.BLUETOOTH, SkipReason.RADIO_OFF),
                LeftOutItem.Scout("NS-ABCD", ScoutOutage.OUT_OF_RANGE),
            ),
        )

        assertEquals(
            listOf(
                "NS-ABCD is out of range, so Wi-Fi isn't being collected",
                "MQTT messages dropping",
                "Bluetooth is off, so Bluetooth isn't being collected",
            ),
            builder.healthLines(state),
        )
        assertEquals("NS-ABCD is out of range, so Wi-Fi isn't being collected", text(builder.build(state)))
    }

    @Test
    fun leftOutItems_getALineEach() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, scanningCellular = true, sessionStartMs = sessionStart,
                leftOut = listOf(
                    LeftOutItem.Type(RecordType.BLUETOOTH, SkipReason.RADIO_OFF),
                    LeftOutItem.Dest(Destination.MQTT, SkipReason.NOT_CONFIGURED),
                ),
            )
        )
        val expanded = bigText(n)!!
        assertTrue(expanded, expanded.contains("Bluetooth is off, so Bluetooth isn't being collected"))
        assertTrue(expanded, expanded.contains("MQTT stream isn't set up"))
    }

    @Test
    fun mqttConnectedOnly_listsMqtt() {
        val n = builder.build(
            SurveyNotificationState(mqttState = ConnectionState.CONNECTED, scanningCellular = true, sessionStartMs = sessionStart)
        )

        assertEquals("Surveying", title(n))
        assertEquals("MQTT stream", text(n))
        assertEquals("MQTT stream\nScanning: Cellular", bigText(n))
        assertTrue(chronometer(n))
    }

    @Test
    fun mqttConnecting_showsConnectingLineCollapsedAndDestinationsExpanded() {
        val n = builder.build(
            SurveyNotificationState(
                mqttState = ConnectionState.CONNECTING, fileLogging = true, scanningCellular = true, sessionStartMs = sessionStart,
                destinationStatuses = mapOf(
                    Destination.LOG_FILES to DestinationStatus(StatusWord.SAVING),
                    Destination.MQTT to DestinationStatus(StatusWord.CONNECTING),
                ),
            )
        )

        assertEquals("Surveying", title(n))
        assertEquals("MQTT stream: Connecting", text(n))
        assertEquals("MQTT stream: Connecting\nLog files, MQTT stream\nScanning: Cellular", bigText(n))
    }

    @Test
    fun aStreamThatCantConnect_saysSo_andHealthyOrPausedDestinationsGetNoLine() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, mqttState = ConnectionState.CONNECTING, grpcState = ConnectionState.CONNECTED,
                communitySurvey = true, sessionStartMs = sessionStart,
                destinationStatuses = mapOf(
                    Destination.LOG_FILES to DestinationStatus(StatusWord.SAVING),
                    Destination.MQTT to DestinationStatus(StatusWord.CANT_CONNECT),
                    Destination.GRPC to DestinationStatus(StatusWord.LIVE),
                    Destination.COMMUNITY to DestinationStatus(StatusWord.COLLECTING),
                ),
            )
        )

        assertEquals("MQTT stream: Can't connect", text(n))
        assertFalse(bigText(n).orEmpty().contains("gRPC stream:"))
        assertFalse(bigText(n).orEmpty().contains("Community databases:"))
    }

    @Test
    fun loggingAndMqtt_listsBothInFixedOrder() {
        val n = builder.build(
            SurveyNotificationState(fileLogging = true, mqttState = ConnectionState.CONNECTED, scanningCellular = true, sessionStartMs = sessionStart)
        )

        assertEquals("Log files, MQTT stream", text(n))
    }

    @Test
    fun mqttDropMode_showsDroppingWithFileLoggingContinues() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, mqttState = ConnectionState.CONNECTED, mqttDropping = true,
                scanningCellular = true, sessionStartMs = sessionStart
            )
        )

        assertEquals("Surveying", title(n))
        assertEquals(context.getString(R.string.mqtt_drop_mode_title), text(n))
        assertEquals(
            context.getString(R.string.mqtt_drop_mode_title) + "\n" + context.getString(R.string.mqtt_drop_mode_subtitle) +
                "\nLog files, MQTT stream\nScanning: Cellular",
            bigText(n),
        )
        assertEquals(R.drawable.ic_notification_survey, icon(n))
    }

    @Test
    fun mqttDropMode_withoutLogFiles_doesNotClaimFileLoggingContinues() {
        val n = builder.build(
            SurveyNotificationState(
                mqttState = ConnectionState.CONNECTED, mqttDropping = true,
                scanningCellular = true, sessionStartMs = sessionStart
            )
        )

        assertEquals(context.getString(R.string.mqtt_drop_mode_title), text(n))
        assertEquals(
            context.getString(R.string.mqtt_drop_mode_title) + "\nMQTT stream\nScanning: Cellular",
            bigText(n),
        )
    }

    @Test
    fun backpressurePause_showsSurveysPausedWithNetworkInterrupted() {
        val n = builder.build(
            SurveyNotificationState(mqttState = ConnectionState.CONNECTED, pausedForBackpressure = true, sessionStartMs = sessionStart)
        )

        assertEquals("Paused", title(n))
        assertEquals("Network interrupted", text(n))
        assertEquals("Network interrupted\nMQTT stream", bigText(n))
        assertEquals(R.drawable.ic_pause, icon(n))
    }

    @Test
    fun batteryPause_showsSurveysPausedWithBatteryLevel() {
        val n = builder.build(
            SurveyNotificationState(fileLogging = true, pausedForBattery = true, batteryLevel = 14, sessionStartMs = sessionStart)
        )

        assertEquals("Paused", title(n))
        assertEquals("Battery low (14%)", text(n))
        assertEquals("Battery low (14%)\nLog files", bigText(n))
        assertEquals(R.drawable.ic_pause, icon(n))
    }

    @Test
    fun privacyZone_showsPausedWithoutTheZoneName() {
        val n = builder.build(
            SurveyNotificationState(fileLogging = true, scanningCellular = true, pausedForPrivacyZone = true, sessionStartMs = sessionStart)
        )

        assertEquals("Paused", title(n))
        // The lock screen never shows where the zone is
        assertEquals("Inside a privacy zone", text(n))
        assertEquals("Inside a privacy zone\nLog files\nScanning: Cellular", bigText(n))
        assertEquals(R.drawable.ic_pause, icon(n))
    }

    @Test
    fun batteryPauseOutranksStallAndDropMode() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, mqttState = ConnectionState.CONNECTED, mqttDropping = true,
                pausedForBattery = true, batteryLevel = 9, stalledMinutes = 10, sessionStartMs = sessionStart
            )
        )

        assertEquals("Paused", title(n))
        assertEquals("Battery low (9%)", text(n))
    }

    @Test
    fun stall_showsNoRecordsTitleWithDestinationsAsText() {
        val n = builder.build(
            SurveyNotificationState(fileLogging = true, scanningCellular = true, stalledMinutes = 5, sessionStartMs = sessionStart)
        )

        assertEquals("No records for 5 min", title(n))
        assertEquals("Log files", text(n))
        assertEquals("Log files\nScanning: Cellular", bigText(n))
        assertEquals(R.drawable.ic_pause, icon(n))
        assertTrue(chronometer(n))
    }

    @Test
    fun communitySurvey_listsOpenCellidAndBeaconDb() {
        val n = builder.build(
            SurveyNotificationState(communitySurvey = true, scanningCellular = true, scanningWifi = true, sessionStartMs = sessionStart)
        )

        assertEquals("Surveying", title(n))
        assertEquals("Community databases", text(n))
        assertEquals("Community databases\nScanning: Cellular, Wi-Fi", bigText(n))
    }

    @Test
    fun nsAnalyticsSurvey_listsNsAnalytics() {
        val n = builder.build(
            SurveyNotificationState(nsAnalytics = true, scanningCellular = true, phoneStateActive = true, sessionStartMs = sessionStart)
        )

        assertEquals("Surveying", title(n))
        assertEquals("NS Analytics", text(n))
        assertEquals("NS Analytics\nScanning: Cellular, Phone state", bigText(n))
    }

    @Test
    fun grpcConnected_appearsAsDestination() {
        val n = builder.build(
            SurveyNotificationState(fileLogging = true, grpcState = ConnectionState.CONNECTED, scanningCellular = true, sessionStartMs = sessionStart)
        )

        assertEquals("Log files, gRPC stream", text(n))
    }

    @Test
    fun grpcConnecting_showsConnectingLine() {
        val n = builder.build(
            SurveyNotificationState(
                grpcState = ConnectionState.CONNECTING, sessionStartMs = sessionStart,
                destinationStatuses = mapOf(Destination.GRPC to DestinationStatus(StatusWord.RECONNECTING)),
            )
        )

        assertEquals("Surveying", title(n))
        assertEquals("gRPC stream: Reconnecting", text(n))
    }

    @Test
    fun everythingAtOnce_listsAllDestinationsInOrder() {
        val n = builder.build(
            SurveyNotificationState(
                fileLogging = true, mqttState = ConnectionState.CONNECTED, grpcState = ConnectionState.CONNECTED,
                communitySurvey = true, nsAnalytics = true,
                scanningCellular = true, scanningWifi = true, scanningBluetooth = true, scanningGnss = true,
                phoneStateActive = true, cdrActive = true, sessionStartMs = sessionStart
            )
        )

        assertEquals("Log files, MQTT stream, gRPC stream, Community databases, NS Analytics", text(n))
        assertEquals(
            "Log files, MQTT stream, gRPC stream, Community databases, NS Analytics\nScanning: Cellular, Phone state, Wi-Fi, Bluetooth, GNSS, Call records",
            bigText(n)
        )
    }

    @Test
    fun disconnectingMqtt_doesNotCountAsActive() {
        val n = builder.build(SurveyNotificationState(mqttState = ConnectionState.DISCONNECTING))

        assertEquals("Ready", title(n))
        assertNull(text(n))
    }

    @Test
    fun notificationIsOngoingAndOnlyAlertsOnce() {
        val n = builder.build(SurveyNotificationState(fileLogging = true, sessionStartMs = sessionStart))

        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
        assertEquals(Notification.CATEGORY_SERVICE, n.category)
    }

    @Test
    fun overrideOn_addsUsingYourOwnSettingsToTheExpandedText() {
        val n = builder.build(SurveyNotificationState(fileLogging = true, overrideOn = true))
        assertEquals("Log files\nUsing your own settings", bigText(n))
    }
}
