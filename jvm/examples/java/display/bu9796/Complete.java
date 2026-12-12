///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.BU9796Full;

// Complete example: exercise every method of BU9796Full — shadow-RAM
// segments, raw display data, contrast, duty, frame frequency, inversion,
// all-pixel mode, register read-back, software reset and display on/off.
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, BU9796Full.DEFAULT_ADDRESS)) {   // open I²C bus, (bus, address 0x3E) → I2CConnection
            var lcd = new BU9796Full(connection);                                       // construct Full driver, (connection) → BU9796Full
                                                                                        // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

            lcd.setSegment(3, 5, true);                                                 // Set one segment, (seg 0–14, com 0–7, on) → void
                                                                                        // updates the shadow RAM and writes that column
            System.out.println("pixel 3/5: " + lcd.getPixel(3, 5));                     // Read shadow pixel, (seg 0–14, com 0–7) → boolean
                                                                                        // no bus access
            lcd.writeRaw(0, new byte[] {(byte) 0xFF, (byte) 0x81, 0x42});               // Write display data, (address 0–14, data) → void
                                                                                        // bit n = COMn; also copied into the shadow RAM
            lcd.update();                                                               // Write whole shadow RAM, () → void
                                                                                        // one transaction of 15 bytes
            lcd.clear();                                                                // Clear all segments, () → void
            lcd.setContrast(10);                                                        // Set EVR, (evr 0–31) → void
                                                                                        // V0 = 0.75 × VLCD at EVR 10
            lcd.setDuty(true);                                                          // Set duty, (duty8) → void
                                                                                        // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
            lcd.setFrameRate(71);                                                       // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void
                                                                                        // DISCTL plus the MODESET 200 Hz-mode bit
            lcd.setInversion(true);                                                     // Set drive waveform, (line) → void
                                                                                        // true = line inversion, false = frame inversion
            lcd.allPixels(BU9796Full.AllPixels.ON);                                     // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
            lcd.allPixels(BU9796Full.AllPixels.NORMAL);                                 // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
                                                                                        // back to showing the RAM
            System.out.printf("REG1: 0x%02X%n", lcd.readRegister(1));                   // Read register, (which 1–2) → int
            System.out.printf("REG2: 0x%02X%n", lcd.readRegister(2));                   // Read register, (which 1–2) → int
                                                                                        // REG2 bit 2 = display on
            lcd.softwareReset();                                                        // Software reset, () → void
                                                                                        // display off, defaults restored, RAM kept
            lcd.update();                                                               // Write whole shadow RAM, () → void
            lcd.displayOn();                                                            // Display on, () → void
                                                                                        // waits two frames before returning
            lcd.displayOff();                                                           // Display off, () → void
            System.out.println("done");
        }
    }
}
