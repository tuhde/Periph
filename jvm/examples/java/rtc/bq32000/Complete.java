///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.rtc.BQ32000Full;

public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, BQ32000Full.DEFAULT_ADDRESS)) {         // open I²C bus, fixed device address, (bus, address) → I2CConnection
            var rtc = new BQ32000Full(connection);                                           // Create BQ32000 Full driver, (connection) → BQ32000Full
                                                                                             // reads the clock registers once, no writes

            rtc.setDatetime(2026, 11, 28, 6, 14, 30, 0);                                     // Set calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → void
                                                                                             // one 7-byte write; STOP = 0, OF = 0, century off
            var dt = rtc.getDatetime();                                                      // Read calendar clock, () → DateTime
                                                                                             // decodes the seven BCD registers 0x00–0x06
            boolean failed = rtc.oscillatorFailed();                                         // Query oscillator-fail flag, () → boolean
                                                                                             // true after the first power-up or a crystal dropout
            rtc.clearOscillatorFail();                                                       // Clear oscillator-fail flag, () → void
                                                                                             // read-modify-write of MINUTES bit 7
            rtc.stopOscillator();                                                            // Stop the oscillator, () → void
                                                                                             // STOP = 1, the clock no longer advances
            rtc.startOscillator();                                                           // Start the oscillator, () → void
                                                                                             // STOP = 0; 1 then 0 force-starts a fresh chip

            rtc.setCentury(true, 0);                                                         // Write century bits, (enable, century) → void
                                                                                             // CENT toggles when the year rolls 99 → 00
            var century = rtc.getCentury();                                                  // Read century bits, () → Century(enabled, century)

            rtc.setCalibration(12.2);                                                        // Set calibration, (ppm −126.5…+63.5) → void
                                                                                             // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
            double ppm = rtc.getCalibration();                                               // Read calibration, () → double ppm

            rtc.setCalibrationOutput(1);                                                     // Output test signal on IRQ, (hz 512|1|null) → void
                                                                                             // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
            rtc.setCalibrationOutput(null);                                                  // Turn the test signal off, (null) → void
            rtc.setIrq(true);                                                                // Drive IRQ as a level, (level) → void
                                                                                             // FT = 0, OUT = 1: open drain released (pull-up to VCC)

            rtc.enableTrickleCharge(false);                                                  // Enable trickle charger, (fetBypass) → void
                                                                                             // supercap only — never with a primary coin cell
            rtc.disableTrickleCharge();                                                      // Disable trickle charger, () → void
                                                                                             // TCHE = 0xA, TCH2 = 0, TCFE = 0

            int cfg1 = rtc.readRegister(0x07);                                               // Read raw register, (reg 0x00–0x09) → int
            rtc.writeRegister(0x07, cfg1);                                                   // Write raw register, (reg 0x00–0x09, value) → void
                                                                                             // reserved bits of 0x08/0x09 are preserved

            System.out.printf("%04d-%02d-%02d wd=%d %02d:%02d:%02d oscillatorFailed=%b%n",
                    dt.year(), dt.month(), dt.day(), dt.weekday(), dt.hour(), dt.minute(), dt.second(), failed);
            System.out.printf("century %s calibration %.2f ppm CAL_CFG1=0x%02X%n", century, ppm, cfg1);
        }
    }
}
