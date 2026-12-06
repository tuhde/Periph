///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.AK8975Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    def sensor = new AK8975Minimal(connection)                                                      // Create AK8975 driver, (connection) → AK8975Minimal
    sensor.init()                                                                                   // Check WIA, read the fuse-ROM sensitivity, () → void

    while (true) {
        def f = sensor.readField()                                                                  // Measure magnetic field, () → double[] {x, y, z} µT
        System.out.printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT%n", f[0], f[1], f[2])
        Thread.sleep(200)
    }
} finally {
    connection.close()
}
