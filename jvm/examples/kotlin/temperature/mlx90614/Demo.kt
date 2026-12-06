///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.chips.temperature.MLX90614Full
import it.uhde.periph.chips.temperature.MLX90614Minimal

// Non-contact thermometer: prints the ID and flags, reads object and ambient temperature once per second for 30 s (aim at a hot cup, a hand and a wall), writes the emissivity 1.0 → 0.95 and back (effective after a power cycle), prints the filter configuration, then sleeps and wakes the chip. GPIO 4 is wired to SDA through 1 kΩ for wake().

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, MLX90614Minimal.DEFAULT_ADDRESS).use { connection ->                           // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
        SysfsOutputPin(4).use { wakePin ->                                                            // wake pin wired to SDA, (gpio) → SysfsOutputPin
            wakePin.set(true)
            val sensor = MLX90614Full(connection, MLX90614Minimal.DEFAULT_ADDRESS, wakePin)           // construct driver (no bus access), (connection, address=0x5A, wakePin=null) → MLX90614Full

            // --- Identify the sensor ---
            println("ID 0x%016X".format(sensor.readId()))                                             // Read device ID, () → long
            println("flags 0x%04X".format(sensor.readFlags()))                                        // Read flags, () → int
            println("address 0x%02X".format(sensor.getAddress()))                                     // Read slave address, () → int
            val (toMin, toMax) = sensor.getRange()                                                    // Read PWM range, () → {toMinC, toMaxC} °C
            println("range %.2f..%.2f °C".format(toMin, toMax))

            // --- Thermometer: aim at a hot cup, a hand and a wall ---
            repeat(30) {
                val obj = sensor.readObjectTemperature()                                              // Read object temperature, () → double °C
                val amb = sensor.readAmbientTemperature()                                             // Read ambient temperature, () → double °C
                val raw = sensor.readRawIr(1)                                                         // Read raw IR, (channel 1–2) → int
                println("obj %.2f °C / amb %.2f °C  raw IR1 %d".format(obj, amb, raw))
                Thread.sleep(1000)
            }
            try {
                println("object 2 %.2f °C".format(sensor.readObject2Temperature()))                   // Read object 2 temperature, () → double °C
            } catch (e: java.io.IOException) {
                println("single-zone part: no object 2")
            }
            println("TA word 0x%04X".format(sensor.readRam(0x06)))                                    // Read RAM word, (address 0x00–0x1F) → int

            // --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
            val original = sensor.getEmissivity()                                                     // Read emissivity, () → double
            println("emissivity %.3f".format(original))
            sensor.setEmissivity(0.95)                                                                // Write emissivity, (epsilon 0.1–1.0) → void
            println("emissivity now %.3f (EEPROM 0x%04X)".format(sensor.getEmissivity(), sensor.readEeprom(0x04)))// Read EEPROM word, (address 0x00–0x1F) → int
            sensor.setEmissivity(original)                                                            // Write emissivity, (epsilon 0.1–1.0) → void
            println("emissivity restored %.3f".format(sensor.getEmissivity()))

            // --- Filter configuration (rewritten with the current values) ---
            val config = sensor.getConfig()                                                           // Read CONFIG1, () → int
            val firCode = (config shr 8) and 7
            println("CONFIG1 0x%04X: IIR code %d, FIR code %d, gain code %d".format(config, config and 7, firCode, (config shr 11) and 7))
            sensor.setFilters(if (firCode >= 4) 128 shl (firCode - 4) else 1024, config and 7)        // Set filters, (fir 128–1024, iir 0–7) → void
            sensor.setGain((config shr 11) and 7)                                                     // Set gain, (code 0–7) → void

            // --- Sleep and wake ---
            sensor.sleep()                                                                            // Enter sleep, () → void
            println("sleeping ...")
            Thread.sleep(3000)
            sensor.wake()                                                                             // Wake, () → void
            println("awake: obj %.2f °C".format(sensor.readObjectTemperature()))                      // Read object temperature, () → double °C
        }
    }
}
