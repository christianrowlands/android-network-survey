package com.craxiom.networksurvey.util;

import com.craxiom.messaging.wifi.EncryptionType;
import com.craxiom.messaging.wifi.Standard;
import com.craxiom.messaging.wifi.WifiBandwidth;

/**
 * A few pieces of information come packaged in the {@link android.net.wifi.ScanResult#capabilities} string.  This class
 * offers utility methods to extract the relevant information from that capabilities string.
 * <p>
 * This class also has some other Wi-Fi related utility methods.
 *
 * @since 0.1.2
 */
public class WifiUtils
{

    public static final int START_OF_6_GHZ_RANGE = 5935;

    /**
     * The lowest {@link android.net.wifi.ScanResult#level} that is not a real measurement. A beacon
     * received at 0 dBm (1 mW) or stronger does not happen at survey distances, and Android uses 0
     * for an access point it lists without a signal reading.
     */
    public static final int UNMEASURED_RSSI_FLOOR_DBM = 0;

    /**
     * Some phones list an access point in a scan without measuring it and report
     * {@link android.net.wifi.ScanResult#level} as 0 (a Pixel 10 Pro XL on Android 17 did this for
     * about 3% of its 2.4 GHz results, on APs that read -55 dBm in the scans before and after).
     * Such a value must never be stored or shown as a signal strength.
     *
     * @param rssiDbm The RSSI reported by Android, in dBm.
     * @return True if the value is a real signal measurement.
     */
    public static boolean isMeasuredRssi(int rssiDbm)
    {
        return rssiDbm < UNMEASURED_RSSI_FLOOR_DBM;
    }

    /**
     * Given the {@link android.net.wifi.ScanResult#capabilities} string, return the appropriate {@link EncryptionType}.
     * <p>
     * Example capability strings can be found in the unit tests.
     *
     * @param capabilities The capabilities string that contains the encryption type.
     * @return The Encryption Type enum.
     */
    public static EncryptionType getEncryptionType(String capabilities)
    {
        if (capabilities.contains("WEP"))
        {
            return EncryptionType.WEP;
        }
        if (capabilities.contains("WPA3") || capabilities.contains("SAE"))
        {
            if (capabilities.contains("WPA2"))
            {
                return EncryptionType.WPA2_WPA3;
            }
            return EncryptionType.WPA3;
        } else
        {
            final boolean containsWpa = capabilities.contains("WPA]") || capabilities.contains("WPA-");
            final boolean containsWpa2 = capabilities.contains("WPA2");
            if (containsWpa && containsWpa2)
            {
                return EncryptionType.WPA_WPA2;
            } else if (containsWpa2)
            {
                return EncryptionType.WPA2;
            } else if (containsWpa)
            {
                return EncryptionType.WPA;
            } else if (!capabilities.contains("RSN"))
            {
                // If RSN is not present then the network is open
                return EncryptionType.OPEN;
            } else
            {
                return EncryptionType.UNKNOWN;
            }
        }
    }

    /**
     * @param capabilities The capabilities string from {@link android.net.wifi.ScanResult#capabilities}.
     * @return True if the capabilities string contains "WPS", false otherwise.
     */
    public static boolean supportsWps(String capabilities)
    {
        return capabilities.contains("WPS");
    }

    /**
     * @return A string representation of the provided Wi-Fi bandwidth.
     */
    public static String formatBandwidth(WifiBandwidth bandwidth)
    {
        if (bandwidth == null) return "";
        return switch (bandwidth)
        {
            case MHZ_20 -> "20 MHz";
            case MHZ_40 -> "40 MHz";
            case MHZ_80 -> "80 MHz";
            case MHZ_80_PLUS -> "80+ MHz";
            case MHZ_160 -> "160 MHz";
            case MHZ_320 -> "320 MHz";
            default -> "";
        };
    }

    /**
     * @return A string representation of the provided Wi-Fi standard.
     */
    public static String formatStandard(Standard standard)
    {
        if (standard == null) return "";
        return switch (standard)
        {
            case IEEE80211 -> "802.11";
            case IEEE80211A -> "802.11a";
            case IEEE80211B -> "802.11b";
            case IEEE80211BG -> "802.11bg";
            case IEEE80211G -> "802.11g";
            case IEEE80211N -> "802.11n";
            case IEEE80211AC -> "802.11ac";
            case IEEE80211AX -> "802.11ax";
            case IEEE80211BE -> "802.11be";
            default -> "";
        };
    }

    /**
     * Maps an 802.11 standard (and its operating frequency where relevant) to the consumer-facing
     * Wi-Fi generation label, e.g. "Wi-Fi 6", "Wi-Fi 6E", "Wi-Fi 7". The "E" suffix indicates the
     * 6 GHz band variant (Wi-Fi 6E for 802.11ax in 6 GHz, Wi-Fi 7E for 802.11be in 6 GHz).
     *
     * @return The Wi-Fi generation label, or null if the standard does not have a marketing name.
     */
    public static String formatWifiGenerationLabel(Standard standard, Integer frequencyMhz)
    {
        if (standard == null) return null;
        boolean inSixGhz = frequencyMhz != null && frequencyMhz >= START_OF_6_GHZ_RANGE;
        return switch (standard)
        {
            case IEEE80211N -> "Wi-Fi 4";
            case IEEE80211AC -> "Wi-Fi 5";
            case IEEE80211AX -> inSixGhz ? "Wi-Fi 6E" : "Wi-Fi 6";
            case IEEE80211BE -> inSixGhz ? "Wi-Fi 7E" : "Wi-Fi 7";
            default -> null;
        };
    }

