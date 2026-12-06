///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sgp40Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sgp40Full(connection)                                                          // Create SGP40 driver, (connection) → Sgp40Full
        // The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
        sensor.init()                                                                               // Read serial number, () → Unit
        // No measurement is started; the hotplate starts with the first read.

        println("serial %012x".format(sensor.serialNumber()))                                       // Serial number, () → Long (48 bit)
        // Command 0x3682, three CRC-checked words.
        println("self-test passed: ${sensor.selfTest()}")                                          // Self-test, () → Boolean
        // Command 0x280E, 320 ms; true if the result byte is 0xD4.
        println(sensor.read())                                                                      // Measure VOC signal, () → Sgp40Measurement {vocRaw, vocIndex}
        // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
        println(sensor.readRaw())                                                                   // Raw signal, () → Int ticks
        // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
        println(sensor.readRaw(45.0, 22.5))                                                         // Raw signal with live compensation, (humidityRh, temperatureC) → Int ticks
        // Humidity and temperature are converted to ticks with CRC.
        println(sensor.readVocIndex())                                                              // VOC Index, () → Int
        // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
        println(sensor.readVocIndex(45.0, 22.5))                                                    // VOC Index with live compensation, (humidityRh, temperatureC) → Int
        sensor.setCompensation(45.0, 22.5)                                                          // Store compensation, (humidityRh, temperatureC) → Unit
        // Used by later read / readRaw / readVocIndex calls.
        sensor.clearCompensation()                                                                  // Default compensation, () → Unit
        sensor.resetAlgorithm()                                                                     // Reset the algorithm, () → Unit
        // Drops the learned baseline; the 45 s blackout restarts.
        sensor.heaterOff()                                                                          // Heater off, () → Unit
        // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
        println("serial word 0: 0x%04x".format(sensor.readWord(0x3682)))                            // Raw read, (command) → Int
        // Writes the command, waits 30 ms, reads one CRC-checked word.
        sensor.writeCommand(0x260F, byteArrayOf(0x80.toByte(), 0x00, 0x66, 0x66))                   // Raw write, (command, data) → Unit
        // The driver appends a CRC to every parameter word.
        // sensor.softReset(generalCall)                                                            // General-call soft reset, (generalCall) → Unit
        // generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
    }
}
