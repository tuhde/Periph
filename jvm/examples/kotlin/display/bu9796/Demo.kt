///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.BU9796Full
import it.uhde.periph.chips.display.BU9796Minimal

// Segment tester: lights every segment one by one (all SEG × COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR
// 0–31, steps through the 80/71/64/50 Hz frame rates, toggles line/frame
// inversion, prints REG1 and REG2 after each change and finishes with the
// display off.

fun showRegisters(lcd: BU9796Full, label: String) {
    val reg1 = lcd.readRegister(1)                                              // Read register, (which 1–2) → Int
    val reg2 = lcd.readRegister(2)                                              // Read register, (which 1–2) → Int
    println("%-16s REG1=0x%02X REG2=0x%02X".format(label, reg1, reg2))
}

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, BU9796Minimal.DEFAULT_ADDRESS).use { connection ->          // open I²C bus, (bus, address 0x3E) → I2CConnection
        val lcd = BU9796Full(connection)                                        // construct Full driver, (connection) → BU9796Full

        // --- Walk every segment ---
        // Each SEG × COM crossing is one bit of the 15-byte RAM; lighting them one
        // at a time shows which glass segment hangs on which driver pin.
        for (seg in 0 until BU9796Minimal.SEGMENTS) {
            for (com in 0 until BU9796Minimal.COMMONS) {
                lcd.setSegment(seg, com, true)                                  // Set one segment, (seg 0–14, com 0–7, on) → Unit
                Thread.sleep(100)
                lcd.setSegment(seg, com, false)                                 // Clear one segment, (seg 0–14, com 0–7, on) → Unit
            }
        }
        showRegisters(lcd, "after walk")

        // --- All pixels on / off ---
        // APCTL overrides the RAM without touching it.
        lcd.allPixels(BU9796Full.AllPixels.ON)                                  // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
        Thread.sleep(1000)
        lcd.allPixels(BU9796Full.AllPixels.OFF)                                 // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
        Thread.sleep(1000)
        lcd.allPixels(BU9796Full.AllPixels.ON)                                  // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
        showRegisters(lcd, "all pixels on")

        // --- Contrast sweep ---
        // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 × VLCD.
        for (evr in 0 until 32) {
            lcd.setContrast(evr)                                                // Set EVR, (evr 0–31) → Unit
            Thread.sleep(100)
        }
        lcd.setContrast(0)                                                      // Set EVR, (evr 0–31) → Unit
        showRegisters(lcd, "contrast 0")

        // --- Frame frequencies ---
        // Lower frame rates save power but may flicker.
        for (hz in intArrayOf(80, 71, 64, 50)) {
            lcd.setFrameRate(hz)                                                // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → Unit
            Thread.sleep(1000)
            showRegisters(lcd, "$hz Hz")
        }
        lcd.setFrameRate(80)                                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → Unit

        // --- Inversion mode ---
        lcd.setInversion(true)                                                  // Set drive waveform, (line) → Unit
        showRegisters(lcd, "line inversion")
        Thread.sleep(1000)
        lcd.setInversion(false)                                                 // Set drive waveform, (line) → Unit
        showRegisters(lcd, "frame inversion")

        lcd.allPixels(BU9796Full.AllPixels.NORMAL)                              // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
        lcd.displayOff()                                                        // Display off, () → Unit
        showRegisters(lcd, "display off")
    }
}
