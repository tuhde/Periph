///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.AK8975Full;
import java.util.Arrays;

public class Demo {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0C").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new AK8975Full(connection);                                                // Create AK8975 driver, (connection) → AK8975Full
            sensor.init();                                                                          // Check WIA, read the fuse-ROM sensitivity, () → void

            // --- Identity ---
            System.out.printf("WIA 0x%02x  INFO 0x%02x  ASA %s%n", sensor.whoAmI(), sensor.info(),  // Device ID, () → int / AKM information, () → int
                    Arrays.toString(sensor.readSensitivity()));                                     // Fuse-ROM values, () → int[] {asax, asay, asaz}

            // --- Self-test ---
            // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
            double[] st = sensor.selfTest();                                                        // Self-test, () → double[] {passed 1/0, x, y, z}
            System.out.println("self-test " + (st[0] == 1.0 ? "PASSED" : "FAILED") + " " + Arrays.toString(st));

            // --- Hard-iron calibration ---
            // Rotate the board slowly in all directions for 10 s.
            System.out.println("rotate the board for 10 s ...");
            System.out.println("offset " + Arrays.toString(sensor.calibrate(10)));                  // Min/max calibration, (seconds) → double[] {x, y, z} µT

            // --- Digital compass: 5 Hz for 20 s ---
            for (int i = 0; i < 100; i++) {
                double[] f = sensor.readField();                                                    // Measure magnetic field, () → double[] {x, y, z} µT
                double heading = sensor.heading(0.0);                                               // Compass heading, (declinationDeg) → double degrees
                if (i % 5 == 0) {
                    System.out.printf("%6.1f uT  heading %5.1f deg%n", Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading);
                }
                Thread.sleep(200);
            }

            // --- Status flags: DRDY clears when ST2 is read ---
            sensor.readField();
            System.out.println("flags " + Arrays.toString(sensor.readStatus()));                    // Status flags, () → boolean[] {drdy, hofl, derr}
            System.out.println("after reading ST2 " + Arrays.toString(sensor.readStatus()));

            // --- DRDY interrupt (pin if wired, else polled every 5 ms) ---
            System.out.println("pollInterrupt " + sensor.pollInterrupt());                          // DRDY flag, () → boolean
            sensor.onInterrupt((x, y, z) -> System.out.printf("DRDY  %.1f %.1f %.1f uT%n", x, y, z));   // Subscribe to DRDY, (callback(x, y, z)) → void
            Thread.sleep(1000);
            sensor.offInterrupt();                                                                  // Unsubscribe, () → void
            sensor.setOffset(0, 0, 0);                                                              // Hard-iron offset, (x, y, z µT) → void
            System.out.println("offset " + Arrays.toString(sensor.getOffset()));                    // Hard-iron offset, () → double[] {x, y, z} µT
            sensor.powerDown();                                                                     // Power-down mode, () → void
        }
    }
}
