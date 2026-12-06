///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp30Full;

public class Demo {

    static final boolean DEDICATED_BUS = false;

    static String label(int tvoc) {
        if (tvoc < 220) return "good";
        if (tvoc < 660) return "moderate";
        if (tvoc < 2200) return "poor";
        return "unhealthy";
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp30Full(connection);                                                 // Create SGP30 driver, (connection) → Sgp30Full
            sensor.init();                                                                          // Read serial ID, Init_air_quality, () → void

            // --- Identity and self-test ---
            // The serial ID and feature set identify the part. The self-test is a
            // production test that disturbs the air-quality algorithm, so the
            // algorithm is restarted right after it.
            System.out.printf("serial %012x, feature set 0x%04x%n",
                    sensor.serialId(), sensor.featureSet());                                        // Serial ID, () → long / Feature set, () → int
            System.out.println("self-test passed: " + sensor.selfTest());                          // Self-test (220 ms), () → boolean
            sensor.initAirQuality();                                                                // Init_air_quality, () → void

            // --- Humidity compensation ---
            // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
            // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
            // every few seconds.
            double ah = sensor.setHumidityFromRh(50.0, 25.0);                                       // Humidity from RH and T, (humidityRh, temperatureC) → double g/m³
            System.out.printf("absolute humidity %.2f g/m3%n", ah);
            sensor.setHumidity(ah);                                                                 // Absolute humidity, (absoluteHumidityGM3) → void

            // --- Air-quality monitor ---
            // The algorithm needs one measurement per second. The first 15 s are the
            // initialisation phase and return fixed 400 ppm / 0 ppb.
            long start = System.currentTimeMillis();
            for (int second = 0; second < 60; second++) {
                var r = sensor.read();                                                              // Measure air quality, () → Measurement {co2eqPpm, tvocPpb}
                if (second % 10 == 0) {
                    System.out.printf("%2d s  CO2eq %5d ppm  TVOC %5d ppb (%s)%n",
                            second, r.co2eqPpm(), r.tvocPpb(), label(r.tvocPpb()));
                }
                Thread.sleep(Math.max(0, start + (second + 1) * 1000L - System.currentTimeMillis()));
            }
            System.out.printf("single values: CO2eq %d ppm, TVOC %d ppb%n",
                    sensor.readCo2eq(), sensor.readTvoc());                                         // CO₂eq, () → int ppm / TVOC, () → int ppb

            // --- Baseline persistence ---
            // The baseline holds what the algorithm learned. Save it regularly (the
            // Sensirion driver integration guide recommends hourly once the sensor
            // has run for 12 h) and restore it after Init_air_quality on the next
            // start-up.
            var baseline = sensor.getBaseline();                                                    // Baseline, () → Baseline {co2eq, tvoc}
            System.out.printf("baseline CO2eq 0x%04x, TVOC 0x%04x%n", baseline.co2eq(), baseline.tvoc());
            sensor.setBaseline(baseline.co2eq(), baseline.tvoc());                                  // Restore baseline, (co2eq, tvoc) → void

            // --- Raw signals ---
            // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
            var raw = sensor.readRaw();                                                             // Raw signals, () → RawSignals {h2, ethanol}
            System.out.printf("raw H2 %d, ethanol %d%n", raw.h2(), raw.ethanol());

            // --- Raw command access ---
            System.out.printf("feature set via readWord: 0x%04x%n", sensor.readWord(0x202F));       // Raw read, (command) → int
            sensor.writeCommand(0x2061, new byte[] {0x0B, (byte) 0x92});                            // Raw write, (command, data) → void
            System.out.println("humidity reset to the 11.57 g/m3 default");

            // --- Soft reset ---
            // The general-call reset reaches every device on the bus that supports
            // the general call, so it is skipped unless the SGP30 has its own bus.
            if (DEDICATED_BUS) {
                try (var generalCall = new I2CConnection(bus, 0x00)) {
                    sensor.softReset(generalCall);                                                  // General-call soft reset, (generalCall) → void
                }
                System.out.println("soft reset done, algorithm restarted");
            } else {
                System.out.println("soft reset skipped (shared bus)");
            }
        }
    }
}
