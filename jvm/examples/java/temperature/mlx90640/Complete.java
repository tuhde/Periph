///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90640Full;

public class Complete {

    static final boolean WRITE_EEPROM = false;   // set true to program a new I²C address (limited EEPROM write cycles)

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90640Full(connection);                                              // Create MLX90640 Full driver, (connection) → Mlx90640Full
            sensor.init();                                                                          // Read the EEPROM calibration, () → void
                                                                                                    // waits 80 ms + one refresh period, 832 EEPROM words
            double[] frame = sensor.readFrame();                                                    // Read frame, () → double[768] °C
                                                                                                    // two subpages, NaN for failed pixels
            System.out.printf("pixel (0,0) %.1f °C%n", frame[0]);
            System.out.printf("ambient %.2f °C%n", sensor.readAmbient());                           // Read ambient, () → double °C
                                                                                                    // Ta from a new subpage
            var sub = sensor.readSubpage();                                                         // Read subpage, () → Subpage{subpage, values}
                                                                                                    // only that subpage's chess pixels are valid
            System.out.println("subpage " + sub.subpage);
            System.out.printf("pixel (12,16) %.2f °C%n", sensor.readPixel(12, 16));                 // Read pixel, (row, column) → double °C
                                                                                                    // from the latest frame
            int[] raw = sensor.readRaw();                                                           // Read raw RAM, () → int[832]
                                                                                                    // 0x0400–0x073F, signed
            System.out.println("raw VDDpix " + raw[810] + " PTAT " + raw[800]);
            System.out.println("data ready " + sensor.dataReady());                                 // Read new_data, () → boolean
                                                                                                    // status register bit 3
            sensor.clearDataReady();                                                                // Clear new_data, () → void

            sensor.setRefreshRate(4);                                                               // Set refresh rate, (hertz) → void
                                                                                                    // 0.5–64 Hz per subpage
            System.out.println("refresh rate " + sensor.getRefreshRate() + " Hz");                  // Read refresh rate, () → double Hz
            sensor.setResolution(19);                                                               // Set ADC resolution, (bits) → void
                                                                                                    // 16–19, corrected in the calculation
            System.out.println("resolution " + sensor.getResolution() + " bit");                    // Read ADC resolution, () → int bits
            sensor.setResolution(18);                                                               // Set ADC resolution, (bits) → void
            sensor.setChessMode(false);                                                             // Set reading pattern, (chess) → void
                                                                                                    // interleaved: offset correction, lower accuracy
            sensor.setChessMode(true);                                                              // Set reading pattern, (chess) → void
            sensor.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0);                               // Set subpage mode, (mode) → void
                                                                                                    // ALTERNATE, SUBPAGE0, SUBPAGE1
            sensor.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE);                              // Set subpage mode, (mode) → void

            sensor.setEmissivity(0.95);                                                             // Set emissivity, (epsilon) → void
                                                                                                    // 0.1–1.0, driver-side only
            System.out.println("emissivity " + sensor.getEmissivity());                             // Read emissivity, () → double
            sensor.setReflectedTemperature(20.0);                                                   // Set reflected temperature, (celsius) → void
                                                                                                    // null = Ta − 8 °C
            sensor.setReflectedTemperature(null);                                                   // Set reflected temperature, (celsius) → void
            sensor.setEmissivity(1.0);                                                              // Set emissivity, (epsilon) → void

            System.out.println("bad pixels " + sensor.badPixels());                                 // List bad pixels, () → List<Integer>
                                                                                                    // frame indices: failed (0x0000) or outlier
            sensor.correctBadPixels(true);                                                          // Enable bad-pixel correction, (on) → void
                                                                                                    // mean of the valid neighbours in readFrame
            sensor.readFrame();                                                                     // Read frame, () → double[768] °C
            sensor.correctBadPixels(false);                                                         // Enable bad-pixel correction, (on) → void

            sensor.stepMeasurement();                                                               // Start step measurement, () → void
                                                                                                    // sets start_of_measurement in 0x8000

            int control = sensor.readRegister(0x800D);                                              // Read register, (address) → int
                                                                                                    // control register 1
            System.out.printf("control register 1 0x%04X%n", control);
            sensor.writeRegister(0x800D, control);                                                  // Write register, (address, value) → void
                                                                                                    // EEPROM region 0x2400–0x273F refused
            if (WRITE_EEPROM) {
                sensor.setI2cAddress(0x34, true);                                                   // Program I²C address, (address, allowEepromWrite) → void
                                                                                                    // erase + write 0x240F, active after power cycle
            }
        }
    }
}
