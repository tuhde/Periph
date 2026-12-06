///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.BU9796Minimal

// Minimal example: walk one lit segment across COM0 with the defaults
// (1/8 duty, 1/4 bias, 80 Hz, EVR 0, RAM cleared, display on), then clear.

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, BU9796Minimal.DEFAULT_ADDRESS)          // open I²C bus, (bus, address 0x3E) → I2CConnection
try {
    def lcd = new BU9796Minimal(connection)                                     // construct driver, runs the start sequence, (connection) → BU9796Minimal

    for (int seg = 0; seg < BU9796Minimal.SEGMENTS; seg++) {
        lcd.setSegment(seg, 0, true)                                            // Set one segment, (seg 0–14, com 0–7, on) → void
        println("segment ${seg} on")
        Thread.sleep(200)
    }
    lcd.clear()                                                                 // Clear all segments, () → void
} finally {
    connection.close()
}
