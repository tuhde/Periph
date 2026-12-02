///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.AK8975Full

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
    def sensor = new AK8975Full(connection)                                                         // Create AK8975 driver, (connection) → AK8975Full
    sensor.init()                                                                                   // Check WIA, read the fuse-ROM sensitivity, () → void
    // The chip stays in power-down; every read starts a single measurement.

    System.out.printf("WIA 0x%02x  INFO 0x%02x%n", sensor.whoAmI(), sensor.info())                 // Device ID, () → int / AKM device information, () → int
    println sensor.readSensitivity().toList()                                                       // Fuse-ROM sensitivity values, () → int[] {asax, asay, asaz}
    println sensor.readField().toList()                                                             // Measure magnetic field, () → double[] {x, y, z} µT
    // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); throws on HOFL / DERR / timeout.
    println sensor.readRaw().toList()                                                               // Raw counts, () → int[] {x, y, z}
    // Signed counts without the sensitivity adjustment.
    println sensor.readStatus().toList()                                                            // Status flags, () → boolean[] {drdy, hofl, derr}
    // Reading ST2 clears DRDY.
    println sensor.heading(2.5)                                                                     // Compass heading, (declinationDeg) → double degrees 0–360
    // Board flat: atan2(y, x) plus the declination.
    println sensor.selfTest().toList()                                                              // Self-test, () → double[] {passed 1/0, x, y, z}
    // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
    sensor.setOffset(1.0, -2.0, 0.5)                                                                // Hard-iron offset, (x, y, z µT) → void
    println sensor.getOffset().toList()                                                             // Hard-iron offset, () → double[] {x, y, z} µT
    sensor.setOffset(0, 0, 0)
    println sensor.calibrate(5).toList()                                                            // Min/max calibration, (seconds) → double[] {x, y, z} µT
    // Rotate the board while it runs; the offset is stored and subtracted by readField.
    println sensor.pollInterrupt()                                                                  // DRDY flag, () → boolean
    sensor.onInterrupt({ double x, double y, double z -> System.out.printf("DRDY %.1f %.1f %.1f%n", x, y, z) })   // Subscribe to DRDY, (callback(x, y, z)) → void
    // Rising edge on connection.intPin(), otherwise polled every 5 ms.
    Thread.sleep(1000)
    sensor.offInterrupt()                                                                           // Unsubscribe, () → void
    sensor.powerDown()                                                                              // Power-down mode, () → void
    // sensor.disableI2c(true)                                                                      // Disable I²C until power cycle, (confirm) → void
    // Irreversible without a power cycle.
} finally {
    connection.close()
}
