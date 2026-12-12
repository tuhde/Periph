///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.chips.temperature.MLX90614Full
import it.uhde.periph.chips.temperature.MLX90614Minimal

// Exercises every method in the MLX90614 public API; EEPROM settings are rewritten with their current values. GPIO 4 is wired to SDA through 1 kΩ for wake(). Run the I²C bus at 100 kHz or less.

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, MLX90614Minimal.DEFAULT_ADDRESS).use { connection ->                           // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
        SysfsOutputPin(4).use { wakePin ->                                                            // wake pin wired to SDA, (gpio) → SysfsOutputPin
            wakePin.set(true)
            val sensor = MLX90614Full(connection, MLX90614Minimal.DEFAULT_ADDRESS, wakePin)           // construct driver (no bus access), (connection, address=0x5A, wakePin=null) → MLX90614Full

            println("object %.2f °C".format(sensor.readObjectTemperature()))                          // Read object temperature, () → double °C
                                                                                                      // TOBJ1, 0.02 K per LSB, PEC verified
            println("ambient %.2f °C".format(sensor.readAmbientTemperature()))                        // Read ambient temperature, () → double °C
                                                                                                      // TA, die temperature
            try {
                println("object 2 %.2f °C".format(sensor.readObject2Temperature()))                   // Read object 2 temperature, () → double °C
                                                                                                      // dual-zone parts only, IOException otherwise
            } catch (e: java.io.IOException) {
                println("object 2: single-zone part")
            }
            println("raw IR1 ${sensor.readRawIr(1)}")                                                 // Read raw IR, (channel 1–2) → int
                                                                                                      // sign-magnitude decoded
            println("RAM 0x06 0x%04X".format(sensor.readRam(0x06)))                                   // Read RAM word, (address 0x00–0x1F) → int
                                                                                                      // here TA
            println("EEPROM 0x05 0x%04X".format(sensor.readEeprom(0x05)))                             // Read EEPROM word, (address 0x00–0x1F) → int
                                                                                                      // here CONFIG1

            val eps = sensor.getEmissivity()                                                          // Read emissivity, () → double
                                                                                                      // EEPROM 0x04 / 65535
            sensor.setEmissivity(eps)                                                                 // Write emissivity, (epsilon 0.1–1.0) → void
                                                                                                      // erase + write + verify, effective after power cycle
            val config = sensor.getConfig()                                                           // Read CONFIG1, () → int
            println("config 0x%04X".format(config))
            val firCode = (config shr 8) and 7
            sensor.setFilters(if (firCode >= 4) 128 shl (firCode - 4) else 1024, config and 7)        // Set filters, (fir 128–1024, iir 0–7) → void
                                                                                                      // CONFIG1 bits 10:8 and 2:0 only
            sensor.setGain((config shr 11) and 7)                                                     // Set gain, (code 0–7) → void
                                                                                                      // CONFIG1 bits 13:11 only
            val address = sensor.getAddress()                                                         // Read slave address, () → int
                                                                                                      // EEPROM 0x0E bits 6:0
            sensor.setAddress(address)                                                                // Write slave address, (address 0x01–0x7F) → void
                                                                                                      // effective after power cycle
            val (toMin, toMax) = sensor.getRange()                                                    // Read PWM range, () → {toMinC, toMaxC} °C
            println("range %.2f..%.2f °C".format(toMin, toMax))
            sensor.setRange(toMin, toMax)                                                             // Write PWM range, (toMinC, toMaxC) → void
                                                                                                      // TOMIN/TOMAX = 100 × (T + 273.15)
            sensor.writeEeprom(0x04, sensor.readEeprom(0x04))                                         // Write EEPROM word, (address, value) → void
                                                                                                      // refuses 0x0F, 0x19 and the ID cells

            println("flags 0x%04X".format(sensor.readFlags()))                                        // Read flags, () → int
                                                                                                      // EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
            println("ID 0x%016X".format(sensor.readId()))                                             // Read device ID, () → long
                                                                                                      // 64 bits from EEPROM 0x1C–0x1F

            sensor.sleep()                                                                            // Enter sleep, () → void
                                                                                                      // command 0xFF + PEC, about 2.5 µA
            Thread.sleep(1000)
            sensor.wake()                                                                             // Wake, () → void
                                                                                                      // SDA low 40 ms via wakePin, then 250 ms until valid
            println("object %.2f °C".format(sensor.readObjectTemperature()))                          // Read object temperature, () → double °C
        }
    }
}
