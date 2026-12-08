package com.craxiom.networksurvey.scout

import com.craxiom.networksurvey.board.v1.BoardStatus
import com.craxiom.networksurvey.board.v1.ConfigureResult
import com.craxiom.networksurvey.board.v1.OtaAck
import com.craxiom.networksurvey.scout.link.ReceivedRawFrames
import com.craxiom.networksurvey.scout.link.ReceivedRecordBatch
import com.craxiom.networksurvey.scout.link.ScoutCapture
import com.craxiom.networksurvey.scout.link.ScoutLinkFailure
import com.craxiom.networksurvey.scout.link.ScoutLinkInfo
import com.craxiom.networksurvey.scout.link.ScoutStreamUpdate

/** What [ScoutLinkController] reports, on the Scout thread. */
internal interface ScoutLinkEvents {
    fun onPhase(phase: ScoutLinkPhase)
    fun onReady(info: ScoutLinkInfo)
    fun onLinkLost(failure: ScoutLinkFailure)
    fun onNeedsUser(failure: ScoutLinkFailure)

    /**
     * A connect attempt failed and the loop will try again. [reachedScout] is true when the
     * link came up and a later step failed: the Scout is near and answering.
     */
    fun onAttemptFailed(reachedScout: Boolean) {}
    /** The board's capture changed; [configured] is its answer to the last Configure. */
    fun onCaptureChanged(capture: ScoutCapture?, configured: ConfigureResult?)

    /** The board refused the wanted capture; it is retried with backoff until it takes it. */
    fun onCaptureRejected()
    fun onRecords(batch: ReceivedRecordBatch)
    fun onRawFrames(frames: ReceivedRawFrames)
    fun onStatus(status: BoardStatus)
    fun onOtaAck(ack: OtaAck)

    /** Acked delivery counted lost records, saw a board restart or moved the catch-up. */
    fun onRecordStream(update: ScoutStreamUpdate) {}
}
