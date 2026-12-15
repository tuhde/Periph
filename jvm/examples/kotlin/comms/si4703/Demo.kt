///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.comms.Si4703Full

// FM band scanner: seeks upward to the band limit and, for each station, prints frequency, RSSI and
// mono/stereo; on a Si4703 it collects RDS group 0A/0B for up to 3 s and prints the station name.
// Then fades in the strongest station and powers down.
fun main() {
    I2CConnection(1, 0x10).use { connection ->                    // open I²C bus 1, device 0x10, (bus, address) → I2CConnection
        val fm = Si4703Full(connection, 87.5, 10, false)          // construct driver, (connection, frequencyMhz=87.5, volume=10, crystalOscillator=false) → Si4703Full
        if (fm.hasRds()) {
            fm.enableRds(true)                                    // enable RDS, (enable)
        }

        var bestFreq = 0.0
        var bestRssi = -1
        while (true) {
            val freq = fm.seek(true) ?: break                    // seek to next station, (up=true) → Double?
            val rssi = fm.signalStrength()                        // RSSI, () → Int dBuV
            val stereo = if (fm.isStereo()) "stereo" else "mono"  // stereo indicator, () → Boolean

            val name = CharArray(8) { ' ' }
            if (fm.hasRds()) {
                var waited = 0
                while (waited < 3000) {
                    val g = fm.readRdsGroup()                     // raw RDS blocks, (maxErrors=2) → IntArray?
                    if (g != null && (g[1] shr 12) == 0) {        // group type 0A/0B: two characters per segment
                        val seg = g[1] and 0x03
                        name[seg * 2] = (g[3] shr 8).toChar()
                        name[seg * 2 + 1] = (g[3] and 0xFF).toChar()
                    }
                    Thread.sleep(40)
                    waited += 40
                }
            }
            println("%6.2f MHz  RSSI=%3d dBuV  %s  %s".format(freq, rssi, stereo, String(name)))
            if (rssi > bestRssi) { bestRssi = rssi; bestFreq = freq }
        }

        if (bestFreq > 0) {
            fm.setVolume(0)                                       // set volume, (level 0-15)
            fm.setFrequency(bestFreq)                             // tune, (frequencyMhz)
            for (level in 0..10) {                                // fade in the strongest station
                fm.setVolume(level)
                Thread.sleep(200)
            }
            println("Strongest: %.2f MHz".format(bestFreq))
        }
        fm.standby(true, false)                                   // power down, (enable, audioHighImpedance=false)
    }
}
