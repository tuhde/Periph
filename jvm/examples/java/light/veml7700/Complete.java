///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml7700Full;
import it.uhde.periph.chips.light.Veml7700Minimal;

/**
 * Complete example: exercise every method of Veml7700Full — lux, raw and WHITE counts, gain,
 * integration time, persistence, threshold window and flags, power saving, shutdown/wake,
 * device ID and auto-ranging.
 */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Veml7700Minimal.DEFAULT_ADDRESS)) {              // open I²C bus, device address, (bus, address=0x10) → I2CConnection
            var sensor = new Veml7700Full(connection);                                             // construct driver, (connection) → Veml7700Full
                                                                                                   // checks ID, gain ×1, 100 ms, powered on

            System.out.printf("id 0x%04X%n", sensor.readId());                                     // Read the ID register, () → int
                                                                                                   // 0xC481 for the 0x10 part
            System.out.printf("%.2f lx%n", sensor.readLux());                                      // Read illuminance, () → double lx
                                                                                                   // raw × resolution, linear
            System.out.println("raw " + sensor.readRaw());                                         // Read ALS count, () → int
                                                                                                   // 0–65535
            System.out.println("white " + sensor.readWhite());                                     // Read WHITE count, () → int
                                                                                                   // 0–65535, no lux conversion
            System.out.println("resolution " + sensor.resolution());                               // Resolution, () → double lx per count
                                                                                                   // 0.0672 at gain ×1, 100 ms

            sensor.setGain(2);                                                                     // Gain, (gain 0.125/0.25/1/2) → void
                                                                                                   // waits two integration times
            System.out.println("gain " + sensor.getGain());                                        // Gain, () → double
                                                                                                   // current ALS_GAIN
            sensor.setIntegrationTime(200);                                                        // Integration time, (ms 25/50/100/200/400/800) → void
                                                                                                   // waits two integration times
            System.out.println("integration " + sensor.getIntegrationTime() + " ms");              // Integration time, () → int ms
                                                                                                   // current ALS_IT
            sensor.setGain(1);                                                                     // Gain, (gain) → void
                                                                                                   // back to the default
            sensor.setIntegrationTime(100);                                                        // Integration time, (ms) → void
                                                                                                   // back to the default

            sensor.setPersistence(4);                                                              // Persistence, (count 1/2/4/8) → void
                                                                                                   // crossings needed before a flag is set
            sensor.setThresholds(100, 20000);                                                      // Threshold window, (low, high) → void
                                                                                                   // raw counts, ALS_WL / ALS_WH
            System.out.println(sensor.getThresholds());                                            // Threshold window, () → Thresholds(low, high)
                                                                                                   // raw counts
            sensor.enableThresholdFlags(true);                                                     // Threshold flags, (enable) → void
                                                                                                   // ALS_INT_EN; no interrupt pin
            Thread.sleep(500);
            System.out.printf("flags 0x%04X%n", sensor.readInterruptFlags());                      // Threshold flags, () → int
                                                                                                   // 0x8000 low, 0x4000 high
            sensor.enableThresholdFlags(false);                                                    // Threshold flags, (enable) → void
                                                                                                   // flags off again

            sensor.setPowerSaving(2);                                                              // Power saving, (mode 1–4) → void
                                                                                                   // refresh 1100 ms at 100 ms integration
            sensor.setPowerSaving(2, false);                                                       // Power saving, (mode, enable) → void
                                                                                                   // back to continuous measurement

            sensor.shutdown();                                                                     // Shut down, () → void
                                                                                                   // ALS_SD = 1, 0.5 µA, last data kept
            sensor.wake();                                                                         // Wake, () → void
                                                                                                   // ALS_SD = 0, waits one integration time

            System.out.printf("auto %.2f lx%n", sensor.autoRange());                               // Auto range, () → double lx
                                                                                                   // keeps the count within 1000–30000
        }
    }
}
