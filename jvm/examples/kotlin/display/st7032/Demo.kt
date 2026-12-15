///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.I2CCharLcdConnection
import it.uhde.periph.chips.display.St7032Full

fun main() {
    val bus  = System.getenv("I2C_BUS")?.toInt()  ?: 1
    val addr = System.getenv("I2C_ADDR")?.let { Integer.decode(it) } ?: 0x3E
    I2CConnection(bus, addr).use { connection ->   // open I²C bus, (bus, address=0x3E) → I2CConnection
        val link = I2CCharLcdConnection(connection)   // create I²C character LCD link, (connection) → I2CCharLcdConnection
        val lcd = St7032Full(link, 2, 16, St7032Full.SUPPLY_3V3, -1)   // construct driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=-1) → St7032Full

        // --- Load the bar-graph characters ---
        // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
        // can grow one pixel column at a time.
        for (index in 0 until 5) {
            val pattern = (0x1F shl (4 - index)) and 0x1F
            lcd.createChar(index, IntArray(8) { pattern })   // define user character, (index 0..7, rows[8]) → void
        }

        // --- Title ---
        lcd.printAt(0, 0, "Periph ST7032")   // write text, (col, row, text) → void

        // --- Progress bar, ten updates per second ---
        // 16 cells of 5 columns give 80 steps.
        for (step in 0..80) {
            lcd.setCursor(0, 1)   // move cursor, (col, row) → void
            for (i in 0 until step / 5) lcd.writeChar(4)   // write raw character code, (code) → void
            if (step % 5 != 0) lcd.writeChar(step % 5 - 1)   // write raw character code, (code) → void
            Thread.sleep(100)
        }

        // --- Contrast sweep ---
        for (c in 24..56) {
            lcd.setContrast(c)   // set contrast, (value 0..63) → void
            Thread.sleep(80)
        }
        lcd.setContrast(40)   // set contrast, (value 0..63) → void

        // --- Marquee: shift the whole display ---
        lcd.printAt(0, 1, "Shifted display ")   // write text, (col, row, text) → void
        for (i in 0 until 8) {
            lcd.shiftDisplay(true)   // shift display, (right) → void
            Thread.sleep(250)
        }
        lcd.returnHome()   // return home, () → void

        // --- Double-height message ---
        lcd.clear()   // clear display, () → void
        lcd.setDoubleHeight(true)   // double height, (on) → void
        lcd.printAt(0, 0, "Periph ST7032")   // write text, (col, row, text) → void
        Thread.sleep(3000)
        lcd.setDoubleHeight(false)   // double height, (on) → void
        lcd.clear()   // clear display, () → void
    }
}