    /**
     * Gets the center channel number for the primary channel number, bandwidth, and frequency.
     * <p>
     * An access point is known by its primary 20 MHz channel, but a wider network is centered on the
     * whole block of channels it uses. The two are only equal at 20 MHz, in every band. In the 5 GHz
     * and 6 GHz bands the blocks up to 160 MHz are fixed, so the primary channel settles the center.
     * It does not for 40 MHz in the 2.4 GHz band, where this is a best guess, or for 320 MHz, where
     * this returns the primary channel.
     */
    public static int getCenterChannel(int channelNumber, WifiBandwidth bandwidth, int frequencyMhz)
    {
        return getCenterChannel(channelNumber, bandwidth, frequencyMhz, 0);
    }

    /**
     * Same as {@link #getCenterChannel(int, WifiBandwidth, int)}, but uses the center frequency the
     * phone reported when there is one. The primary channel alone does not say where a 40 MHz
     * network in the 2.4 GHz band or a 320 MHz network sits.
     *
     * @param centerFrequencyMhz The result of {@link #getCenterFrequency}, 0 if it is not known.
     */
    public static int getCenterChannel(int channelNumber, WifiBandwidth bandwidth, int frequencyMhz, int centerFrequencyMhz)
    {
        // Channel numbers are 5 MHz apart in every band
        if (centerFrequencyMhz > 0) return channelNumber + (centerFrequencyMhz - frequencyMhz) / 5;

        if (bandwidth == null) return channelNumber;

        if (frequencyMhz >= START_OF_6_GHZ_RANGE)
        {
            return switch (bandwidth)
            {
                case MHZ_20 -> channelNumber;
                case MHZ_40 -> get6GhzCenterChannelFor40Mhz(channelNumber);
                case MHZ_80, MHZ_80_PLUS -> get6GhzCenterChannelFor80Mhz(channelNumber);
                case MHZ_160 -> get6GhzCenterChannelFor160Mhz(channelNumber);
                // The 320 MHz blocks overlap (centers 31, 95, 159 and 63, 127, 191), so most primary
                // channels are in two of them. Only the reported center frequency can tell which.
                case MHZ_320 -> channelNumber;
                default -> channelNumber;
            };
            // https://www.rfwireless-world.com/calculators/WiFi-7-channel-number-to-center-frequency-conversion.html
        }

        return switch (bandwidth)
        {
            case MHZ_20 -> channelNumber;
            case MHZ_40 -> getF0IndexFor40MHz(channelNumber);
            case MHZ_80, MHZ_80_PLUS -> getF0IndexFor80MHz(channelNumber);
            case MHZ_160 -> getF0IndexFor160MHz(channelNumber);
            case MHZ_320 ->
                    channelNumber; // 320 MHz channels should only be supported in 6 GHz, which is handled above
            default -> channelNumber;
        };
    }

    /**
     * Gets the center frequency of a network whose position its primary channel does not settle: 40 MHz
     * in the 2.4 GHz band, where the second channel can be above or below, and 320 MHz, where the
     * blocks overlap. The other bandwidths have fixed blocks, see {@link #getCenterChannel(int, WifiBandwidth, int)}.
     *
     * @param frequencyMhz The primary channel's frequency, {@link android.net.wifi.ScanResult#frequency}.
     * @param centerFreq0  {@link android.net.wifi.ScanResult#centerFreq0}
     * @param centerFreq1  {@link android.net.wifi.ScanResult#centerFreq1}
     * @return The center frequency in MHz, or 0 if it is not needed or the reported one does not fit.
     */
    public static int getCenterFrequency(int frequencyMhz, WifiBandwidth bandwidth, int centerFreq0, int centerFreq1)
    {
        if (bandwidth == WifiBandwidth.MHZ_40 && frequencyMhz < 2500)
        {
            final int offset = centerFreq0 - frequencyMhz;
            if (Math.abs(offset) == 10) return centerFreq0;
            // Some phones report the center of the second 20 MHz channel instead
            if (Math.abs(offset) == 20) return frequencyMhz + offset / 2;
        } else if (bandwidth == WifiBandwidth.MHZ_320 && Math.abs(centerFreq1 - frequencyMhz) <= 150)
        {
            // centerFreq0 is the center of the primary 160 MHz
            return centerFreq1;
        }

        return 0;
    }

