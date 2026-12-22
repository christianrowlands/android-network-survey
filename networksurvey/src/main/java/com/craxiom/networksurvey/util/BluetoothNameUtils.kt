package com.craxiom.networksurvey.util

/** Cleans up the names Bluetooth devices send over the air. */
object BluetoothNameUtils {
    private const val NUL = "\u0000"

    /**
     * Some devices pad their name with NUL characters, or send only NULs. Many CSV readers reject a
     * whole file that contains one, so they must not reach a record.
     *
     * @return [name] without NUL characters, empty when there is no name.
     */
    @JvmStatic
    fun clean(name: String?): String = name.orEmpty().replace(NUL, "")
}
