///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.magnetometer.MAG3110Full

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr)
try {
    // The FXMS3110CD variant answers at 0x0F; the same driver works there.
    def sensor = new MAG3110Full(connection)                                                         // Create MAG3110 driver, (connection) → MAG3110Full
    sensor.init()                                                                                   // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → void
    // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).

    System.out.printf("WHO_AM_I 0x%02X%n", sensor.whoAmI())                                         // Device ID, () → int (0xC4)
    println(sensor.readField() as List)                                                             // Read magnetic field, () → double[] {x, y, z} µT
    // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
    println(sensor.readRaw() as List)                                                               // Raw counts, () → int[] {x, y, z}
    // Signed 16-bit counts; ±10000 counts = ±1000 µT.
    println(sensor.heading())                                                                       // Compass heading, () → double degrees 0–360
    // atan2(y, x); the board must be level (no tilt compensation).
    println(sensor.readTemperature())                                                               // Die temperature, () → double °C
    // 1 °C/LSB with an untrimmed offset.
    System.out.printf("DR_STATUS 0x%02X%n", sensor.readStatus())                                    // DR_STATUS, () → int
    println(sensor.pollInterrupt())                                                                 // ZYXDR flag, () → boolean
    sensor.setRate(10.0d, 32)                                                                       // Data rate, (odrHz, oversampling = 16: 16/32/64/128) → void
    // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
    println(sensor.getRate() as List)                                                               // Data rate, () → double[] {odrHz, oversampling}
    sensor.setRate(80.0d)
    sensor.setFastRead(true)                                                                        // Fast read, (on) → void
    // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
    println(sensor.readRaw() as List)
    sensor.setFastRead(false)
    sensor.setOffsets(100, -200, 50)                                                                // User offsets, (x, y, z counts ±10000) → void
    println(sensor.getOffsets() as List)                                                            // User offsets, () → int[] {x, y, z} counts
    sensor.setOffsets(0, 0, 0)
    sensor.setRawMode(true)                                                                         // Raw mode, (raw) → void
    // RAW = 1 ignores the user offsets (the factory calibration stays applied).
    sensor.setRawMode(false)
    println(sensor.calibrateOffsets(200) as List)                                                   // Hard-iron calibration, (samples = 100) → int[] {x, y, z} counts
    // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
    sensor.standby()                                                                                // STANDBY, () → void
    println(sensor.trigger() as List)                                                               // Triggered measurement, () → double[] {x, y, z} µT
    // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
    sensor.active()                                                                                 // ACTIVE, () → void
    sensor.sensorReset()                                                                            // Magnetic sensor reset, () → void
    // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
    sensor.onInterrupt { double x, double y, double z -> System.out.printf("INT1 %.1f %.1f %.1f%n", x, y, z) }   // Data-ready callback, (callback, pin = connection.intPin()) → void
    // Uses connection.intPin() on INT1 when present, otherwise polls at the ODR period.
    Thread.sleep(100)
    sensor.offInterrupt()                                                                           // Stop callbacks, () → void
} finally {
    connection.close()
}
