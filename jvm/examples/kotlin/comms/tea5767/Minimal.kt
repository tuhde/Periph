///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.comms.TEA5767Minimal

fun main() {
    I2CConnection(1, 0x60).use { connection ->                    // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
        val fm = TEA5767Minimal(connection, 100.0)                // construct driver, (connection, frequencyMhz=100.0 MHz) → TEA5767Minimal

        while (true) {
            val freq = fm.seek(true)                              // seek next station, (up=true) → Double? MHz
            if (freq == null) {
                fm.setFrequency(87.5)                             // tune to frequency, (frequencyMhz MHz)
            } else {
                println("%.2f MHz".format(freq))
            }
            Thread.sleep(3000)
        }
    }
}
