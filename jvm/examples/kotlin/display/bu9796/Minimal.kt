///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.BU9796Minimal

// Minimal example: walk one lit segment across COM0 with the defaults
// (1/8 duty, 1/4 bias, 80 Hz, EVR 0, RAM cleared, display on), then clear.

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, BU9796Minimal.DEFAULT_ADDRESS).use { connection ->       // open I²C bus, (bus, address 0x3E) → I2CConnection
        val lcd = BU9796Minimal(connection)                                     // construct driver, runs the start sequence, (connection) → BU9796Minimal

        for (seg in 0 until BU9796Minimal.SEGMENTS) {
            lcd.setSegment(seg, 0, true)                                        // Set one segment, (seg 0–14, com 0–7, on) → Unit
            println("segment $seg on")
            Thread.sleep(200)
        }
        lcd.clear()                                                             // Clear all segments, () → Unit
    }
}
