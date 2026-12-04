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
    def sensor = new MAG3110Full(connection)                                                         // Create MAG3110 driver, (connection) → MAG3110Full
    sensor.init()                                                                                   // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → void

    // --- Identity and die temperature ---
    int id = sensor.whoAmI()                                                                        // Device ID, () → int (0xC4)
    double temp = sensor.readTemperature()                                                          // Die temperature, () → double °C
    System.out.printf("WHO_AM_I 0x%02X  die temperature %.0f C%n", id, temp)

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    println("rotate the board for 10 s ...")
    def off = sensor.calibrateOffsets(800)                                                          // Hard-iron calibration, (samples = 100) → int[] {x, y, z} counts
    println("stored offsets ${off as List} counts")

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    100.times {
        def f = sensor.readField()                                                                  // Read magnetic field, () → double[] {x, y, z} µT
        def heading = sensor.heading()                                                              // Compass heading, () → double degrees 0–360
        System.out.printf("%6.1f uT  heading %5.1f deg%n", Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading)
        Thread.sleep(200)
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    sensor.standby()                                                                                // STANDBY, () → void
    println("triggered ${sensor.trigger() as List}")                                                // Triggered measurement, () → double[] {x, y, z} µT
    sensor.active()                                                                                 // ACTIVE, () → void

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    sensor.sensorReset()                                                                            // Magnetic sensor reset, () → void
    println("after reset ${sensor.readField() as List}")
} finally {
    connection.close()
}
