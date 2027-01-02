package com.craxiom.networksurvey.model

import android.os.Parcel
import android.os.Parcelable
import com.craxiom.messaging.WifiBeaconRecordData
import com.craxiom.messaging.wifi.Standard
import com.craxiom.messaging.wifi.WifiBandwidth
import com.craxiom.networksurvey.constants.WifiBeaconMessageConstants
import java.io.Serializable

data class WifiNetwork(
    val bssid: String,
    val signalStrength: Float?,
    val ssid: String,
    val frequency: Int?,
    val channel: Int?,
    val bandwidth: WifiBandwidth?,
    val encryptionType: String,
    val passpoint: Boolean?,
    val capabilities: String,
    val standard: Standard?,
    /** What an NS Scout heard about it, null for the phone's own scans. */
    val scout: WifiNetworkScout? = null,
    /** The center frequency in MHz the phone or the NS Scout reported, 0 when the channel settles it or it is not known. */
    val centerFrequency: Int = 0,
) : Serializable, Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readString() ?: "",
        parcel.readValue(Float::class.java.classLoader) as? Float,
        parcel.readString() ?: "",
        parcel.readValue(Int::class.java.classLoader) as? Int,
        parcel.readValue(Int::class.java.classLoader) as? Int,
        WifiBandwidth.forNumber(parcel.readInt()) ?: WifiBandwidth.UNKNOWN,
        parcel.readString() ?: "",
        parcel.readValue(Boolean::class.java.classLoader) as? Boolean,
        parcel.readString() ?: "",
        Standard.forNumber(parcel.readInt()) ?: Standard.UNKNOWN,
        parcel.readValue(WifiNetworkScout::class.java.classLoader) as? WifiNetworkScout,
        parcel.readInt(),
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(bssid)
        parcel.writeValue(signalStrength)
        parcel.writeString(ssid)
        parcel.writeValue(frequency)
        parcel.writeValue(channel)
        // Enums go as their numbers (UNRECOGNIZED has none): written with writeValue they were
        // serialized objects that the reader, expecting an Int, turned into UNKNOWN after a round trip.
        parcel.writeInt(bandwidth?.takeIf { it != WifiBandwidth.UNRECOGNIZED }?.number ?: WifiBandwidth.UNKNOWN_VALUE)
        parcel.writeString(encryptionType)
        parcel.writeValue(passpoint)
        parcel.writeString(capabilities)
        parcel.writeInt(standard?.takeIf { it != Standard.UNRECOGNIZED }?.number ?: Standard.UNKNOWN_VALUE)
        parcel.writeValue(scout)
        parcel.writeInt(centerFrequency)
    }

    override fun describeContents(): Int {
        return 0
    }

    companion object CREATOR : Parcelable.Creator<WifiNetwork> {

        const val KEY: String = "wifiNetwork"

        override fun createFromParcel(parcel: Parcel): WifiNetwork {
            return WifiNetwork(parcel)
        }

        override fun newArray(size: Int): Array<WifiNetwork?> {
            return arrayOfNulls(size)
        }

        /**
         * Builds a [WifiNetwork] from a [WifiRecordWrapper]. Single source of truth for
         * the conversion so list and details screens stay in sync.
         */
        @JvmStatic
        fun from(wrapper: WifiRecordWrapper): WifiNetwork {
            val data: WifiBeaconRecordData = wrapper.wifiBeaconRecord.data
            return WifiNetwork(
                bssid = data.bssid,
                signalStrength = if (data.hasSignalStrength()) data.signalStrength.value else null,
                ssid = data.ssid,
                frequency = if (data.hasFrequencyMhz()) data.frequencyMhz.value else null,
                channel = if (data.hasChannel()) data.channel.value else null,
                bandwidth = data.bandwidth,
                encryptionType = WifiBeaconMessageConstants.getEncryptionTypeString(data.encryptionType),
                passpoint = if (data.hasPasspoint()) data.passpoint.value else null,
                capabilities = wrapper.capabilitiesString ?: "",
                standard = data.standard,
                scout = WifiNetworkScout.from(data, wrapper.scoutDetails),
                centerFrequency = wrapper.centerFrequencyMhz,
            )
        }
    }
}
