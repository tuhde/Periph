///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.BU9796Full
import it.uhde.periph.chips.display.BU9796Minimal

// Complete example: exercise every method of BU9796Full — shadow-RAM
// segments, raw display data, contrast, duty, frame frequency, inversion,
// all-pixel mode, register read-back, software reset and display on/off.

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, BU9796Minimal.DEFAULT_ADDRESS).use { connection ->          // open I²C bus, (bus, address 0x3E) → I2CConnection
        val lcd = BU9796Full(connection)                                        // construct Full driver, (connection) → BU9796Full
                                                                                // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

        lcd.setSegment(3, 5, true)                                              // Set one segment, (seg 0–14, com 0–7, on) → Unit
                                                                                // updates the shadow RAM and writes that column
        println("pixel 3/5: ${lcd.getPixel(3, 5)}")                             // Read shadow pixel, (seg 0–14, com 0–7) → Boolean
                                                                                // no bus access
        lcd.writeRaw(0, byteArrayOf(0xFF.toByte(), 0x81.toByte(), 0x42))        // Write display data, (address 0–14, data) → Unit
                                                                                // bit n = COMn; also copied into the shadow RAM
        lcd.update()                                                            // Write whole shadow RAM, () → Unit
                                                                                // one transaction of 15 bytes
        lcd.clear()                                                             // Clear all segments, () → Unit
        lcd.setContrast(10)                                                     // Set EVR, (evr 0–31) → Unit
                                                                                // V0 = 0.75 × VLCD at EVR 10
        lcd.setDuty(true)                                                       // Set duty, (duty8) → Unit
                                                                                // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
        lcd.setFrameRate(71)                                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → Unit
                                                                                // DISCTL plus the MODESET 200 Hz-mode bit
        lcd.setInversion(true)                                                  // Set drive waveform, (line) → Unit
                                                                                // true = line inversion, false = frame inversion
        lcd.allPixels(BU9796Full.AllPixels.ON)                                  // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
        lcd.allPixels(BU9796Full.AllPixels.NORMAL)                              // All-pixel mode, (AllPixels NORMAL/ON/OFF) → Unit
                                                                                // back to showing the RAM
        println("REG1: 0x%02X".format(lcd.readRegister(1)))                     // Read register, (which 1–2) → Int
        println("REG2: 0x%02X".format(lcd.readRegister(2)))                     // Read register, (which 1–2) → Int
                                                                                // REG2 bit 2 = display on
        lcd.softwareReset()                                                     // Software reset, () → Unit
                                                                                // display off, defaults restored, RAM kept
        lcd.update()                                                            // Write whole shadow RAM, () → Unit
        lcd.displayOn()                                                         // Display on, () → Unit
                                                                                // waits two frames before returning
        lcd.displayOff()                                                        // Display off, () → Unit
        println("done")
    }
}
