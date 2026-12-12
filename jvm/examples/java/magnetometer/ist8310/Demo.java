///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.IST8310Full;
import java.util.Arrays;

public class Demo {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new IST8310Full(connection);                                               // Create IST8310 driver, (connection, rstPin = null) → IST8310Full
            sensor.init();                                                                          // Check WAI, set 16× averaging and normal pulse duration, () → void

            // --- Identity ---
            System.out.printf("WAI 0x%02x%n", sensor.whoAmI());                                     // Device ID, () → int (0x10)

            // --- Hard-iron calibration ---
            // Rotate the board slowly through all orientations for 10 s.
            System.out.println("rotate the board for 10 s ...");
            System.out.println("offset " + Arrays.toString(sensor.calibrate(10)));                  // Min/max calibration, (seconds) → double[] {x, y, z} µT
            System.out.println("stored " + Arrays.toString(sensor.getOffset()));                    // Hard-iron offset, () → double[] {x, y, z} µT

            // --- Digital compass: 5 Hz for 20 s ---
            for (int i = 0; i < 100; i++) {
                double[] f = sensor.readField();                                                    // Measure magnetic field, () → double[] {x, y, z} µT
                double heading = sensor.heading(0.0);                                               // Compass heading, (declinationDeg) → double degrees
                if (i % 5 == 0) {
                    System.out.printf("%6.1f uT  heading %5.1f deg%n", Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading);
                }
                Thread.sleep(200);
            }

            // --- Averaging and noise at rest ---
            // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
            for (int n : new int[]{1, 4, 16}) {
                sensor.setAveraging(n, n);                                                          // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → void
                int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int i = 0; i < 20; i++) {
                    int x = sensor.readRaw()[0];                                                    // Raw counts, () → int[] {x, y, z}
                    lo = Math.min(lo, x);
                    hi = Math.max(hi, x);
                }
                System.out.printf("%2dx averaging: X spread %d counts%n", n, hi - lo);
            }

            // --- Status flags ---
            System.out.println("data ready " + sensor.dataReady() + " overrun " + sensor.dataOverrun());   // DRDY flag, () → boolean / DOR flag, () → boolean

            // --- Soft reset restores the defaults (16x averaging) ---
            sensor.softReset();                                                                     // Software reset, () → void
            sensor.setOffset(0, 0, 0);                                                              // Hard-iron offset, (x, y, z µT) → void
            System.out.println("after reset " + Arrays.toString(sensor.readField()));
            // resetPin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
        }
    }
}
