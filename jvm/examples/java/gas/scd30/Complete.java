///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd30Full;

import java.util.Arrays;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            // The module has the fixed address 0x61; the bus must support clock stretching (≤ 100 kHz).
            var sensor = new Scd30Full(connection);                                                 // Create SCD30 driver, (connection) → Scd30Full
            // No bus access yet.
            sensor.init();                                                                          // Read firmware/interval, start measuring, () → void
            // Starts the continuous measurement without pressure compensation; stored settings are kept.

            System.out.println(Arrays.toString(sensor.firmwareVersion()));                         // Firmware version, () → int[] {major, minor}
            // Command 0xD100.
            System.out.println(sensor.read());                                                      // Next sample, () → Measurement {co2Ppm, temperatureC, humidityRh}
            // Polls the data-ready status, then reads 18 bytes with six CRCs.
            System.out.println(sensor.readCo2());                                                   // CO₂ of a fresh sample, () → double ppm
            // Each single-value call waits for its own sample (one interval).
            System.out.println(sensor.readTemperature());                                           // Temperature of a fresh sample, () → double °C
            // The temperature offset has already been subtracted.
            System.out.println(sensor.readHumidity());                                              // Humidity of a fresh sample, () → double %RH
            // Compensated for the temperature offset.
            System.out.println(sensor.dataReady());                                                 // New sample available, () → boolean
            // Command 0x0202; usually false right after a read.
            System.out.println(sensor.readMeasurement());                                           // Current sample without waiting, () → Measurement
            // Call after dataReady(); otherwise the values may be stale.

            sensor.stop();                                                                          // Stop measuring, () → void
            // Command 0x0104.
            sensor.start(101325);                                                                   // Start measuring, (pressurePa 0 or 70000–140000) → void
            // Pressure compensation with 1013 mbar; overrides the altitude until the next start.
            sensor.start();                                                                         // Start measuring, () → void
            // Without pressure compensation.

            sensor.setInterval(5);                                                                  // Measurement interval, (seconds 2–1800) → void
            // Stored in non-volatile memory; read() waits up to the interval plus 1 s.
            System.out.println(sensor.getInterval());                                               // Measurement interval, () → int s
            // 5.
            sensor.setInterval(2);                                                                  // Measurement interval, (seconds 2–1800) → void
            // Back to the default.
            sensor.setAutoCalibration(false);                                                       // Automatic self-calibration, (enabled) → void
            // ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
            System.out.println(sensor.getAutoCalibration());                                        // Automatic self-calibration, () → boolean
            // false.
            System.out.println(sensor.getForcedCalibration());                                      // FRC reference, () → int ppm
            // 400 unless a forced recalibration was applied.
            // sensor.setForcedCalibration(420);                                                    // Forced recalibration, (ppm 400–2000) → void
            // Only at a known reference concentration after ≥ 2 minutes of stable measurement.
            sensor.setTemperatureOffset(1.5);                                                       // Temperature offset, (kelvin 0–655.35) → void
            // Compensates self-heating; sent in 0.01 K units.
            System.out.println(sensor.getTemperatureOffset());                                      // Temperature offset, () → double K
            // 1.5.
            sensor.setAltitude(250);                                                                // Altitude compensation, (metres) → void
            // Used while no pressure is given to start().
            System.out.println(sensor.getAltitude());                                               // Altitude compensation, () → int m
            // 250.

            System.out.println(Integer.toHexString(sensor.readWord(0x4600)));                       // Raw read, (command) → int
            // Writes the command, waits 3 ms, reads one word and checks its CRC.
            sensor.writeWord(0x4600, 2);                                                            // Raw write, (command, value) → void
            // Appends the argument and its CRC.
            sensor.softReset();                                                                     // Soft reset, () → void
            // Waits 2 s and restarts the measurement; stored settings survive.
            System.out.println(sensor.read());                                                      // Next sample, () → Measurement
            // First sample after the reset.
        }
    }
}
