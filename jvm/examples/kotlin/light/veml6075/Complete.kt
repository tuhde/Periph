///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6075Full
import it.uhde.periph.chips.light.Veml6075Minimal

/**
 * Complete example: exercise every method of Veml6075Full — UV index and raw
 * channels, compensation channels, irradiance, integration time, dynamic setting,
 * shutdown, active force, coefficients and device ID.
 */
fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml6075Full(connection)                                                      // construct driver, (connection) → Veml6075Full
        // checks ID 0x0026 (mask 0x0FFF), 100 ms, continuous, powered on

        println("id 0x%04X".format(sensor.deviceId()))                                             // Read the ID register, () → Int
        // low byte 0x26 for the VEML6075
        println(sensor.read())                                                                     // Read UV, () → Reading(uva, uvb, uvIndex)
        // raw counts and the compensated UV index
        println(sensor.readUva())                                                                  // Read raw UVA, () → Int counts
        // UVA_DATA, 0–65535
        println(sensor.readUvb())                                                                  // Read raw UVB, () → Int counts
        // UVB_DATA, 0–65535
        println(sensor.readComp())                                                                 // Read compensation, () → Pair(uvcomp1, uvcomp2)
        // visible and infrared response
        println(sensor.readAll())                                                                  // Read all channels, () → Channels(uva, uvb, uvcomp1, uvcomp2)
        // the four raw counts
        println(sensor.readUvIndex())                                                              // Read UV index, () → Double
        // visible/IR contribution subtracted
        println(sensor.readUvaIrradiance())                                                        // Read UVA irradiance, () → Double W/m²
        // 0.93 counts per µW/cm² at 50 ms, uncompensated
        println(sensor.readUvbIrradiance())                                                        // Read UVB irradiance, () → Double W/m²
        // 2.1 counts per µW/cm² at 50 ms, uncompensated

        sensor.setIntegrationTime(200)                                                             // Integration time, (milliseconds 50/100/200/400/800) → Unit
        // longer = more counts per µW/cm²; IllegalArgumentException for other values
        println(sensor.getIntegrationTime())                                                       // Integration time, () → Int ms
        // read back from UV_CONF
        sensor.setHighDynamic(true)                                                                // Dynamic setting, (on) → Unit
        // HD = 1 extends the range
        sensor.setHighDynamic(false)                                                               // Dynamic setting, (on) → Unit
        // back to the normal dynamic setting
        Thread.sleep(250)

        sensor.shutdown()                                                                          // Shut down, () → Unit
        // SD = 1, 0.8 µA, last results kept
        sensor.powerOn()                                                                           // Power on, () → Unit
        // SD = 0; wait one integration time
        Thread.sleep(250)

        sensor.setActiveForce(true)                                                                // Active-force mode, (on) → Unit
        // measure only on trigger
        println(sensor.trigger())                                                                  // Trigger, () → Channels
        // one measurement, waits one integration time
        sensor.setActiveForce(false)                                                               // Active-force mode, (on) → Unit
        // back to continuous measurement

        sensor.setCompensationCoefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591)
        // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → Unit
        // defaults for the open-air sensor at 100 ms
    }
}
