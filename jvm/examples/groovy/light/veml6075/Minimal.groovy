///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6075Minimal

/*
 * Minimal example: read UVA, UVB and the UV index once a second
 * (100 ms integration, normal dynamic, continuous mode).
 */

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS)                   // open I²C bus, device address, (bus, address=0x10) → I2CConnection
try {
    def sensor = new Veml6075Minimal(connection)                                           // construct driver, (connection) → Veml6075Minimal
    for (int i = 0; i < 20; i++) {
        def r = sensor.read()                                                             // Read UV, () → Reading(uva, uvb, uvIndex)
        System.out.printf("UVA %d  UVB %d  UV index %.2f%n", r.uva(), r.uvb(), r.uvIndex())
        Thread.sleep(1000)
    }
} finally {
    connection.close()
}
