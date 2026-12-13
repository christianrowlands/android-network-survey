package com.craxiom.networksurvey.mqtt

import com.craxiom.messaging.LteRecord
import com.craxiom.messaging.LteRecordData
import com.craxiom.networksurvey.waitFor
import com.google.protobuf.Int32Value
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * [MqttRecordBatcher] holds messages while batching and sends them in order: on its timer, when the
 * held count reaches the queue's capacity, and when batching stops, so nothing held is left behind.
 */
class MqttRecordBatcherTest {
    private val sent = CopyOnWriteArrayList<Pair<String, Int>>()
    private var capacity = 1_000
    private val batcher = MqttRecordBatcher({ topic, message -> sent.add(topic to (message as LteRecord).data.pci.value) }, { capacity })

    @After
    fun tearDown() = batcher.stop()

    @Test
    fun offIsRefusedSoTheCallerSendsAtOnce() {
        assertFalse(batcher.isBatching)
        assertFalse(batcher.offer(TOPIC, record(1)))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun zeroSecondsLeavesBatchingOff() {
        batcher.start(0)

        assertFalse(batcher.isBatching)
        assertFalse(batcher.offer(TOPIC, record(1)))
    }

    @Test
    fun heldMessagesWaitForTheBatchAndKeepTheirOrder() {
        batcher.start(LONG_INTERVAL)

        (1..3).forEach { assertTrue(batcher.offer(TOPIC, record(it))) }
        assertTrue(sent.isEmpty())

        batcher.flush()
        assertEquals(listOf(1, 2, 3), sent.map { it.second })
    }

    @Test
    fun reachingTheQueueCapacitySendsTheBatchEarly() {
        capacity = 3
        batcher.start(LONG_INTERVAL)

        batcher.offer(TOPIC, record(1))
        batcher.offer(TOPIC, record(2))
        assertTrue(sent.isEmpty())

        batcher.offer(TOPIC, record(3))
        assertEquals(listOf(1, 2, 3), sent.map { it.second })
    }

    @Test
    fun stoppingSendsWhatIsHeldThenSendsAtOnce() {
        batcher.start(LONG_INTERVAL)
        batcher.offer(TOPIC, record(1))

        batcher.stop()

        assertEquals(listOf(1), sent.map { it.second })
        assertFalse(batcher.offer(TOPIC, record(2)))
    }

    @Test
    fun changingTheIntervalSendsWhatTheOldOneHeld() {
        batcher.start(LONG_INTERVAL)
        batcher.offer(TOPIC, record(1))

        batcher.start(LONG_INTERVAL + 1)

        assertEquals(listOf(1), sent.map { it.second })
        assertTrue(batcher.isBatching)
    }

    @Test
    fun theTimerSendsTheBatch() {
        batcher.start(1)
        batcher.offer(TOPIC, record(7))

        assertNotNull(waitFor { sent.firstOrNull() })
        assertEquals(TOPIC to 7, sent.single())
    }

    private fun record(pci: Int): LteRecord =
        LteRecord.newBuilder().setData(LteRecordData.newBuilder().setPci(Int32Value.of(pci))).build()

    private companion object {
        const val TOPIC = "lte_message"
        const val LONG_INTERVAL = 3_600
    }
}
