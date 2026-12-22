package com.craxiom.networksurvey.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** Tests for [BluetoothNameUtils]. */
class BluetoothNameUtilsTest {
    @Test
    fun paddingIsRemoved() {
        assertEquals("Sensor-01", BluetoothNameUtils.clean("Sensor-01\u0000\u0000\u0000\u0000"))
    }

    @Test
    fun aNameOfOnlyNulsIsEmpty() {
        assertEquals("", BluetoothNameUtils.clean("\u0000"))
    }

    @Test
    fun aMissingNameIsEmpty() {
        assertEquals("", BluetoothNameUtils.clean(null))
    }

    @Test
    fun otherNamesAreUnchanged() {
        assertEquals("Zoë's Café \uD83C\uDFA7 ", BluetoothNameUtils.clean("Zoë's Café \uD83C\uDFA7 "))
    }
}
