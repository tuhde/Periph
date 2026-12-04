///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.magnetometer.MAG3110Full;

import java.util.Arrays;

public class Demo {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x0E").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new MAG3110Full(connection);                                                // Create MAG3110 driver, (connection) → MAG3110Full
            sensor.init();                                                                          // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → void

            // --- Identity and die temperature ---
            int id = sensor.whoAmI();                                                               // Device ID, () → int (0xC4)
            double temp = sensor.readTemperature();                                                 // Die temperature, () → double °C
            System.out.printf("WHO_AM_I 0x%02X  die temperature %.0f C%n", id, temp);

            // --- Hard-iron calibration ---
            // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
            System.out.println("rotate the board for 10 s ...");
            int[] off = sensor.calibrateOffsets(800);                                               // Hard-iron calibration, (samples = 100) → int[] {x, y, z} counts
            System.out.println("stored offsets " + Arrays.toString(off) + " counts");

            // --- Compass: every 200 ms for 20 s ---
            // The Earth's field is 25–65 µT depending on the location.
            for (int i = 0; i < 100; i++) {
                double[] f = sensor.readField();                                                    // Read magnetic field, () → double[] {x, y, z} µT
                double heading = sensor.heading();                                                  // Compass heading, () → double degrees 0–360
                System.out.printf("%6.1f uT  heading %5.1f deg%n",
                        Math.sqrt(f[0] * f[0] + f[1] * f[1] + f[2] * f[2]), heading);
                Thread.sleep(200);
            }

            // --- Triggered measurement from STANDBY ---
            // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
            sensor.standby();                                                                       // STANDBY, () → void
            System.out.println("triggered " + Arrays.toString(sensor.trigger()));                   // Triggered measurement, () → double[] {x, y, z} µT
            sensor.active();                                                                        // ACTIVE, () → void

            // --- Magnetic sensor reset ---
            // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
            sensor.sensorReset();                                                                   // Magnetic sensor reset, () → void
            System.out.println("after reset " + Arrays.toString(sensor.readField()));
        }
    }
}
