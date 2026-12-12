///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-groovy:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.IST8310Full

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    // Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
    def sensor = new IST8310Full(connection)                                                        // Create IST8310 driver, (connection, rstPin = null) → IST8310Full
    sensor.init()                                                                                   // Check WAI, set 16× averaging and normal pulse duration, () → void

    System.out.printf("WAI 0x%02x%n", sensor.whoAmI())                                              // Device ID, () → int (0x10)
    println sensor.readField().toList()                                                             // Measure magnetic field, () → double[] {x, y, z} µT
    // Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); throws IST8310Exception on timeout.
    println sensor.readRaw().toList()                                                               // Raw counts, () → int[] {x, y, z}
    // Signed 16-bit counts, 3.3 LSB/µT.
    println sensor.heading(2.5d)                                                                    // Compass heading, (declinationDeg = 0.0) → double degrees 0–360
    // Sensor plane level: atan2(y, x) plus the declination.
    println sensor.dataReady()                                                                      // DRDY flag, () → boolean
    println sensor.dataOverrun()                                                                    // Data-overrun flag, () → boolean
    sensor.setAveraging(4, 4)                                                                       // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → void
    // More samples lower the noise at the cost of a longer measurement.
    sensor.setOffset(1.0d, -2.0d, 0.5d)                                                             // Hard-iron offset, (x, y, z µT) → void
    println sensor.getOffset().toList()                                                             // Hard-iron offset, () → double[] {x, y, z} µT
    sensor.setOffset(0d, 0d, 0d)
    println sensor.calibrate(5.0d).toList()                                                         // Min/max calibration, (seconds = 10.0) → double[] {x, y, z} µT
    // Rotate the board while it runs; the offset is stored and subtracted by readField.
    sensor.softReset()                                                                              // Software reset, () → void
    // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
    // sensor.resetPin()                                                                            // Pulse RSTN, () → void
    // Needs an OutputPin on RSTN passed as rstPin to the constructor.
} finally {
    connection.close()
}
