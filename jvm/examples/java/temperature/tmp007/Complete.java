///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.TMP007Full;

import java.util.Map;

/**
 * Exercises every method in the TMP007 public API; the power-on defaults are restored at the end.
 */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, TMP007Full.DEFAULT_ADDRESS)) {      // open I²C bus, device address, (bus, address=0x40) → I2CConnection
            var sensor = new TMP007Full(connection);                                      // construct driver, checks DEVICE_ID, (connection) → TMP007Full

            System.out.printf("device id 0x%04X%n", sensor.deviceId());                   // Read device ID, () → int
            System.out.printf("object %.3f °C%n", sensor.objectTemperature());            // Read object temperature, () → double °C
                                                                                          // waits for the first conversion; TOBJ >> 2 x 0.03125
            System.out.printf("die %.3f °C%n", sensor.dieTemperature());                  // Read die temperature, () → double °C
            System.out.printf("raw %d %d%n", sensor.objectTemperatureRaw(),               // Read raw object count, () → int
                    sensor.dieTemperatureRaw());                                          // Read raw die count, () → int
                                                                                          // signed 14-bit counts, 0.03125 °C per LSB
            System.out.printf("voltage %.3f uV%n", sensor.sensorVoltage() * 1e6);         // Read thermopile voltage, () → double V
                                                                                          // 156.25 nV per LSB
            System.out.println("valid " + sensor.dataValid());                            // Read data validity, () → boolean
                                                                                          // TOBJ bit 0 (nDV) = 0
            System.out.println("ready " + sensor.dataReady());                            // Read conversion-ready flag, () → boolean
                                                                                          // CRTF, cleared by the read
            System.out.printf("status 0x%04X%n", sensor.readStatus());                    // Read STATUS, () → int
                                                                                          // clears latched interrupt-mode flags

            sensor.setConversionRate(1);                                                  // Set conversion rate, (rate) → void
                                                                                          // 0..7; 1 = 2 averages, 0.51 s; restarts the conversion
            System.out.printf("conversion time %.2f s%n", sensor.conversionTime());       // Read conversion time, () → double s
            sensor.setTransientCorrection(true);                                          // Set transient correction, (enable) → void
                                                                                          // TC bit, enables the output filter

            sensor.setObjectLimits(20.0, 40.0);                                           // Set object limits, (low, high) → void
                                                                                          // 0.5 °C resolution, -256..+255.5 °C
            sensor.setDieLimits(0.0, 60.0);                                               // Set die limits, (low, high) → void
            var ol = sensor.getObjectLimits();                                            // Read object limits, () → double[]{low, high} °C
            var dl = sensor.getDieLimits();                                               // Read die limits, () → double[]{low, high} °C
            System.out.printf("object limits %.1f..%.1f, die limits %.1f..%.1f%n", ol[0], ol[1], dl[0], dl[1]);
            sensor.setAlertMode(false);                                                   // Set alert mode, (comparator) → void
                                                                                          // false = interrupt mode (flags latch until STATUS is read)

            Map<String, Double> co = sensor.getCoefficients();                            // Read coefficients, () → Map<String, Double>
                                                                                          // S0, A1, A2, B0, B1, B2, C2, TC0, TC1
            System.out.println("A1 " + co.get("A1"));
            sensor.setCoefficients(co);                                                   // Write coefficients, (Map<String, Double>) → void
                                                                                          // volatile registers only, the store command is not supported

            sensor.enableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);                   // Enable interrupt source, (source) → void
                                                                                          // sets the source bit in STATUS_MASK and ALRTEN
            sensor.onInterrupt(status -> System.out.printf("ALERT status 0x%04X%n", status)); // Subscribe, (callback[, intPin]) → void; falling edge, polls without an ALERT pin
            Thread.sleep(3000);
            System.out.printf("poll 0x%04X%n", sensor.pollInterrupt());                   // Poll STATUS, () → int
            sensor.offInterrupt();                                                        // Unsubscribe, () → void
            sensor.disableInterrupt(TMP007Full.SOURCE_CONVERSION_READY);                  // Disable interrupt source, (source) → void

            sensor.powerDown();                                                           // Power down, () → void
                                                                                          // MOD = 0, registers keep their values
            sensor.powerUp();                                                             // Power up, () → void
                                                                                          // MOD = 1, first result after one conversion time
            sensor.reset();                                                               // Reset, () → void
                                                                                          // RST bit, restores the power-on registers, re-checks DEVICE_ID
        }
    }
}
