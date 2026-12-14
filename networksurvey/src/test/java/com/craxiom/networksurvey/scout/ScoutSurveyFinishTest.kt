package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CompletableFuture

/**
 * The drain after a survey's Stop (protocol.md section 8, "Stopping and draining"): it ends when the
 * board has sent everything, on Skip, or after 15 s without progress, never on a fixed timer; and
 * which capture owners count as a survey that consumes records.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScoutSurveyFinishTest {
    private val calls = ArrayList<String>()
    private val outcomes = ArrayList<ScoutFinishOutcome>()
    private val consuming = ArrayList<Boolean>()
    private val owner = Any()

    private fun TestScope.finish() = ScoutSurveyFinish(
        backgroundScope,
        onConsuming = { consuming.add(it) },
        flushAcks = { calls.add("flush") },
        skipBacklog = { calls.add("skip") },
        onEnded = { outcomes.add(it) },
    )

    private fun update(through: Long, bytes: Long?, drained: Boolean = false) =
        ScoutStreamUpdate(0x5EED1234, 0, false, backlogRemaining = 0, backlogBytes = bytes, through = through, drained = drained)

    @Test
    fun drained_sendsTheLastAckAndReleasesTheSurvey() = runTest {
        val finish = finish()
        finish.setConsumer(owner, consuming = true)
        val survey = CompletableFuture<Unit>()
        finish.begin(survey)

        finish.onUpdate(update(through = 1_000, bytes = 120_000))
        assertEquals(120_000L, finish.remainingBytes)
        finish.onUpdate(update(through = 1_400, bytes = 0, drained = true))
        runCurrent()

        assertTrue(survey.isDone)
        assertEquals(listOf("flush"), calls)
        assertEquals(listOf(ScoutFinishOutcome.DRAINED), outcomes)
        assertFalse(finish.active)
        // The stopping survey still holds the Scout: the board stays stopped until it lets go
        assertTrue(finish.holdsBoardStopped)
        finish.setConsumer(owner, consuming = false)
        assertFalse(finish.holdsBoardStopped)
        assertEquals(listOf(true, false), consuming)
    }

    @Test
    fun skip_acknowledgesTheRestAndReleasesTheSurvey() = runTest {
        val finish = finish()
        val survey = CompletableFuture<Unit>()
        finish.begin(survey)
        finish.onUpdate(update(through = 10, bytes = 4_000_000))

        finish.skip()
        runCurrent()

        assertTrue(survey.isDone)
        assertEquals(listOf("skip"), calls)
        assertEquals(listOf(ScoutFinishOutcome.SKIPPED), outcomes)
    }

    @Test
    fun progress_keepsTheDrainGoingWithNoFixedLimit() = runTest {
        val finish = finish()
        val survey = CompletableFuture<Unit>()
        finish.begin(survey)

        // A long backlog that keeps moving: well past any fixed timeout
        for (second in 1L..60L) {
            advanceTimeBy(1_000)
            finish.onUpdate(update(through = second * 100, bytes = 4_000_000 - second * 25_000))
        }
        runCurrent()
        assertFalse(survey.isDone)

        // The same numbers again are no progress
        repeat(14) {
            advanceTimeBy(1_000)
            finish.onUpdate(update(through = 6_000, bytes = 2_500_000))
        }
        runCurrent()
        assertFalse(survey.isDone)
        advanceTimeBy(1_100)
        runCurrent()

        assertTrue(survey.isDone)
        assertEquals(listOf(ScoutFinishOutcome.STALLED), outcomes)
        // A stall acknowledges nothing: what is left stays on the board
        assertTrue(calls.isEmpty())
    }

    @Test
    fun cancel_releasesTheSurveyWithoutAcknowledging() = runTest {
        val finish = finish()
        val survey = CompletableFuture<Unit>()
        finish.begin(survey)

        finish.cancel()
        runCurrent()

        assertTrue(survey.isDone)
        assertTrue(calls.isEmpty())
        assertEquals(listOf(ScoutFinishOutcome.CANCELED), outcomes)
        // No survey held the Scout, so nothing keeps the board stopped
        assertFalse(finish.holdsBoardStopped)
    }

    @Test
    fun aCaptureStartingAfresh_clearsTheHold() = runTest {
        val finish = finish()
        finish.setConsumer(owner, consuming = true)
        finish.begin(CompletableFuture())
        finish.skip()
        runCurrent()
        assertTrue(finish.holdsBoardStopped)

        finish.onCaptureStart()

        assertFalse(finish.holdsBoardStopped)
    }
}
