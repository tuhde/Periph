///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd41Full;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            // The sensor has the fixed address 0x62; keep the bus at 100 kHz or below.
            var sensor = new Scd41Full(connection);                                                 // Create SCD41 driver, (connection) → Scd41Full
            // No bus access yet.
            sensor.init();                                                                          // Stop, read serial, start periodic, () → void
            // Stops a measurement left running (500 ms), then starts the 5 s periodic mode.

            System.out.println(Long.toHexString(sensor.serialNumber()));                            // Serial number, () → long (48 bit)
            // Command 0x3682; idle only, so the driver stops and restarts the measurement.
            System.out.println(sensor.read());                                                      // Next sample, () → Measurement {co2Ppm, temperatureC, humidityRh}
            // Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
            System.out.println(sensor.readCo2());                                                   // CO₂ of a fresh sample, () → double ppm
            // Each single-value call waits for its own sample (5 s).
            System.out.println(sensor.readTemperature());                                           // Temperature of a fresh sample, () → double °C
            // The temperature offset has already been subtracted.
            System.out.println(sensor.readHumidity());                                              // Humidity of a fresh sample, () → double %RH
            // Compensated for the temperature offset.
            System.out.println(sensor.dataReady());                                                 // New sample available, () → boolean
            // Command 0xE4B8; usually false right after a read.
            while (!sensor.dataReady()) Thread.sleep(100);                                          // New sample available, () → boolean
            System.out.println(sensor.readMeasurement());                                           // Sample without waiting, () → Measurement
            // Call after dataReady(); each sample can be read only once.

            sensor.setTemperatureOffset(4.0);                                                       // Temperature offset, (kelvin 0–175) → void
            // Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
            System.out.println(sensor.getTemperatureOffset());                                      // Temperature offset, () → double K
            // About 4.0 (65536/175 steps).
            sensor.setAltitude(250);                                                                // Sensor altitude, (metres 0–65535) → void
            // Pressure compensation from the altitude.
            System.out.println(sensor.getAltitude());                                               // Sensor altitude, () → int m
            // 250.
            sensor.setAmbientPressure(101325);                                                      // Ambient pressure, (pressurePa) → void
            // Sent as 1013 hPa; allowed during measurement, overrides the altitude until reinit().
            sensor.setAutoCalibration(true);                                                        // Automatic self-calibration, (enabled) → void
            // ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
            System.out.println(sensor.getAutoCalibration());                                        // Automatic self-calibration, () → boolean
            // true.
            // System.out.println(sensor.forceRecalibration(420));                                  // Forced recalibration, (ppm) → int correction ppm
            // Only after > 3 minutes in a known, homogeneous concentration.
            // sensor.persistSettings();                                                            // Store settings in the EEPROM, () → void
            // At least 2000 write cycles; use sparingly.
            // sensor.factoryReset();                                                               // Factory reset, () → void
            // Erases the stored settings and the calibration history.

            sensor.stopPeriodic();                                                                  // Stop measuring, () → void
            // Command 0x3F86, waits 500 ms.
            System.out.println(sensor.measureSingleShot());                                         // Single-shot measurement, () → Measurement
            // Command 0x219D in idle mode, waits 5 s; discard the first two after power-up.
            System.out.println(sensor.measureSingleShotRhtOnly());                                  // Single-shot T/RH only, () → RhtMeasurement
            // Command 0x2196, waits 50 ms; CO₂ is not measured.
            sensor.startLowPowerPeriodic();                                                         // Low-power periodic mode, () → void
            // A sample about every 30 s; read() then waits up to 35 s.
            System.out.println(sensor.read());                                                      // Next sample, () → Measurement
            // First low-power sample.
            sensor.startPeriodic();                                                                 // Standard periodic mode, () → void
            // Stops the low-power mode first, then a sample every 5 s.
            System.out.println(sensor.selfTest());                                                  // Self test, () → boolean
            // Blocks 10 s; true means no malfunction.
            System.out.println(Integer.toHexString(sensor.readWord(0xE4B8)));                       // Raw read, (command) → int
            // Writes the command, waits 1 ms, reads one word and checks its CRC.
            sensor.writeWord(0xE000, 1013);                                                         // Raw write, (command, value) → void
            // Appends the argument and its CRC; no idle handling.
            sensor.reinit();                                                                        // Reload settings from the EEPROM, () → void
            // Unsaved settings (offset, altitude, pressure) are discarded.
            System.out.println(sensor.read());                                                      // Next sample, () → Measurement
            // First sample after the reinit.
        }
    }
}
