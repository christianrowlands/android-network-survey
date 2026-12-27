package com.craxiom.networksurvey.logging

import com.craxiom.messaging.LteRecord
import com.craxiom.messaging.LteRecordData
import com.craxiom.messaging.NrRecord
import com.craxiom.messaging.NrRecordData
import com.craxiom.networksurvey.constants.csv.CellularCsvConstants
import com.craxiom.networksurvey.services.NetworkSurveyService
import com.google.protobuf.BoolValue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock

/** The satellite column of the LTE and NR CSV files: the last one, true or empty. */
class SatelliteCsvColumnTest {

    private val service = mock(NetworkSurveyService::class.java)

    @Test
    fun lte() {
        val logger = LteCsvLogger(service)
        val satellite = LteRecordData.newBuilder().setNonTerrestrialNetwork(BoolValue.of(true))

        assertEquals(CellularCsvConstants.NON_TERRESTRIAL_NETWORK, logger.headers.last())
        assertArrayEquals(arrayOf("CSV Version=0.7.0"), logger.headerComments)
        val row = logger.convertToObjectArray(LteRecord.newBuilder().setData(satellite).build())
        assertEquals(logger.headers.size, row.size)
        assertEquals("true", row.last())
        assertEquals("", logger.convertToObjectArray(LteRecord.getDefaultInstance()).last())
    }

    @Test
    fun nr() {
        val logger = NrCsvLogger(service)
        val satellite = NrRecordData.newBuilder().setNonTerrestrialNetwork(BoolValue.of(true))

        assertEquals(CellularCsvConstants.NON_TERRESTRIAL_NETWORK, logger.headers.last())
        assertArrayEquals(arrayOf("CSV Version=0.6.0"), logger.headerComments)
        val row = logger.convertToObjectArray(NrRecord.newBuilder().setData(satellite).build())
        assertEquals(logger.headers.size, row.size)
        assertEquals("true", row.last())
        assertEquals("", logger.convertToObjectArray(NrRecord.getDefaultInstance()).last())
    }
}
