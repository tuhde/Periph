///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.display.PCF8566Full

import java.time.LocalTime

// Demo: digital clock. HH.MM.SS on six 7-segment digits once per second, 1 Hz blinking after a
// simulated "set" press, alternate-bank blinking in static mode, then power-saving, disable and clear.
int bus  = System.getenv("I2C_BUS")  ? System.getenv("I2C_BUS").toInteger()  : 1
String addrStr = System.getenv("I2C_ADDR") ?: "0x3E"
int addr = Integer.decode(addrStr)

I2CConnection connection = new I2CConnection(bus, addr)   // open I²C bus, (bus, address=0x3E) → I2CConnection
try {
    def lcd = new PCF8566Full(connection)   // construct driver, (connection) → PCF8566Full

    // --- Clock: HH.MM.SS once per second ---
    // Six digits in 1:4 mode take one byte each (two RAM columns per digit), so one
    // writeRaw() from address 0 updates the whole time in one transaction.
    10.times { showTime(lcd); Thread.sleep(1000) }

    // --- "Set" pressed: blink at 1 Hz while the time is being set ---
    // The chip blinks by itself; the host keeps updating the RAM as before.
    lcd.setBlink(PCF8566Full.BLINK_1_HZ)   // set blinking, (frequency 0–3, alternateBank=false) → void
    5.times { showTime(lcd); Thread.sleep(1000) }
    lcd.setBlink(PCF8566Full.BLINK_OFF)   // set blinking, (frequency 0–3, alternateBank=false) → void

    // --- Alternate-bank blinking in static mode ---
    // In static mode only RAM bit 0 drives BP0, so bank 1 (bit 2) is free for a second
    // image; with alternate-bank blinking the chip swaps the two banks at the blink rate.
    // Each byte covers eight segment outputs.
    lcd.setMode(1, PCF8566Full.BIAS_1_2)   // set drive mode, (backplanes 1–4, bias=BIAS_1_3) → void
    println("columns per byte: " + lcd.columnsPerByte())   // columns per data byte, () → int
    lcd.setBank(0, 0)   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
    lcd.writeRaw(0, [0x55, 0x55, 0x55] as byte[])   // write raw display data, (address 0–23, data) → void
    lcd.setBank(1, 0)   // select RAM banks, (inputBank 0/1, outputBank 0/1) → void
    lcd.writeRaw(0, [(byte) 0xAA, (byte) 0xAA, (byte) 0xAA] as byte[])   // write raw display data, (address 0–23, data) → void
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
} finally {
    connection.close()
}

void showTime(PCF8566Full lcd) {
    def t = LocalTime.now()
    int[] parts = [t.hour, t.minute, t.second] as int[]
    byte[] data = new byte[6]
    for (int k = 0; k < 3; k++) {
        data[2 * k] = (byte) PCF8566Full.SEVEN_SEG[parts[k].intdiv(10)]
        data[2 * k + 1] = (byte) (PCF8566Full.SEVEN_SEG[parts[k] % 10] | (k < 2 ? PCF8566Full.SEG_DP : 0))  // decimal points as separators
    }
    lcd.writeRaw(0, data)   // write raw display data, (address 0–23, data) → void
    println(String.format("%02d.%02d.%02d", parts[0], parts[1], parts[2]))
}
