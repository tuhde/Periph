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
    def sensor = new AK8975Full(connection)                                                         // Create AK8975 driver, (connection) → AK8975Full
    sensor.init()                                                                                   // Check WIA, read the fuse-ROM sensitivity, () → void

    // --- Identity ---
    System.out.printf("WIA 0x%02x  INFO 0x%02x  ASA %s%n", sensor.whoAmI(), sensor.info(),         // Device ID, () → int / AKM information, () → int
            sensor.readSensitivity().toList())                                                      // Fuse-ROM values, () → int[] {asax, asay, asaz}

    // --- Self-test ---
    // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
    def st = sensor.selfTest()                                                                      // Self-test, () → double[] {passed 1/0, x, y, z}
    println "self-test " + (st[0] == 1.0d ? "PASSED" : "FAILED") + " " + st.toList()

    // --- Hard-iron calibration ---
    // Rotate the board slowly in all directions for 10 s.
    println "rotate the board for 10 s ..."
    println "offset " + sensor.calibrate(10).toList()                                               // Min/max calibration, (seconds) → double[] {x, y, z} µT

    // --- Digital compass: 5 Hz for 20 s ---
    for (int i = 0; i < 100; i++) {
        def f = sensor.readField()                                                                  // Measure magnetic field, () → double[] {x, y, z} µT
        def heading = sensor.heading(0.0)                                                           // Compass heading, (declinationDeg) → double degrees
        if (i % 5 == 0) {
            System.out.printf("%6.1f uT  heading %5.1f deg%n", Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading)
        }
        Thread.sleep(200)
    }

    // --- Status flags: DRDY clears when ST2 is read ---
    sensor.readField()
    println "flags " + sensor.readStatus().toList()                                                 // Status flags, () → boolean[] {drdy, hofl, derr}
    println "after reading ST2 " + sensor.readStatus().toList()

    // --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
    println "pollInterrupt " + sensor.pollInterrupt()                                               // DRDY flag, () → boolean
    sensor.onInterrupt({ double x, double y, double z -> System.out.printf("DRDY  %.1f %.1f %.1f uT%n", x, y, z) })   // Subscribe to DRDY, (callback(x, y, z)) → void
    Thread.sleep(1000)
    sensor.offInterrupt()                                                                           // Unsubscribe, () → void
    sensor.setOffset(0, 0, 0)                                                                       // Hard-iron offset, (x, y, z µT) → void
    println "offset " + sensor.getOffset().toList()                                                 // Hard-iron offset, () → double[] {x, y, z} µT
    sensor.powerDown()                                                                              // Power-down mode, () → void
} finally {
    connection.close()
}
