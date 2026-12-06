///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.Mlx90632Full;

import java.util.Arrays;

public class Complete {

    static final boolean WRITE_EEPROM = false;   // set true to rewrite the refresh rate (limited EEPROM write cycles)
    static final boolean EXTENDED_RANGE = false; // set true on a medical-version part to try the extended range

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x3A").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr, null, null, 2)) {                          // open I²C bus, 16-bit register addresses, (bus, address=0x3A, null, null, regBytes=2) → I2CConnection
            var sensor = new Mlx90632Full(connection);                                              // Create MLX90632 Full driver, (connection) → Mlx90632Full
                                                                                                    // no bus access
            sensor.init();                                                                          // Read calibration, set brown_out, () → void
                                                                                                    // waits for eeprom_busy = 0

            System.out.printf("product code 0x%04X%n", sensor.productCode());                       // Read product code, () → int
                                                                                                    // EE_PRODUCT_CODE 0x2409: version and FOV
            System.out.println("chip ID " + Arrays.toString(sensor.chipId()));                      // Read chip ID, () → int[3]
                                                                                                    // 0x2405–0x2407

            double[] t = sensor.read();                                                             // Read temperatures, () → double[]{objectC, ambientC}
                                                                                                    // waits for new_data, clears it afterwards
            System.out.printf("object %.2f °C  ambient %.2f °C%n", t[0], t[1]);
            System.out.printf("object %.2f °C%n", sensor.readObject());                             // Read object temperature, () → double °C
                                                                                                    // still reads the full RAM set
            System.out.printf("ambient %.2f °C%n", sensor.readAmbient());                           // Read ambient temperature, () → double °C
                                                                                                    // sensor package temperature
            System.out.println("raw " + Arrays.toString(sensor.readRaw()));                         // Read raw RAM words, () → int[]
                                                                                                    // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
            System.out.println("new data " + sensor.newData());                                     // Read new_data flag, () → boolean
                                                                                                    // REG_STATUS bit 0
            sensor.clearNewData();                                                                  // Clear new_data, () → void
                                                                                                    // read-modify-write of REG_STATUS
            System.out.println("cycle position " + sensor.cyclePosition());                         // Read cycle position, () → int
                                                                                                    // REG_STATUS[6:2], 1 or 2

            sensor.setEmissivity(0.95);                                                             // Set emissivity, (epsilon) → void
                                                                                                    // 0.1–1.0, driver-side only
            System.out.println("emissivity " + sensor.getEmissivity());                             // Read emissivity, () → double
            System.out.printf("object at 0.95 %.2f °C%n", sensor.readObject());                     // Read object temperature, () → double °C
            sensor.setEmissivity(1.0);                                                              // Set emissivity, (epsilon) → void

            sensor.setMode(Mlx90632Full.Mode.STEP);                                                 // Set mode, (mode) → void
                                                                                                    // HALT, SLEEP_STEP, STEP, CONTINUOUS
            t = sensor.measureOnce();                                                               // Step measurement, () → double[]{objectC, ambientC}
                                                                                                    // two soc triggers so both table halves are fresh
            System.out.printf("step: object %.2f °C  ambient %.2f °C%n", t[0], t[1]);
            sensor.setMode(Mlx90632Full.Mode.CONTINUOUS);                                           // Set mode, (mode) → void

            System.out.println("refresh rate " + sensor.getRefreshRate() + " Hz");                  // Read refresh rate, () → double Hz
                                                                                                    // EE_MEAS_1 bits 10:8
            if (WRITE_EEPROM) {
                sensor.setRefreshRate(2.0, true);                                                   // Write refresh rate, (hertz, allowEepromWrite) → void
                                                                                                    // 0.5–64 Hz, EEPROM erase + write in halt mode
            }
            if (EXTENDED_RANGE) {
                sensor.setMeasurementType(true);                                                    // Select measurement type, (extendedRange) → void
                                                                                                    // reset, halt, meas_select 0x11, mode restored
                System.out.printf("extended object %.2f °C%n", sensor.read()[0]);                   // Read temperatures, () → double[]{objectC, ambientC}
                sensor.setMeasurementType(false);                                                   // Select measurement type, (extendedRange) → void
            }

            int control = sensor.readRegister(0x3001);                                              // Read register, (address) → int
                                                                                                    // raw 16-bit word, here REG_CONTROL
            System.out.printf("REG_CONTROL 0x%04X%n", control);
            sensor.writeRegister(0x3001, control);                                                  // Write register, (address, value) → void
                                                                                                    // EEPROM region 0x2400–0x24FF refused

            sensor.softReset();                                                                     // Soft reset, () → void
                                                                                                    // 0x3005 ← 0x0006, then re-initialise
            System.out.printf("after reset %.2f °C%n", sensor.readObject());                        // Read object temperature, () → double °C
        }
    }
}
