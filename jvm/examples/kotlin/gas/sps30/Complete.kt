///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Sps30Full

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x69").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Sps30Full(connection)                                                          // Create SPS30 driver, (connection) → Sps30Full
        // The module has the fixed address 0x69; SEL must be tied to GND before power-up.
        sensor.init()                                                                               // Read article code, start measurement, () → Unit
        // Article code as presence check, then Start Measurement (0x0010); the fan starts.

        println(sensor.articleCode())                                                               // Article code, () → String
        // Pointer 0xD025, up to 32 ASCII characters, CRC-checked.
        println(sensor.serialNumber())                                                              // Serial number, () → String
        // Pointer 0xD033, up to 32 ASCII characters.
        println(sensor.dataReady())                                                                 // Data-ready flag, () → Boolean
        // Pointer 0x0202; set once per second in measurement mode.
        println(sensor.read())                                                                      // Mass concentrations, () → Sps30Mass {pm1_0, pm2_5, pm4_0, pm10} µg/m³
        // Polls the data-ready flag every 100 ms (up to 4 s), then reads 0x0300.
        println(sensor.readAll())                                                                   // All ten values, () → Sps30Measurement {mass, number, typicalSizeUm}
        // Mass (µg/m³) and number (1/cm³) concentrations and the typical particle size (µm).
        println(sensor.readNumberConcentration())                                                   // Number concentrations, () → Sps30NumberConcentration 1/cm³
        // Cumulative bins from 0.3 µm up to 0.5, 1.0, 2.5, 4.0 and 10 µm.
        println(sensor.getCleaningInterval())                                                       // Auto-cleaning interval, () → Long s
        // Pointer 0x8004; default 604800 s (7 days), 0 = disabled.
        sensor.setCleaningInterval(604800)                                                          // Set auto-cleaning interval, (seconds) → Unit
        // Stored permanently in non-volatile memory; call rarely.
        sensor.startFanCleaning()                                                                   // Manual fan cleaning, () → Unit
        // Pointer 0x5607, measurement mode only; blocks for the 10 s cleaning.
        println(java.util.HexFormat.of().formatHex(sensor.readWord(0x0202)))                        // Raw read, (pointer) → ByteArray(2)
        // Sets the pointer and reads one CRC-checked word.
        sensor.writeCommand(0x0104)                                                                 // Raw write, (pointer, data...) → Unit
        // Pointer plus data words; the driver appends a CRC to every word (here: Stop Measurement).
        sensor.start()                                                                              // Start measurement, () → Unit
        // Pointer 0x0010 with argument 0x03 0x00; the fan starts.
        sensor.stop()                                                                               // Stop measurement, () → Unit
        // Pointer 0x0104; back to Idle mode (fan off, < 8 mA).
        sensor.reset()                                                                              // Software reset, () → Unit
        // Pointer 0xD304, waits 100 ms; the module comes back in Idle mode.
    }
}
