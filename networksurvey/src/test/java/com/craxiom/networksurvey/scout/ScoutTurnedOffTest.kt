package com.craxiom.networksurvey.scout

import android.content.Context
import com.craxiom.networksurvey.board.v1.BoardInfo
import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.board.v1.BoardState
import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ConfigureResult
import com.craxiom.networksurvey.board.v1.ControlRequest
import com.craxiom.networksurvey.board.v1.ControlResponse
import com.craxiom.networksurvey.board.v1.HelloResult
import com.craxiom.networksurvey.board.v1.ResultCode
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutCharacteristic
import com.craxiom.networksurvey.scout.link.ScoutClock
import com.craxiom.networksurvey.scout.link.ScoutFraming
import com.craxiom.networksurvey.scout.link.ScoutLinkException
import com.craxiom.networksurvey.scout.link.ScoutLinkFailure
import com.craxiom.networksurvey.scout.link.ScoutNearbyScanner
import com.craxiom.networksurvey.scout.link.ScoutProtocol
import com.craxiom.networksurvey.scout.link.ScoutTransport
import com.craxiom.networksurvey.scout.link.ScoutTransportListener
import com.craxiom.networksurvey.scout.model.PairedScout
import com.craxiom.networksurvey.scout.model.ScoutState
import com.craxiom.networksurvey.scout.model.WifiSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * A Scout that says it is turning itself off (Status `BOARD_STATE_OFF`) reads Turned off, not Out
 * of range. The board stopped advertising, so the app tries again only while a survey or Wi-Fi
 * screen wants it, or on Connect or a new survey.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ScoutTurnedOffTest {
    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("scout-turned-off-test", Context.MODE_PRIVATE)
    private val store = ScoutStore(preferences)
    private val parent = Job()
    private val scout = PairedScout(
        "NS-02005E0091AA", ADDRESS, "91AA", BoardModel.BOARD_MODEL_LILYGO_T_DISPLAY_C5_VALUE, "", "0.2.0", 1, listOf(1, 2), 0,
    )
    private val opens = mutableListOf<Long>()

    /** True while the board is on: an attempt then connects, else it times out as a board that is off does. */
    private var boardOn = true
    private lateinit var board: ScriptedBoard

    @After
    fun tearDown() {
        parent.cancel()
        preferences.edit().clear().commit()
    }

    @Test
    fun aScoutThatTurnsItselfOff_duringASurvey_readsTurnedOff_andComesBackByItself() = runTest {
        val manager = manager(this)
        val survey = Any()
        manager.requestCapture(survey, ScoutCapture())
        runCurrent()
        assertTrue(manager.state.value.toString(), manager.state.value is ScoutState.Connected)

        turnOff()
        assertEquals(ScoutState.TurnedOff(manager.pairedScout.value!!), manager.state.value)

        // The survey wants it, so the attempts go on with the backoff, and it still reads Turned off
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertTrue(opens.size > 1)
        assertEquals(ScoutState.TurnedOff(manager.pairedScout.value!!), manager.state.value)

        // The user turned it on: the next attempt connects without a tap
        boardOn = true
        advanceTimeBy(5 * 60_000L)
        runCurrent()
        assertTrue(manager.state.value.toString(), manager.state.value is ScoutState.Connected)
        // Else the test would wait for the link, which never ends
        parent.cancel()
    }

    @Test
    fun aScoutThatTurnsItselfOff_withNoSurvey_isNotRetried_untilConnect() = runTest {
        val manager = manager(this)
        val page = Any()
        manager.requestLink(page)
        runCurrent()
        assertTrue(manager.state.value.toString(), manager.state.value is ScoutState.Connected)

        turnOff()
        assertEquals(ScoutState.TurnedOff(manager.pairedScout.value!!), manager.state.value)

        // Only the Scout page looks at it: no attempts while it is off
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        assertEquals(1, opens.size)
        assertTrue(manager.state.value is ScoutState.TurnedOff)

        // The user turned it on and tapped Connect
        boardOn = true
        manager.reconnect()
        runCurrent()
        assertEquals(2, opens.size)
        assertTrue(manager.state.value.toString(), manager.state.value is ScoutState.Connected)
    }

    @Test
    fun aNewSurvey_triesAScoutThatTurnedItselfOff_andSaysItIsProbablyOff() = runTest {
        val manager = manager(this)
        val first = Any()
        manager.requestCapture(first, ScoutCapture())
        runCurrent()
        turnOff()
        manager.release(first)
        runCurrent()
        // With the survey gone the attempts stop
        val afterSurvey = opens.size
        advanceTimeBy(10 * 60_000L)
        runCurrent()
        assertEquals(afterSurvey, opens.size)
        assertTrue(manager.state.value is ScoutState.TurnedOff)

        // It is still off when the next survey starts: Connecting, then the hint once 20 s pass
        manager.requestCapture(Any(), ScoutCapture())
        runCurrent()
        assertEquals(afterSurvey + 1, opens.size)
        assertEquals(ScoutState.Connecting(manager.pairedScout.value!!, mayBeOff = false), manager.state.value)
        advanceTimeBy(ScoutStateMapper.OFF_HINT_MS)
        runCurrent()
        assertEquals(ScoutState.Connecting(manager.pairedScout.value!!, mayBeOff = true), manager.state.value)
        // The attempts go on with the backoff, as for any Scout that is not reached
        assertTrue(opens.size > afterSurvey + 1)
        // Else the test would wait for the reconnects, which never end
        parent.cancel()
    }

    @Test
    fun connect_onAScoutThatDidNotTurnOff_changesNothing() = runTest {
        val manager = manager(this)
        manager.requestLink(Any())
        runCurrent()
        manager.reconnect()
        runCurrent()
        assertEquals(1, opens.size)
        assertTrue(manager.state.value is ScoutState.Connected)
    }

    /** The board sends its last Status, then drops the link and stops advertising. */
    private fun TestScope.turnOff() {
        boardOn = false
        board.status(BoardStatus.newBuilder().setState(BoardState.BOARD_STATE_OFF).build())
        board.loseLink()
        runCurrent()
        advanceTimeBy(STOP_TIMEOUTS_MS)
        runCurrent()
    }

    private fun manager(test: TestScope): ScoutManager {
        store.replacePairedScout(scout)
        store.setWifiSource(WifiSource.SCOUT)
        val clock = object : ScoutClock {
            override fun wallMs(): Long = test.testScheduler.currentTime
            override fun elapsedMs(): Long = test.testScheduler.currentTime
        }
        return ScoutManager(
            store = store,
            environment = object : ScoutEnvironment {
                override fun isBluetoothOn(): Boolean = true
                override fun hasConnectPermission(): Boolean = true
                override fun watchBluetooth(onChange: () -> Unit) = Unit
            },
            dispatcher = StandardTestDispatcher(test.testScheduler),
            transportFactory = { ScriptedBoard(clock).also { board = it } },
            scannerFactory = { _, _ ->
                object : ScoutNearbyScanner {
                    override fun start(): Boolean = true
                    override fun stop() = Unit
                }
            },
            clock = clock,
            appVersion = "2.2",
            parentJob = parent,
        )
    }

    /** A T-Display C5 that answers at once, inside the write, and can send a Status or drop the link. */
    private inner class ScriptedBoard(private val clock: ScoutClock) : ScoutTransport {
        private var listener: ScoutTransportListener? = null
        private var controlSequence = 0
        private var statusSequence = 0
        override var reachedScout = false

        override suspend fun open(address: String, listener: ScoutTransportListener): Int {
            opens += clock.elapsedMs()
            if (!boardOn) throw ScoutLinkException(ScoutLinkFailure.TIMEOUT, "connect timed out")
            reachedScout = true
            this.listener = listener
            return MTU
        }

        override suspend fun readInfo(): ByteArray = BoardInfo.newBuilder()
            .setProtocolMajor(ScoutProtocol.APP_PROTOCOL_MAJOR)
            .setBoardModelValue(BoardModel.BOARD_MODEL_LILYGO_T_DISPLAY_C5_VALUE)
            .setShortId("91AA")
            .build().toByteArray()

        override suspend fun ensureBonded(allowPairing: Boolean) = Unit
        override suspend fun setNotify(characteristic: ScoutCharacteristic, enabled: Boolean) = Unit
        override suspend fun writeOta(chunk: ByteArray) = Unit

        override suspend fun writeControl(request: ByteArray) {
            val parsed = ControlRequest.parseFrom(request)
            val response = ControlResponse.newBuilder().setRequestId(parsed.requestId).setResult(ResultCode.RESULT_CODE_OK)
            if (parsed.hasHello()) {
                response.setHello(HelloResult.newBuilder().setProtocolMajor(ScoutProtocol.APP_PROTOCOL_MAJOR).setCompatible(true))
            }
            if (parsed.hasConfigure()) response.setConfigure(ConfigureResult.getDefaultInstance())
            val frame = ScoutFraming.encode(controlSequence++, listOf(response.build().toByteArray()))
            listener?.onNotification(ScoutCharacteristic.CONTROL, frame, clock.wallMs())
        }

        fun status(status: BoardStatus) {
            val frame = ScoutFraming.encode(statusSequence++, listOf(status.toByteArray()))
            listener?.onNotification(ScoutCharacteristic.STATUS, frame, clock.wallMs())
        }

        fun loseLink() {
            val owner = listener ?: return
            listener = null
            owner.onLinkLost(ScoutLinkFailure.LINK_LOST)
        }

        override fun close() {
            listener = null
        }
    }

    private companion object {
        const val ADDRESS = "02:00:5E:00:91:AA"
        const val MTU = 517

        /** A moment for the closing link to let go. */
        const val STOP_TIMEOUTS_MS = 1_000L
    }
}
