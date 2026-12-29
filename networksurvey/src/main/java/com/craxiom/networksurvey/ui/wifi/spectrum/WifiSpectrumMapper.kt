package com.craxiom.networksurvey.ui.wifi.spectrum

import com.craxiom.networksurvey.model.WifiRecordWrapper
import com.craxiom.networksurvey.ui.wifi.model.WifiNetworkInfo

/** Turns a Wi-Fi scan into what the spectrum charts draw. Pure, so it is tested on the JVM. */
object WifiSpectrumMapper {
    /**
     * @return One entry per record that can be placed on a chart: it has a signal, an SSID (empty
     * for a hidden network), a channel and a frequency.
     */
    fun networks(records: List<WifiRecordWrapper>): List<WifiNetworkInfo> = records
        .map { it.wifiBeaconRecord.data to it.centerFrequencyMhz }
        .filter { (data) -> data.hasSignalStrength() && data.ssid != null && data.hasChannel() && data.hasFrequencyMhz() }
        .map { (data, centerFrequency) ->
            WifiNetworkInfo.create(
                data.ssid, data.signalStrength.value.toInt(), data.channel.value, data.bandwidth, data.frequencyMhz.value, centerFrequency
            )
        }
}