    private static int getF0IndexFor40MHz(int channelNumber)
    {
        return switch (channelNumber)
        {
            // In the 2.4 GHz band the second channel is above on channels 1 to 4 and below on 10 to 13.
            // On 5 to 9 it can be either, so those are a guess. In the US it is only above on 1 to 7
            // and below on 5 to 11 (IEEE 802.11-2016 Table E-1, classes 32 and 33), so 8 goes below.
            case 1 -> 3;
            case 2 -> 4;
            case 3 -> 5;
            case 4 -> 6;
            case 5 -> 7;
            case 6 -> 8;
            case 7 -> 9;
            case 8 -> 6;
            case 9 -> 7;
            case 10 -> 8;
            case 11 -> 9;
            case 12 -> 10;
            case 13 -> 11;
            case 36, 40 -> 38;
            case 44, 48 -> 46;
            case 52, 56 -> 54;
            case 60, 64 -> 62;
            case 68, 72 -> 70;
            case 76, 80 -> 78;
            case 84, 88 -> 86;
            case 92, 96 -> 94;
            case 100, 104 -> 102;
            case 108, 112 -> 110;
            case 116, 120 -> 118;
            case 124, 128 -> 126;
            case 132, 136 -> 134;
            case 140, 144 -> 142;
            case 149, 153 -> 151;
            case 157, 161 -> 159;
            case 165, 169 -> 167;
            case 173, 177 -> 175;
            default -> channelNumber;
        };
    }

    private static int getF0IndexFor80MHz(int channelNumber)
    {
        return switch (channelNumber)
        {
            case 36, 40, 44, 48 -> 42;
            case 52, 56, 60, 64 -> 58;
            case 68, 72, 76, 80 -> 74;
            case 84, 88, 92, 96 -> 90;
            case 100, 104, 108, 112 -> 106;
            case 116, 120, 124, 128 -> 122;
            case 132, 136, 140, 144 -> 138;
            case 149, 153, 157, 161 -> 155;
            case 165, 169, 173, 177 -> 171;
            default -> channelNumber;
        };
    }

    private static int getF0IndexFor160MHz(int channelNumber)
    {
        return switch (channelNumber)
        {
            case 36, 40, 44, 48, 52, 56, 60, 64 -> 50;
            case 68, 72, 76, 80, 84, 88, 92, 96 -> 82;
            case 100, 104, 108, 112, 116, 120, 124, 128 -> 114;
            case 149, 153, 157, 161, 165, 169, 173, 177 -> 163;
            default -> channelNumber;
        };
    }

    private static int get6GhzCenterChannelFor40Mhz(int channelNumber)
    {
        return switch (channelNumber)
        {
            case 1, 5 -> 3;
            case 9, 13 -> 11;
            case 17, 21 -> 19;
            case 25, 29 -> 27;
            case 33, 37 -> 35;
            case 41, 45 -> 43;
            case 49, 53 -> 51;
            case 57, 61 -> 59;
            case 65, 69 -> 67;
            case 73, 77 -> 75;
            case 81, 85 -> 83;
            case 89, 93 -> 91;
            case 97, 101 -> 99;
            case 105, 109 -> 107;
            case 113, 117 -> 115;
            case 121, 125 -> 123;
            case 129, 133 -> 131;
            case 137, 141 -> 139;
            case 145, 149 -> 147;
            case 153, 157 -> 155;
            case 161, 165 -> 163;
            case 169, 173 -> 171;
            case 177, 181 -> 179;
            case 185, 189 -> 187;
            case 193, 197 -> 195;
            case 201, 205 -> 203;
            case 209, 213 -> 211;
            case 217, 221 -> 219;
            case 225, 229 -> 227;
            default -> channelNumber;
        };
    }

    private static int get6GhzCenterChannelFor80Mhz(int channelNumber)
    {
        return switch (channelNumber)
        {
            case 1, 5, 9, 13 -> 7;
            case 17, 21, 25, 29 -> 23;
            case 33, 37, 41, 45 -> 39;
            case 49, 53, 57, 61 -> 55;
            case 65, 69, 73, 77 -> 71;
            case 81, 85, 89, 93 -> 87;
            case 97, 101, 105, 109 -> 103;
            case 113, 117, 121, 125 -> 119;
            case 129, 133, 137, 141 -> 135;
            case 145, 149, 153, 157 -> 151;
            case 161, 165, 169, 173 -> 167;
            case 177, 181, 185, 189 -> 183;
            case 193, 197, 201, 205 -> 199;
            case 209, 213, 217, 221 -> 215;
            default -> channelNumber;
        };
    }

    private static int get6GhzCenterChannelFor160Mhz(int channelNumber)
    {
        return switch (channelNumber)
        {
            case 1, 5, 9, 13, 17, 21, 25, 29 -> 15;
            case 33, 37, 41, 45, 49, 53, 57, 61 -> 47;
            case 65, 69, 73, 77, 81, 85, 89, 93 -> 79;
            case 97, 101, 105, 109, 113, 117, 121, 125 -> 111;
            case 129, 133, 137, 141, 145, 149, 153, 157 -> 143;
            case 161, 165, 169, 173, 177, 181, 185, 189 -> 175;
            case 193, 197, 201, 205, 209, 213, 217, 221 -> 207;
            default -> channelNumber;
        };
    }
}
