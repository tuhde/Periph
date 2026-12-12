///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp30Full;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x58").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp30Full(connection);                                                 // Create SGP30 driver, (connection) → Sgp30Full
            // The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
            sensor.init();                                                                          // Read serial ID, Init_air_quality, () → void
            // The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.

            System.out.printf("serial %012x%n", sensor.serialId());                                // Serial ID, () → long (48 bit)
            // Command 0x3682, three CRC-checked words.
            System.out.printf("feature set 0x%04x%n", sensor.featureSet());                        // Feature set, () → int
            // Command 0x202F, e.g. 0x0020.
            System.out.println("self-test passed: " + sensor.selfTest());                          // Self-test, () → boolean
            // Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
            sensor.initAirQuality();                                                                // Init_air_quality, () → void
            // Command 0x2003; the next 15 s return 400 ppm / 0 ppb.
            System.out.println(sensor.read());                                                      // Measure air quality, () → Measurement {co2eqPpm, tvocPpb}
            // Command 0x2008, waits 12 ms; call once per second.
            System.out.println(sensor.readCo2eq());                                                 // CO₂eq, () → int ppm
            // One air-quality measurement, CO₂eq word only.
            System.out.println(sensor.readTvoc());                                                  // TVOC, () → int ppb
            // One air-quality measurement, TVOC word only.
            System.out.println(sensor.readRaw());                                                   // Raw signals, () → RawSignals {h2, ethanol}
            // Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
            var baseline = sensor.getBaseline();                                                    // Baseline, () → Baseline {co2eq, tvoc}
            // Command 0x2015; store it in non-volatile memory.
            sensor.setBaseline(baseline.co2eq(), baseline.tvoc());                                  // Restore baseline, (co2eq, tvoc) → void
            // Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
            sensor.setHumidity(11.57);                                                              // Absolute humidity, (absoluteHumidityGM3) → void
            // Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
            System.out.println(sensor.setHumidityFromRh(50.0, 25.0));                               // Humidity from RH and T, (humidityRh, temperatureC) → double g/m³
            // About 11.5 g/m³ at 50 %RH and 25 °C.
            System.out.printf("0x%04x%n", sensor.readWord(0x202F));                                 // Raw read, (command) → int
            // Writes the command, waits 10 ms, reads one CRC-checked word.
            sensor.writeCommand(0x2061, new byte[] {0x0B, (byte) 0x92});                            // Raw write, (command, data) → void
            // The driver appends a CRC to every parameter word.
            // sensor.softReset(new I2CConnection(bus, 0x00));                                      // General-call soft reset, (generalCall) → void
            // Resets every general-call device on the bus, then re-runs Init_air_quality; dedicated buses only.
        }
    }
}
