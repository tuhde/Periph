///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8577CFull;

// Demo example: Segment walk with bank flip: lights S1…S32 one at a time, prepares a second image in bank B and
// flips between the banks every 500 ms, then walks S1…S32 on both backplanes in duplex mode and clears the display.
public class Demo {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF8577CFull(connection);   // construct driver, (connection) → PCF8577CFull

            // --- Segment walk: light S1…S32 one at a time ---
            // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
            for (int s = 1; s <= 32; s++) {
                lcd.setSegment(s, true);    // set segment, (segment 1–32, on=true) → void
                Thread.sleep(50);
            }
            lcd.clear();                    // clear display, () → void

            // --- Two images, flipped with the BANK bit ---
            // Direct drive keeps two complete images (bank A = even, bank B = odd registers).
            // Loading a bank does not change what is shown; flipping to it sends only the
            // control byte, so the flip costs a single byte on the bus.
            lcd.writeSegments(0x55555555);  // write all segments, (bits 32-bit mask) → void
            lcd.writeBank(1, 0x2AAAAAAA);   // load a display memory, (bank 0/1, bits 32-bit mask) → void
            for (int i = 0; i <= 5; i++) {
                lcd.showBank(i % 2);        // display a bank, (bank 0/1) → void
                Thread.sleep(500);
            }
            lcd.showBank(0);                // display a bank, (bank 0/1) → void
            lcd.clear();                    // clear display, () → void

            // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
            // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
            // The register layout is the same, so the data written above is still in place.
            lcd.setMode(true);              // select drive mode, (duplex) → void
            for (int s = 1; s <= 32; s++) {
                lcd.setSegmentDuplex(s, 1, true);  // set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
                Thread.sleep(50);
                lcd.setSegmentDuplex(s, 1, false);  // set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
            }
            for (int s = 1; s <= 32; s++) {
                lcd.setSegmentDuplex(s, 2, true);  // set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
                Thread.sleep(50);
                lcd.setSegmentDuplex(s, 2, false);  // set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
            }

            // --- Finish: blank both backplanes, back to direct drive ---
            lcd.writeDuplex(0, 0);          // write both backplanes, (bp1 mask, bp2 mask) → void
            lcd.setMode(false);             // select drive mode, (duplex) → void
            lcd.clear();                    // clear display, () → void
        }
    }
}
