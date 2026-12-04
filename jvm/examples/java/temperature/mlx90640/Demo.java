///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

/*
 * Demo for the MLX90640 — thermal camera.
 *
 * Sets 4 Hz per subpage and prints a complete frame once per second for 20 s
 * as an ASCII image (eight temperature bands) with the minimum, maximum,
 * hotspot position and ambient temperature. Reports the failed pixels, shows
 * the effect of emissivity 0.95, reads the centre pixel, switches to 16-bit
 * resolution and to subpage 0 only, then restores the defaults. Programming a
 * new I²C address is documented but skipped (it writes the EEPROM).
 */

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90640Full;

public class Demo {

    static final String BANDS = " .:-=+*#";

    static void show(double[] frame) {
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        int hot = 0;
        for (int i = 0; i < frame.length; i++) {
            if (Double.isNaN(frame[i])) continue;
            lo = Math.min(lo, frame[i]);
            if (frame[i] > hi) { hi = frame[i]; hot = i; }
        }
        double span = hi > lo ? hi - lo : 1;
        for (int r = 0; r < 24; r++) {
            var line = new StringBuilder();
            for (int c = 0; c < 32; c++) {
                double t = frame[r * 32 + c];
                line.append(Double.isNaN(t) ? '?' : BANDS.charAt(Math.min(7, (int) ((t - lo) / span * 8))));
            }
            System.out.println(line);
        }
        System.out.printf("min %.1f °C  max %.1f °C  hotspot row %d column %d%n", lo, hi, hot / 32, hot % 32);
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90640Full(connection);                                              // Create MLX90640 Full driver, (connection) → Mlx90640Full
            sensor.init();                                                                          // Read the EEPROM calibration, () → void

            // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
            sensor.setRefreshRate(4);                                                               // Set refresh rate, (hertz) → void
            System.out.println("refresh " + sensor.getRefreshRate() + " Hz, " + sensor.getResolution() + " bit"); // Read refresh rate, () → double Hz; Read ADC resolution, () → int bits
            System.out.println("failed/outlier pixels: " + sensor.badPixels());                     // List bad pixels, () → List<Integer>
            sensor.correctBadPixels(true);                                                          // Enable bad-pixel correction, (on) → void

            // --- Thermal camera: one frame per second for 20 s ---
            for (int i = 0; i < 20; i++) {
                long start = System.currentTimeMillis();
                show(sensor.readFrame());                                                           // Read frame, () → double[768] °C
                System.out.printf("ambient %.1f °C%n", sensor.readAmbient());                       // Read ambient, () → double °C
                Thread.sleep(Math.max(0, 1000 - (System.currentTimeMillis() - start)));
            }

            // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
            double centre = sensor.readPixel(12, 16);                                               // Read pixel, (row, column) → double °C
            sensor.setEmissivity(0.95);                                                             // Set emissivity, (epsilon) → void
            sensor.setReflectedTemperature(null);                                                   // Set reflected temperature, (celsius) → void (null = Ta − 8 °C)
            sensor.readFrame();                                                                     // Read frame, () → double[768] °C
            System.out.printf("centre: ε=1.0 %.2f °C, ε=%.2f %.2f °C%n", centre,
                    sensor.getEmissivity(), sensor.readPixel(12, 16));                              // Read emissivity, () → double; Read pixel, (row, column) → double °C
            sensor.setEmissivity(1.0);                                                              // Set emissivity, (epsilon) → void

            // --- 16-bit resolution and subpage 0 only ---
            sensor.setResolution(16);                                                               // Set ADC resolution, (bits) → void
            sensor.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0);                               // Set subpage mode, (mode) → void
            sensor.clearDataReady();                                                                // Clear new_data, () → void
            while (!sensor.dataReady()) Thread.sleep(10);                                           // Read new_data, () → boolean
            var sub = sensor.readSubpage();                                                         // Read subpage, () → Subpage{subpage, values}
            System.out.printf("subpage %d at 16 bit: centre %.1f °C%n", sub.subpage, sub.values[12 * 32 + 16]);
            int[] raw = sensor.readRaw();                                                           // Read raw RAM, () → int[832]
            System.out.println("raw Ta_PTAT " + raw[800] + " VDDpix " + raw[810]);

            // --- Step mode trigger and raw register access ---
            sensor.stepMeasurement();                                                               // Start step measurement, () → void
            System.out.printf("status 0x%04X%n", sensor.readRegister(0x8000));                      // Read register, (address) → int

            // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
            sensor.setChessMode(true);                                                              // Set reading pattern, (chess) → void
            sensor.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE);                              // Set subpage mode, (mode) → void
            sensor.setResolution(18);                                                               // Set ADC resolution, (bits) → void
            int control = sensor.readRegister(0x800D);                                              // Read register, (address) → int
            sensor.writeRegister(0x800D, (control & ~0x0380) | (2 << 7));                           // Write register, (address, value) → void
            System.out.println("restored " + sensor.getRefreshRate() + " Hz");                      // Read refresh rate, () → double Hz

            // --- Skipped: writes the EEPROM (about 10 write cycles) ---
            // sensor.setI2cAddress(0x34, true);                                                    // Program I²C address, (address, allowEepromWrite) → void
        }
    }
}
