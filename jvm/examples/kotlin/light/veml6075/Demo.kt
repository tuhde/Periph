///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.light.Veml6075Full
import it.uhde.periph.chips.light.Veml6075Minimal

/**
 * UV-index monitor: prints the device ID and settings, reads UVA, UVB, the
 * compensation channels and the UV index every second for 20 s with a risk band,
 * steps through the integration times 50–800 ms, toggles the high-dynamic setting,
 * shows shutdown and wake-up, takes on-demand measurements in active-force mode,
 * prints the UVA/UVB irradiance in W/m² and overrides the UV-index coefficients.
 */

fun riskBand(uvIndex: Double): String = when {
    uvIndex < 3 -> "low"
    uvIndex < 6 -> "moderate"
    uvIndex < 8 -> "high"
    uvIndex < 11 -> "very high"
    else -> "extreme"
}

fun main() {
    val bus = System.getenv("I2C_BUS")?.toInt() ?: 1

    I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS).use { connection ->                        // open I²C bus, device address, (bus, address=0x10) → I2CConnection
        val sensor = Veml6075Full(connection)                                                      // construct driver, (connection) → Veml6075Full

        println("ID 0x%04X".format(sensor.deviceId()))                                             // Read the ID register, () → Int
        println("integration ${sensor.getIntegrationTime()} ms")                                   // Integration time, () → Int ms

        // --- UV-index monitor ---
        // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise with
        // the UV light, the compensation channels follow visible and infrared light
        // and are subtracted before the UV index is computed.
        repeat(20) {
            val r = sensor.read()                                                                  // Read UV, () → Reading
            val (comp1, comp2) = sensor.readComp()                                                 // Read compensation, () → Pair(uvcomp1, uvcomp2)
            println("UVA %5d  UVB %5d  comp %5d %5d  UV index %5.2f (%s)".format(
                r.uva, r.uvb, comp1, comp2, r.uvIndex, riskBand(r.uvIndex)))
            Thread.sleep(1000)
        }

        // --- Integration times ---
        // The counts scale with the integration time; the UV index stays the same
        // because the driver scales the responses with it.
        for (ms in intArrayOf(50, 100, 200, 400, 800)) {
            sensor.setIntegrationTime(ms)                                                          // Integration time, (milliseconds) → Unit
            Thread.sleep(ms * 6L / 5)
            val all = sensor.readAll()                                                             // Read all channels, () → Channels
            println("%3d ms: UVA %5d  UVB %5d  UV index %5.2f".format(
                ms, all.uva, all.uvb, sensor.readUvIndex()))                                       // Read UV index, () → Double
        }
        sensor.setIntegrationTime(100)

        // --- Dynamic setting ---
        // The high dynamic setting extends the range for bright sunlight.
        for (hd in listOf(true, false)) {
            sensor.setHighDynamic(hd)                                                              // Dynamic setting, (on) → Unit
            Thread.sleep(150)
            println("HD $hd: UVA %5d  UVB %5d".format(sensor.readUva(), sensor.readUvb()))         // Read raw UVA / UVB, () → Int counts
        }

        // --- Shutdown and wake-up ---
        // In shutdown the sensor draws 0.8 µA and keeps the last results.
        sensor.shutdown()                                                                          // Shut down, () → Unit
        println("shut down, last UVA ${sensor.readUva()}")
        Thread.sleep(1000)
        sensor.powerOn()                                                                           // Power on, () → Unit
        Thread.sleep(150)
        println("awake, UVA ${sensor.readUva()}")

        // --- Active force ---
        // In active-force mode the sensor measures only when triggered, which saves
        // power between readings.
        sensor.setActiveForce(true)                                                                // Active-force mode, (on) → Unit
        repeat(3) {
            println("triggered ${sensor.trigger()}")                                               // Trigger, () → Channels
            Thread.sleep(1000)
        }
        sensor.setActiveForce(false)                                                               // Active-force mode, (on) → Unit
        Thread.sleep(150)

        // --- Irradiance ---
        println("UVA %.4f W/m²  UVB %.4f W/m²".format(
            sensor.readUvaIrradiance(),                                                            // Read UVA irradiance, () → Double W/m²
            sensor.readUvbIrradiance()))                                                           // Read UVB irradiance, () → Double W/m²

        // --- Coefficients ---
        // A cover glass changes the coefficients; calibrate against a reference meter
        // and set your own.
        println("default UV index %.2f".format(sensor.readUvIndex()))
        sensor.setCompensationCoefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028)                     // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → Unit
        println("custom UV index %.2f".format(sensor.readUvIndex()))
    }
}
