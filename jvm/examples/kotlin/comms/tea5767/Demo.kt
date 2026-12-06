///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.comms.TEA5767Full

data class Station(val freq: Double, val level: Int, val stereo: Boolean)

fun main() {
    I2CConnection(1, 0x60).use { connection ->                    // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
        val fm = TEA5767Full(connection, 87.5)                    // construct driver, (connection, frequencyMhz=87.5 MHz) → TEA5767Full

        // --- Scan the US/Europe band from the bottom ---
        // Each seek starts one 100 kHz step above the current station and stops on
        // the next one; null means the search ran into the top of the band.
        fm.configure(TEA5767Full.BAND_US_EUROPE, TEA5767Full.CLOCK_32K, true,
            TEA5767Full.DE_EMPHASIS_50US, TEA5767Full.SSL_MID)    // configure tuner, (band, clock, highSideInjection, deEmphasis, searchStopLevel)
        fm.setFrequency(87.5)                                     // tune to frequency, (frequencyMhz MHz)
        fm.mute(true)                                             // mute/unmute, (enable)

        val stations = mutableListOf<Station>()
        while (true) {
            val freq = fm.seek(true) ?: break                     // seek next station, (up=true) → Double? MHz

            // --- Let the stereo decoder lock, then log the station ---
            // The IF counter should read about 0x37 (225 kHz); counts outside
            // 0x31-0x3E hint that the search stopped beside the carrier.
            Thread.sleep(200)
            val s = fm.readStatus()                               // read all status fields, () → TEA5767Full.Status
            val note = if (s.ifCounter in 0x31..0x3E) "" else "  off-tune?"
            println("%6.2f MHz  level %2d %-15s %-6s  IF 0x%02X%s".format(freq, s.signalLevel,
                "#".repeat(s.signalLevel), if (s.stereo) "STEREO" else "mono", s.ifCounter, note))
            stations += Station(freq, s.signalLevel, s.stereo)
        }
        println()
        println("Scan complete: ${stations.size} station(s) found")

        // --- Play the best station: strongest level, stereo wins ties ---
        val best = stations.maxByOrNull { it.level * 2 + if (it.stereo) 1 else 0 }
        if (best != null) {
            fm.setFrequency(best.freq)                            // tune to frequency, (frequencyMhz MHz)
            fm.mute(false)                                        // mute/unmute, (enable)
            println("Now playing %.2f MHz".format(best.freq))
        }
    }
}
