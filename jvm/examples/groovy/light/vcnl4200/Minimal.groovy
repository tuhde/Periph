///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Vcnl4200Minimal

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, Vcnl4200Minimal.DEFAULT_ADDRESS)                   // open I²C bus, device address, (bus, address=0x51) → I2CConnection
try {
    def sensor = new Vcnl4200Minimal(connection)                                           // construct driver, (connection) → Vcnl4200Minimal
    for (int i = 0; i < 50; i++) {
        int proximity = sensor.readProximity()                                             // Read proximity, () → int counts
        double lux = sensor.readLux()                                                      // Read ambient light, () → double lux
        System.out.printf("proximity %d  %.1f lx%n", proximity, lux)
        Thread.sleep(200)
    }
} finally {
    connection.close()
}
