package com.craxiom.networksurvey.logging.db

/** Limits of the SQLite that comes with Android, for the DAOs to stay within. */
object SqlLimits {
    /**
     * The most IDs to pass to one `IN (:ids)` query. SQLite before 3.32 (Android 11 and older)
     * throws "too many SQL variables" above 999 per statement, and Room does not split a list. This
     * leaves room for a query's other parameters.
     */
    const val MAX_IDS_PER_STATEMENT = 500
}
