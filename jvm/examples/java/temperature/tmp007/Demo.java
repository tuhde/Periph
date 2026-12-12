///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.temperature.TMP007Full;

/**
 * Demo scenario: monitor an object's temperature for 30 s with limit alerts, then power-cycle.
 */
public class Demo {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, TMP007Full.DEFAULT_ADDRESS)) {      // open I²C bus, device address, (bus, address=0x40) → I2CConnection
            var sensor = new TMP007Full(connection);                                      // construct driver, (connection) → TMP007Full

            // --- Four averages (1.01 s), transient correction on ---
            sensor.setConversionRate(2);                                                  // Set conversion rate, (rate) → void
            sensor.setTransientCorrection(true);                                          // Set transient correction, (enable) → void
            System.out.printf("conversion time %.2f s%n", sensor.conversionTime());       // Read conversion time, () → double s

            // --- Object limits 20..40 °C, interrupt mode, object high/low sources only ---
            sensor.setObjectLimits(20.0, 40.0);                                           // Set object limits, (low, high) → void
            sensor.setDieLimits(-20.0, 80.0);                                             // Set die limits, (low, high) → void
            sensor.setAlertMode(false);                                                   // Set alert mode, (comparator) → void
            sensor.enableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW); // Enable interrupt sources, (source) → void

            // --- Monitor for 30 s ---
            for (int i = 0; i < 30; i++) {
                while (!sensor.dataReady()) Thread.sleep(50);                             // Read conversion-ready flag, () → boolean
                if (!sensor.dataValid()) {                                                // Read data validity, () → boolean
                    System.out.println("invalid sample");
                    continue;
                }
                var obj = sensor.objectTemperature();                                     // Read object temperature, () → double °C
                var die = sensor.dieTemperature();                                        // Read die temperature, () → double °C
                var volts = sensor.sensorVoltage();                                       // Read thermopile voltage, () → double V
                var status = sensor.readStatus() | sensor.pollInterrupt();                // Read STATUS, () → int
                System.out.printf("object %.3f °C, die %.3f °C, sensor %.3f uV, status 0x%04X%n", obj, die, volts * 1e6, status);
                if ((status & TMP007Full.SOURCE_OBJECT_HIGH) != 0) System.out.println("ALERT: object above limit");
                if ((status & TMP007Full.SOURCE_OBJECT_LOW) != 0) System.out.println("ALERT: object below limit");
            }

            // --- Comparator mode: 35 °C high, 30 °C low (hysteresis) ---
            sensor.setObjectLimits(30.0, 35.0);                                           // Set object limits, (low, high) → void
            sensor.setAlertMode(true);                                                    // Set alert mode, (comparator) → void
            sensor.disableInterrupt(TMP007Full.SOURCE_OBJECT_HIGH | TMP007Full.SOURCE_OBJECT_LOW); // Disable interrupt sources, (source) → void
            System.out.println("comparator mode");

            // --- Power down, then resume and reset ---
            sensor.powerDown();                                                           // Power down, () → void
            Thread.sleep(1000);
            sensor.powerUp();                                                             // Power up, () → void
            sensor.reset();                                                               // Reset, () → void
        }
    }
}
