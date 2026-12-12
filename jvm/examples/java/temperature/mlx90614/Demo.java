///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.chips.temperature.MLX90614Full;

/**
 * Non-contact thermometer: prints the ID and flags, reads object and ambient temperature once per second for 30 s (aim at a hot cup, a hand and a wall), writes the emissivity 1.0 → 0.95 and back (effective after a power cycle), prints the filter configuration, then sleeps and wakes the chip. GPIO 4 is wired to SDA through 1 kΩ for wake().
 */
public class Demo {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, MLX90614Full.DEFAULT_ADDRESS);                   // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
             var wakePin = new SysfsOutputPin(4)) {                                                   // wake pin wired to SDA, (gpio) → SysfsOutputPin
            wakePin.set(true);
            var sensor = new MLX90614Full(connection, MLX90614Full.DEFAULT_ADDRESS, wakePin);         // construct driver (no bus access), (connection, address=0x5A, wakePin=null) → MLX90614Full

            // --- Identify the sensor ---
            System.out.printf("ID 0x%016X%n", sensor.readId());                                       // Read device ID, () → long
            System.out.printf("flags 0x%04X%n", sensor.readFlags());                                  // Read flags, () → int
            System.out.printf("address 0x%02X%n", sensor.getAddress());                               // Read slave address, () → int
            double[] range = sensor.getRange();                                                       // Read PWM range, () → {toMinC, toMaxC} °C
            System.out.printf("range %.2f..%.2f °C%n", range[0], range[1]);

            // --- Thermometer: aim at a hot cup, a hand and a wall ---
            for (int i = 0; i < 30; i++) {
                double obj = sensor.readObjectTemperature();                                          // Read object temperature, () → double °C
                double amb = sensor.readAmbientTemperature();                                         // Read ambient temperature, () → double °C
                int raw = sensor.readRawIr(1);                                                        // Read raw IR, (channel 1–2) → int
                System.out.printf("obj %.2f °C / amb %.2f °C  raw IR1 %d%n", obj, amb, raw);
                Thread.sleep(1000);
            }
            try {
                System.out.printf("object 2 %.2f °C%n", sensor.readObject2Temperature());             // Read object 2 temperature, () → double °C
            } catch (java.io.IOException e) {
                System.out.println("single-zone part: no object 2");
            }
            System.out.printf("TA word 0x%04X%n", sensor.readRam(0x06));                              // Read RAM word, (address 0x00–0x1F) → int

            // --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
            var original = sensor.getEmissivity();                                                    // Read emissivity, () → double
            System.out.printf("emissivity %.3f%n", original);
            sensor.setEmissivity(0.95);                                                               // Write emissivity, (epsilon 0.1–1.0) → void
            System.out.printf("emissivity now %.3f (EEPROM 0x%04X)%n", sensor.getEmissivity(), sensor.readEeprom(0x04));// Read EEPROM word, (address 0x00–0x1F) → int
            sensor.setEmissivity(original);                                                           // Write emissivity, (epsilon 0.1–1.0) → void
            System.out.printf("emissivity restored %.3f%n", sensor.getEmissivity());

            // --- Filter configuration (rewritten with the current values) ---
            int config = sensor.getConfig();                                                          // Read CONFIG1, () → int
            int firCode = (config >> 8) & 7;
            System.out.printf("CONFIG1 0x%04X: IIR code %d, FIR code %d, gain code %d%n", config, config & 7, firCode, (config >> 11) & 7);
            sensor.setFilters(firCode >= 4 ? 128 << (firCode - 4) : 1024, config & 7);                // Set filters, (fir 128–1024, iir 0–7) → void
            sensor.setGain((config >> 11) & 7);                                                       // Set gain, (code 0–7) → void

            // --- Sleep and wake ---
            sensor.sleep();                                                                           // Enter sleep, () → void
            System.out.println("sleeping ...");
            Thread.sleep(3000);
            sensor.wake();                                                                            // Wake, () → void
            System.out.printf("awake: obj %.2f °C%n", sensor.readObjectTemperature());                // Read object temperature, () → double °C
        }
    }
}
