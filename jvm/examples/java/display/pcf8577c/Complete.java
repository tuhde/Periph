///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8577CFull;

// Complete example: Calls every PCF8577CFull method once.
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3A"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3A) → I2CConnection
            var lcd = new PCF8577CFull(connection);   // construct driver, (connection) → PCF8577CFull
                                            // direct drive, bank A, all 32 segments off
            lcd.writeSegments(0x0000FFFF);  // write all segments, (bits 32-bit mask) → void
                                            // S1–S16 on, S17–S32 off, one transaction
            Thread.sleep(1000);
            lcd.setSegment(1, false);       // set segment, (segment 1–32, on=true) → void
                                            // S1 off, the shadow copy keeps the other 15
            lcd.setSegment(32, true);       // set segment, (segment 1–32, on=true) → void
                                            // S32 on
            Thread.sleep(1000);
            lcd.writeRaw(new byte[] {0x7F, 0x00, 0x70, 0x00});  // write raw bank-A bytes, (data 1–4 bytes) → void
                                                                // registers 0–3: S1–S7, none, S21–S23, none
            Thread.sleep(1000);
            lcd.clear();                    // clear display, () → void
                                            // all 32 segments off
            lcd.writeBank(1, 0x55555555);   // load a display memory, (bank 0/1, bits 32-bit mask) → void
                                            // fills bank B while bank A stays displayed
            lcd.showBank(1);                // display a bank, (bank 0/1) → void
                                            // control byte only: flips to bank B, data untouched
            Thread.sleep(1000);
            lcd.showBank(0);                // display a bank, (bank 0/1) → void
                                            // back to bank A (blank)
            lcd.setMode(true);              // select drive mode, (duplex) → void
                                            // duplex: 64 segments on BP1 + BP2
            lcd.writeDuplex(0x0000FFFF, 0x7FFF0000);  // write both backplanes, (bp1 mask, bp2 mask) → void
                                                      // one 8-byte transaction, SBV advances by 1
            lcd.setSegmentDuplex(1, 2, true);  // set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
                                               // S1 on BP2
            Thread.sleep(1000);
            lcd.setMode(false);             // select drive mode, (duplex) → void
                                            // back to direct drive
            lcd.setSubaddress(0);           // select cascade device, (subaddress 0–7) → void
                                            // V5:V3 of the next control bytes; no bus access
            lcd.writeRawAt(0, new byte[] {0x0F, 0x00, 0x70, 0x00});  // write at a segment byte vector, (sbv 0–63, data) → void
                                                                     // SBV 0 = device 0, register 0; +2 per byte in direct drive
            lcd.outputExpander(0x0000000F);  // use outputs as expander, (bits 32-bit mask) → void
                                             // S1–S4 driven, same as write_segments
            Thread.sleep(1000);
            lcd.clear();                    // clear display, () → void
                                            // all 32 segments off
        }
    }
}
