///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.rtc.BQ32000Full
import it.uhde.periph.chips.rtc.BQ32000Minimal

fun main(args: Array<String>) {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, BQ32000Minimal.DEFAULT_ADDRESS).use { connection ->      // open I²C bus, fixed device address, (bus, address) → I2CConnection
        val rtc = BQ32000Full(connection)                                       // Create BQ32000 Full driver, (connection) → BQ32000Full
                                                                                // reads the clock registers once, no writes

        rtc.setDatetime(2026, 11, 28, 6, 14, 30, 0)                             // Set calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → void
                                                                                // one 7-byte write; STOP = 0, OF = 0, century off
        val dt = rtc.getDatetime()                                              // Read calendar clock, () → DateTime
                                                                                // decodes the seven BCD registers 0x00–0x06
        val failed = rtc.oscillatorFailed()                                     // Query oscillator-fail flag, () → boolean
                                                                                // true after the first power-up or a crystal dropout
        rtc.clearOscillatorFail()                                               // Clear oscillator-fail flag, () → void
                                                                                // read-modify-write of MINUTES bit 7
        rtc.stopOscillator()                                                    // Stop the oscillator, () → void
                                                                                // STOP = 1, the clock no longer advances
        rtc.startOscillator()                                                   // Start the oscillator, () → void
                                                                                // STOP = 0; 1 then 0 force-starts a fresh chip

        rtc.setCentury(true, 0)                                                 // Write century bits, (enable, century) → void
                                                                                // CENT toggles when the year rolls 99 → 00
        val century = rtc.getCentury()                                          // Read century bits, () → Century(enabled, century)

        rtc.setCalibration(12.2)                                                // Set calibration, (ppm −126.5…+63.5) → void
                                                                                // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
        val ppm = rtc.getCalibration()                                          // Read calibration, () → double ppm

        rtc.setCalibrationOutput(1)                                             // Output test signal on IRQ, (hz 512|1|null) → void
                                                                                // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
        rtc.setCalibrationOutput(null)                                          // Turn the test signal off, (null) → void
        rtc.setIrq(true)                                                        // Drive IRQ as a level, (level) → void
                                                                                // FT = 0, OUT = 1: open drain released (pull-up to VCC)

        rtc.enableTrickleCharge(false)                                          // Enable trickle charger, (fetBypass) → void
                                                                                // supercap only — never with a primary coin cell
        rtc.disableTrickleCharge()                                              // Disable trickle charger, () → void
                                                                                // TCHE = 0xA, TCH2 = 0, TCFE = 0

        val cfg1 = rtc.readRegister(0x07)                                       // Read raw register, (reg 0x00–0x09) → int
        rtc.writeRegister(0x07, cfg1)                                           // Write raw register, (reg 0x00–0x09, value) → void
                                                                                // reserved bits of 0x08/0x09 are preserved

        println("$dt oscillatorFailed=$failed")
        println("century $century calibration %.2f ppm CAL_CFG1=0x%02X".format(ppm, cfg1))
    }
}
