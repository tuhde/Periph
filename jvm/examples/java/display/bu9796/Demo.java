///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.display.BU9796Full;

// Segment tester: lights every segment one by one (all SEG × COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR
// 0–31, steps through the 80/71/64/50 Hz frame rates, toggles line/frame
// inversion, prints REG1 and REG2 after each change and finishes with the
// display off.
public class Demo {
    static BU9796Full lcd;

    static void showRegisters(String label) throws Exception {
        int reg1 = lcd.readRegister(1);                                                 // Read register, (which 1–2) → int
        int reg2 = lcd.readRegister(2);                                                 // Read register, (which 1–2) → int
        System.out.printf("%-16s REG1=0x%02X REG2=0x%02X%n", label, reg1, reg2);
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, BU9796Full.DEFAULT_ADDRESS)) {   // open I²C bus, (bus, address 0x3E) → I2CConnection
            lcd = new BU9796Full(connection);                                           // construct Full driver, (connection) → BU9796Full

            // --- Walk every segment ---
            // Each SEG × COM crossing is one bit of the 15-byte RAM; lighting them one
            // at a time shows which glass segment hangs on which driver pin.
            for (int seg = 0; seg < BU9796Full.SEGMENTS; seg++) {
                for (int com = 0; com < BU9796Full.COMMONS; com++) {
                    lcd.setSegment(seg, com, true);                                     // Set one segment, (seg 0–14, com 0–7, on) → void
                    Thread.sleep(100);
                    lcd.setSegment(seg, com, false);                                    // Clear one segment, (seg 0–14, com 0–7, on) → void
                }
            }
            showRegisters("after walk");

            // --- All pixels on / off ---
            // APCTL overrides the RAM without touching it.
            lcd.allPixels(BU9796Full.AllPixels.ON);                                     // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
            Thread.sleep(1000);
            lcd.allPixels(BU9796Full.AllPixels.OFF);                                    // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
            Thread.sleep(1000);
            lcd.allPixels(BU9796Full.AllPixels.ON);                                     // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
            showRegisters("all pixels on");

            // --- Contrast sweep ---
            // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 × VLCD.
            for (int evr = 0; evr < 32; evr++) {
                lcd.setContrast(evr);                                                   // Set EVR, (evr 0–31) → void
                Thread.sleep(100);
            }
            lcd.setContrast(0);                                                         // Set EVR, (evr 0–31) → void
            showRegisters("contrast 0");

            // --- Frame frequencies ---
            // Lower frame rates save power but may flicker.
            for (int hz : new int[] {80, 71, 64, 50}) {
                lcd.setFrameRate(hz);                                                   // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void
                Thread.sleep(1000);
                showRegisters(hz + " Hz");
            }
            lcd.setFrameRate(80);                                                       // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void

            // --- Inversion mode ---
            lcd.setInversion(true);                                                     // Set drive waveform, (line) → void
            showRegisters("line inversion");
            Thread.sleep(1000);
            lcd.setInversion(false);                                                    // Set drive waveform, (line) → void
            showRegisters("frame inversion");

            lcd.allPixels(BU9796Full.AllPixels.NORMAL);                                 // All-pixel mode, (AllPixels NORMAL/ON/OFF) → void
            lcd.displayOff();                                                           // Display off, () → void
            showRegisters("display off");
        }
    }
}
