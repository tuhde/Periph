///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-java:1.6.2

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.PCF8566Full;

// Complete example: every PCF8566Full method once.
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.decode(System.getenv().getOrDefault("I2C_ADDR", "0x3E"));
        try (var connection = new I2CConnection(bus, addr)) {   // open I²C bus, (bus, address=0x3E) → I2CConnection
            int[] seg = PCF8566Full.SEVEN_SEG;
            var lcd = new PCF8566Full(connection);   // construct driver, (connection) → PCF8566Full
                                                     // 1:4 mux, 1/3 bias, display on, RAM cleared
            lcd.setDigit7seg(0, seg[1] | PCF8566Full.SEG_DP);   // write one digit, (position 0–11, segments) → void
                                                                // "1." at RAM column 0 (two columns per digit)
            lcd.writeRaw(2, new byte[]{(byte) seg[2], (byte) seg[3]});   // write raw display data, (address 0–23, data) → void
                                                                         // "23" at columns 2–5, one byte per digit in 1:4 mode
            Thread.sleep(1000);
            lcd.disable();   // disable the display, () → void
                             // blanks the panel, RAM is kept
            Thread.sleep(1000);
            lcd.enable();   // enable the display, () → void
                            // shows the RAM contents again
            lcd.setBlink(PCF8566Full.BLINK_2_HZ);   // set blinking, (frequency 0–3, alternateBank=false) → void
                                                    // blinks the whole display at about 2 Hz
            Thread.sleep(2000);
            lcd.setBlink(PCF8566Full.BLINK_OFF);   // set blinking, (frequency 0–3, alternateBank=false) → void
                                                   // stops blinking
            lcd.setPowerSaving(true);   // set power-saving mode, (on) → void
                                        // LP = 1: lower current, needs the slower clock
            lcd.setPowerSaving(false);   // set power-saving mode, (on) → void
                                         // back to normal mode
            lcd.deviceSelect(0);   // select device, (subaddress 0–7) → void
                                   // subaddress counter for cascaded drivers
            lcd.setMode(1, PCF8566Full.BIAS_1_2);   // set drive mode, (backplanes 1–4, bias=BIAS_1_3) → void
                                                    // static drive, 1/2 bias; E and LP are kept
            System.out.println("columns per byte: " + lcd.columnsPerByte());   // columns per data byte, () → int
                                                                               // 8 in static mode
            lcd.setBank(1, 0);   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
                                 // write to bank 1 while bank 0 stays displayed
            lcd.setBank(0, 0);   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
                                 // write to and display bank 0
            lcd.setMode(4, PCF8566Full.BIAS_1_3);   // set drive mode, (backplanes 1–4, bias=BIAS_1_3) → void
                                                    // back to 1:4 multiplex, 1/3 bias
            lcd.clear();   // clear the display RAM, () → void
                           // zero bytes over all 24 columns
        }
    }
}
