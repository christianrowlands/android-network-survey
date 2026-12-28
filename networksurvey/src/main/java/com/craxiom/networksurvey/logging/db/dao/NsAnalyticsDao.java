package com.craxiom.networksurvey.logging.db.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Transaction;

import com.craxiom.networksurvey.logging.db.SqlLimits;
import com.craxiom.networksurvey.logging.db.model.NsAnalyticsQueueEntity;

import java.util.List;

import kotlin.collections.CollectionsKt;

/**
 * Data Access Object for NS Analytics database operations.
 */
@Dao
public interface NsAnalyticsDao
{
    // Queue operations

    @Insert
    void insertRecord(NsAnalyticsQueueEntity record);

    /**
     * Pending records eligible for upload: rows at or under the retry cap. The
     * predicate (retryCount <= max) must stay the mirror image of
     * {@link #deleteFailedRecords(int)}'s (retryCount > max), otherwise rows at
     * exactly the cap would be invisible to upload but never purged.
     */
    @Query("SELECT * FROM ns_analytics_queue WHERE uploaded = 0 AND retryCount <= :maxRetries ORDER BY timestamp ASC LIMIT :limit")
    List<NsAnalyticsQueueEntity> getUploadableRecords(int limit, int maxRetries);

    @Query("SELECT COUNT(*) FROM ns_analytics_queue WHERE uploaded = 0 AND retryCount <= :maxRetries")
    int getUploadableRecordCount(int maxRetries);

    @Query("SELECT COUNT(*) FROM ns_analytics_queue WHERE uploaded = 0")
    int getPendingRecordCount();

    /**
     * Marks the records as uploaded, all of them or none. Takes any number of IDs.
     */
    @Transaction
    default void markAsUploaded(List<Long> ids, long timestamp)
    {
        CollectionsKt.chunked(ids, SqlLimits.MAX_IDS_PER_STATEMENT)
                .forEach(chunk -> markChunkAsUploaded(chunk, timestamp));
    }

    /**
     * Counts a rejected upload against the records' retry cap, all of them or none. Takes any
     * number of IDs.
     */
    @Transaction
    default void incrementRetryCount(List<Long> ids, long timestamp)
    {
        CollectionsKt.chunked(ids, SqlLimits.MAX_IDS_PER_STATEMENT)
                .forEach(chunk -> incrementChunkRetryCount(chunk, timestamp));
    }

    /**
     * One statement of {@link #markAsUploaded}, which is the one to call: this takes at most
     * {@link SqlLimits#MAX_IDS_PER_STATEMENT} IDs.
     */
    @Query("UPDATE ns_analytics_queue SET uploaded = 1, lastUploadAttempt = :timestamp WHERE id IN (:ids)")
    void markChunkAsUploaded(List<Long> ids, long timestamp);

    /**
     * One statement of {@link #incrementRetryCount}, which is the one to call: this takes at most
     * {@link SqlLimits#MAX_IDS_PER_STATEMENT} IDs.
     */
    @Query("UPDATE ns_analytics_queue SET retryCount = retryCount + 1, lastUploadAttempt = :timestamp WHERE id IN (:ids)")
    void incrementChunkRetryCount(List<Long> ids, long timestamp);

    @Query("DELETE FROM ns_analytics_queue WHERE uploaded = 1 AND timestamp < :before")
    void cleanupOldUploadedRecords(long before);

    /**
     * Purges records that were definitively rejected by the server more than
     * maxRetries times. Returns the number of rows deleted.
     */
    @Query("DELETE FROM ns_analytics_queue WHERE retryCount > :maxRetries")
    int deleteFailedRecords(int maxRetries);

    @Query("DELETE FROM ns_analytics_queue")
    void clearQueue();

    // Connection operations

    @Query("UPDATE ns_analytics_connection SET lastUploadAt = :timestamp, totalRecordsUploaded = totalRecordsUploaded + :recordCount WHERE workspaceId = :workspaceId")
    void updateUploadStats(String workspaceId, long timestamp, int recordCount);
}