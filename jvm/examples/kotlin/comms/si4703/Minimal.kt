///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.comms.Si4703Minimal

// The chip must have been reset into 2-wire mode since power-on (see Si4703Minimal.reset2wire).
fun main() {
    I2CConnection(1, 0x10).use { connection ->                    // open I²C bus 1, device 0x10, (bus, address) → I2CConnection
        val fm = Si4703Minimal(connection, 100.0, 8, false)       // construct driver, (connection, frequencyMhz=100.0, volume=8, crystalOscillator=false) → Si4703Minimal

        while (true) {
            val freq = fm.seek(true)   // seek to next station, (up=true) → Double?
            if (freq != null) {
                println("%.2f MHz".format(freq))
            }
            Thread.sleep(3000)
        }
    }
}
