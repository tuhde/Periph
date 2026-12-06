///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp40Full;

public class Demo {

    static final boolean DEDICATED_BUS = false;

    /** Samples once per second; the Gas Index Algorithm assumes that cadence. */
    static void run(Sgp40Full sensor, int seconds, String note) throws Exception {
        System.out.println("--- " + note + " ---");
        long start = System.currentTimeMillis();
        for (int second = 0; second < seconds; second++) {
            var r = sensor.read();                                                                  // Measure VOC signal, () → Measurement {vocRaw, vocIndex}
            if (second % 5 == 0) {
                System.out.printf("%3d s  raw %5d  VOC index %3d%n", second, r.vocRaw(), r.vocIndex());
            }
            Thread.sleep(Math.max(0, start + (second + 1) * 1000L - System.currentTimeMillis()));
        }
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp40Full(connection);                                                 // Create SGP40 driver, (connection) → Sgp40Full
            sensor.init();                                                                          // Read serial number, () → void

            // --- Identity and self-test ---
            System.out.printf("serial %012x%n", sensor.serialNumber());                             // Serial number, () → long
            System.out.println("self-test passed: " + sensor.selfTest());                          // Self-test (320 ms), () → boolean

            // --- VOC index monitor ---
            // The VOC Index stays 0 during the 45 s blackout, then settles around 100 in clean indoor air.
            run(sensor, 90, "default compensation (50 %RH, 25 C)");

            // --- Live compensation ---
            // Feed the values of a humidity sensor (fixed numbers here) for accurate results.
            sensor.setCompensation(40.0, 22.0);                                                     // Store compensation, (humidityRh, temperatureC) → void
            System.out.println("raw with live compensation: " + sensor.readRaw());                  // Raw signal, () → int
            System.out.println("raw with explicit values: " + sensor.readRaw(60.0, 24.0));          // Raw signal with explicit values, (humidityRh, temperatureC) → int
            System.out.println("index: " + sensor.readVocIndex());                                  // VOC Index, () → int

            // --- VOC event ---
            // Hold a marker pen or an alcohol wipe near the sensor: the raw signal drops and the VOC Index rises above 100.
            run(sensor, 30, "VOC event: bring a marker pen near the sensor");

            // --- Back to defaults, heater off and on ---
            sensor.clearCompensation();                                                             // Default compensation, () → void
            sensor.heaterOff();                                                                     // Heater off, () → void
            Thread.sleep(2000);
            System.out.println("after heater off, the next read restarts the hotplate: " + sensor.read());   // Measure VOC signal, () → Measurement

            // --- Algorithm reset ---
            sensor.resetAlgorithm();                                                                // Reset the algorithm, () → void
            run(sensor, 50, "after resetAlgorithm: the blackout restarts (index 0 for 45 s)");

            // --- Raw command access ---
            System.out.printf("serial word 0 via readWord: 0x%04x%n", sensor.readWord(0x3682));      // Raw read, (command) → int
            sensor.writeCommand(0x3615, new byte[0]);                                               // Raw write, (command, data) → void
            System.out.println("heater switched off via writeCommand");

            // --- Soft reset ---
            // The general-call reset reaches every device on the bus that supports
            // the general call, so it is skipped unless the SGP40 has its own bus.
            if (DEDICATED_BUS) {
                try (var generalCall = new I2CConnection(bus, 0x00)) {
                    sensor.softReset(generalCall);                                                  // General-call soft reset, (generalCall) → void
                }
                System.out.println("soft reset done, algorithm cleared");
            } else {
                System.out.println("soft reset skipped (shared bus)");
            }
        }
    }
}
