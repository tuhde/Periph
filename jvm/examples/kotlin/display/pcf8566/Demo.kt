///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF8566Full
import it.uhde.periph.chips.display.PCF8566Minimal

import java.time.LocalTime

// Demo: digital clock. HH.MM.SS on six 7-segment digits once per second, 1 Hz blinking after a
// simulated "set" press, alternate-bank blinking in static mode, then power-saving, disable and clear.
fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3E
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3E) → I2CConnection
        val lcd = PCF8566Full(connection)   // construct driver, (connection) → PCF8566Full

        // --- Clock: HH.MM.SS once per second ---
        // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so one
        // writeRaw() from address 0 updates the whole time in one transaction.
        repeat(10) { showTime(lcd); Thread.sleep(1000) }

        // --- "Set" pressed: blink at 1 Hz while the time is being set ---
        // The chip blinks by itself; the host keeps updating the RAM as before.
        lcd.setBlink(PCF8566Full.BLINK_1_HZ)   // set blinking, (frequency 0–3, alternateBank=false) → void
        repeat(5) { showTime(lcd); Thread.sleep(1000) }
        lcd.setBlink(PCF8566Full.BLINK_OFF)   // set blinking, (frequency 0–3, alternateBank=false) → void

        // --- Alternate-bank blinking in static mode ---
        // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a second
        // image; with alternate-bank blinking the chip swaps the two banks at the blink rate.
        // Each byte covers eight segment outputs.
        lcd.setMode(1, PCF8566Full.BIAS_1_2)   // set drive mode, (backplanes 1–4, bias=BIAS_1_3) → void
        println("columns per byte: " + lcd.columnsPerByte())   // columns per data byte, () → int
        lcd.setBank(0, 0)   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
        lcd.writeRaw(0, byteArrayOf(0x55, 0x55, 0x55))   // write raw display data, (address 0–23, data) → void
        lcd.setBank(1, 0)   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
        lcd.writeRaw(0, byteArrayOf(0xAA.toByte(), 0xAA.toByte(), 0xAA.toByte()))   // write raw display data, (address 0–23, data) → void
        lcd.setBlink(PCF8566Full.BLINK_1_HZ, true)   // set blinking, (frequency 0–3, alternateBank=false) → void
        Thread.sleep(5000)

        // --- Shut down: power-saving, blank, clear ---
        // Power-saving needs the slower 21–48 kHz clock; then the display is blanked and the
        // RAM cleared, leaving the chip ready for the next start.
        lcd.setBlink(PCF8566Full.BLINK_OFF)   // set blinking, (frequency 0–3, alternateBank=false) → void
        lcd.setBank(0, 0)   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
        lcd.setPowerSaving(true)   // set power-saving mode, (on) → void
        lcd.disable()   // disable the display, () → void
        lcd.clear()   // clear the display RAM, () → void
    }
}

fun showTime(lcd: PCF8566Full) {
    val t = LocalTime.now()
    val parts = intArrayOf(t.hour, t.minute, t.second)
    val data = ByteArray(6)
    for (k in 0 until 3) {
        data[2 * k] = PCF8566Minimal.SEVEN_SEG[parts[k] / 10].toByte()
        data[2 * k + 1] = (PCF8566Minimal.SEVEN_SEG[parts[k] % 10] or (if (k < 2) PCF8566Minimal.SEG_DP else 0)).toByte()  // decimal points as separators
    }
    lcd.writeRaw(0, data)   // write raw display data, (address 0–23, data) → void
    println("%02d.%02d.%02d".format(parts[0], parts[1], parts[2]))
}
