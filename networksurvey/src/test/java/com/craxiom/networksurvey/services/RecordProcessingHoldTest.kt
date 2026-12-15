package com.craxiom.networksurvey.services

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * The hold a survey start puts on record processing: a record produced while the destinations
 * register reaches all of them once, with its one number, and the hold never blocks for good.
 */
class RecordProcessingHoldTest {
    private val executor = Executors.newSingleThreadExecutor()
    private val hold = RecordProcessingHold(executor)

    /** The registered sinks, as a record listener list holds them. */
    private val sinks = CopyOnWriteArrayList<MutableList<Int>>()
    private val recordNumber = AtomicInteger(1)

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    /** A source's callback: the record is numbered and delivered on the processing thread. */
    private fun produce(delivered: CountDownLatch = CountDownLatch(1)) = executor.execute {
        val number = recordNumber.getAndIncrement()
        sinks.forEach { it += number }
        delivered.countDown()
    }

    private fun drain() = executor.submit {}.get(1, TimeUnit.SECONDS)

    @Test
    fun `a record produced as the first destination registers reaches every destination once`() {
        val logFiles = CopyOnWriteArrayList<Int>()
        val nsAnalytics = CopyOnWriteArrayList<Int>()
        val delivered = CountDownLatch(1)

        hold.hold().use {
            sinks += logFiles
            // Phone state fires the moment its first listener registers
            produce(delivered)
            // Without the hold it would be numbered and delivered by now, to Log files alone
            assertFalse(delivered.await(100, TimeUnit.MILLISECONDS))
            sinks += nsAnalytics
        }
        drain()

        assertEquals(listOf(1), logFiles)
        assertEquals(listOf(1), nsAnalytics)
        assertEquals(2, recordNumber.get())
    }

    @Test
    fun `work queued before the hold finishes before the destinations start`() {
        val earlier = AtomicBoolean(false)
        executor.execute {
            Thread.sleep(50)
            earlier.set(true)
        }

        hold.hold().use { assertTrue(earlier.get()) }
    }

    @Test
    fun `a hold that is never closed lets records through after its limit`() {
        val short = RecordProcessingHold(executor, maxHoldMs = 50)
        val delivered = CountDownLatch(1)

        short.hold()
        produce(delivered)

        assertTrue(delivered.await(1, TimeUnit.SECONDS))
    }

    @Test
    fun `a shut down processing thread is not held`() {
        executor.shutdown()

        hold.hold().close()
    }
}
