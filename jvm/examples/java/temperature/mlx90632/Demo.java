///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90632Full;

import java.util.Arrays;

/**
 * Contactless thermometer: prints the product code and chip ID, reads the object and ambient
 * temperature once per second for 20 s, changes the emissivity to 0.95 and shows the effect, takes
 * one step-mode measurement, prints the raw RAM words and the cycle position and finally resets
 * the chip. Switching to the extended range and writing the refresh rate are skipped (they alter
 * the EEPROM / the measurement table).
 */
public class Demo {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x3A, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90632Full(connection);                                              // Create MLX90632 Full driver, (connection) → Mlx90632Full
            sensor.init();                                                                          // Read calibration, set brown_out, () → void

            // --- Identify the sensor ---
            System.out.printf("product code 0x%04X%n", sensor.productCode());                       // Read product code, () → int
            System.out.println("chip ID " + Arrays.toString(sensor.chipId()));                      // Read chip ID, () → int[3]
            System.out.println("refresh rate " + sensor.getRefreshRate() + " Hz");                  // Read refresh rate, () → double Hz

            // --- Thermometer: 20 s, one reading per second ---
            for (int i = 0; i < 20; i++) {
                double[] t = sensor.read();                                                         // Read temperatures, () → double[]{objectC, ambientC}
                System.out.printf("object %.2f °C  ambient %.2f °C%n", t[0], t[1]);
                Thread.sleep(1000);
            }

            // --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
            double before = sensor.readObject();                                                    // Read object temperature, () → double °C
            sensor.setEmissivity(0.95);                                                             // Set emissivity, (epsilon) → void
            double after = sensor.readObject();                                                     // Read object temperature, () → double °C
            System.out.printf("emissivity %.2f: %.2f °C → %.2f °C%n", sensor.getEmissivity(), before, after); // Read emissivity, () → double
            sensor.setEmissivity(1.0);                                                              // Set emissivity, (epsilon) → void

            // --- Step mode: one measurement on demand ---
            sensor.setMode(Mlx90632Full.Mode.STEP);                                                 // Set mode, (mode) → void
            double[] t = sensor.measureOnce();                                                      // Step measurement, () → double[]{objectC, ambientC}
            System.out.printf("step: object %.2f °C  ambient %.2f °C%n", t[0], t[1]);
            sensor.setMode(Mlx90632Full.Mode.CONTINUOUS);                                           // Set mode, (mode) → void

            // --- Raw data ---
            System.out.printf("ambient only %.2f °C%n", sensor.readAmbient());                      // Read ambient temperature, () → double °C
            System.out.println("new data " + sensor.newData());                                     // Read new_data flag, () → boolean
            sensor.clearNewData();                                                                  // Clear new_data, () → void
            System.out.println("raw " + Arrays.toString(sensor.readRaw()));                         // Read raw RAM words, () → int[]
            System.out.println("cycle position " + sensor.cyclePosition());                         // Read cycle position, () → int
            int status = sensor.readRegister(0x3FFF);                                               // Read register, (address) → int
            System.out.printf("REG_STATUS 0x%04X%n", status);
            sensor.writeRegister(0x3FFF, status & ~1);                                              // Write register, (address, value) → void

            // --- Skipped: they alter the EEPROM / the measurement table ---
            // sensor.setMeasurementType(true);                                                     // Select measurement type, (extendedRange) → void (medical version only)
            // sensor.setRefreshRate(4.0, true);                                                    // Write refresh rate, (hertz, allowEepromWrite) → void

            sensor.softReset();                                                                     // Soft reset, () → void
            System.out.printf("after reset: object %.2f °C%n", sensor.readObject());                // Read object temperature, () → double °C
        }
    }
}
