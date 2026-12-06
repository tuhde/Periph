///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.IST8310Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new IST8310Minimal(connection)                                                      // Create IST8310 driver, (connection) → IST8310Minimal
    sensor.init()                                                                                   // Check WAI, set 16× averaging and normal pulse duration, () → void

    while (true) {
        def f = sensor.readField()                                                                  // Measure magnetic field, () → double[] {x, y, z} µT
        System.out.printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT%n", f[0], f[1], f[2])
        Thread.sleep(200)
    }
} finally {
    connection.close()
}
