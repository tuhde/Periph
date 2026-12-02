///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.AK8975Full;
import java.util.Arrays;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
            var sensor = new AK8975Full(connection);                                                // Create AK8975 driver, (connection) → AK8975Full
            sensor.init();                                                                          // Check WIA, read the fuse-ROM sensitivity, () → void
            // The chip stays in power-down; every read starts a single measurement.

            System.out.printf("WIA 0x%02x  INFO 0x%02x%n", sensor.whoAmI(), sensor.info());       // Device ID, () → int / AKM device information, () → int
            System.out.println(Arrays.toString(sensor.readSensitivity()));                          // Fuse-ROM sensitivity values, () → int[] {asax, asay, asaz}
            System.out.println(Arrays.toString(sensor.readField()));                                // Measure magnetic field, () → double[] {x, y, z} µT
            // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); throws on HOFL / DERR / timeout.
            System.out.println(Arrays.toString(sensor.readRaw()));                                  // Raw counts, () → int[] {x, y, z}
            // Signed counts without the sensitivity adjustment.
            System.out.println(Arrays.toString(sensor.readStatus()));                               // Status flags, () → boolean[] {drdy, hofl, derr}
            // Reading ST2 clears DRDY.
            System.out.println(sensor.heading(2.5));                                                // Compass heading, (declinationDeg) → double degrees 0–360
            // Board flat: atan2(y, x) plus the declination.
            System.out.println(Arrays.toString(sensor.selfTest()));                                 // Self-test, () → double[] {passed 1/0, x, y, z}
            // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
            sensor.setOffset(1.0, -2.0, 0.5);                                                       // Hard-iron offset, (x, y, z µT) → void
            System.out.println(Arrays.toString(sensor.getOffset()));                                // Hard-iron offset, () → double[] {x, y, z} µT
            sensor.setOffset(0, 0, 0);
            System.out.println(Arrays.toString(sensor.calibrate(5)));                               // Min/max calibration, (seconds) → double[] {x, y, z} µT
            // Rotate the board while it runs; the offset is stored and subtracted by readField.
            System.out.println(sensor.pollInterrupt());                                             // DRDY flag, () → boolean
            sensor.onInterrupt((x, y, z) -> System.out.printf("DRDY %.1f %.1f %.1f%n", x, y, z));  // Subscribe to DRDY, (callback(x, y, z)) → void
            // Rising edge on connection.intPin(), otherwise polled every 5 ms.
            Thread.sleep(1000);
            sensor.offInterrupt();                                                                  // Unsubscribe, () → void
            sensor.powerDown();                                                                     // Power-down mode, () → void
            // sensor.disableI2c(true);                                                             // Disable I²C until power cycle, (confirm) → void
            // Irreversible without a power cycle.
        }
    }
}
