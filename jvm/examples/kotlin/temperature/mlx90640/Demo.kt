///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

/*
 * Demo for the MLX90640 — thermal camera.
 *
 * Sets 4 Hz per subpage and prints a complete frame once per second for 20 s
 * as an ASCII image (eight temperature bands) with the minimum, maximum,
 * hotspot position and ambient temperature. Reports the failed pixels, shows
 * the effect of emissivity 0.95, reads the centre pixel, switches to 16-bit
 * resolution and to subpage 0 only, then restores the defaults. Programming a
 * new I²C address is documented but skipped (it writes the EEPROM).
 */

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90640Full

const val BANDS = " .:-=+*#"

fun show(frame: DoubleArray) {
    var lo = Double.MAX_VALUE
    var hi = -Double.MAX_VALUE
    var hot = 0
    frame.forEachIndexed { i, t ->
        if (t.isNaN()) return@forEachIndexed
        lo = minOf(lo, t)
        if (t > hi) { hi = t; hot = i }
    }
    val span = if (hi > lo) hi - lo else 1.0
    for (r in 0 until 24) {
        println((0 until 32).joinToString("") { c ->
            val t = frame[r * 32 + c]
            if (t.isNaN()) "?" else BANDS[minOf(7, ((t - lo) / span * 8).toInt())].toString()
        })
    }
    System.out.printf("min %.1f °C  max %.1f °C  hotspot row %d column %d%n", lo, hi, hot / 32, hot % 32)
}

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]".toRegex(), "").toInt(16)

    I2CConnection(bus, addr, null, null, 2).use { connection ->                                     // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
        val sensor = Mlx90640Full(connection)                                                       // Create MLX90640 Full driver, (connection) → Mlx90640Full
        sensor.init()                                                                               // Read the EEPROM calibration, () → Unit

        // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
        sensor.setRefreshRate(4.0)                                                                  // Set refresh rate, (hertz) → Unit
        println("refresh ${sensor.getRefreshRate()} Hz, ${sensor.getResolution()} bit")             // Read refresh rate, () → Double Hz; Read ADC resolution, () → Int bits
        println("failed/outlier pixels: ${sensor.badPixels()}")                                     // List bad pixels, () → List<Int>
        sensor.correctBadPixels(true)                                                               // Enable bad-pixel correction, (on) → Unit

        // --- Thermal camera: one frame per second for 20 s ---
        repeat(20) {
            val start = System.currentTimeMillis()
            show(sensor.readFrame())                                                                // Read frame, () → DoubleArray(768) °C
            System.out.printf("ambient %.1f °C%n", sensor.readAmbient())                            // Read ambient, () → Double °C
            Thread.sleep(maxOf(0L, 1000 - (System.currentTimeMillis() - start)))
        }

        // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
        val centre = sensor.readPixel(12, 16)                                                       // Read pixel, (row, column) → Double °C
        sensor.setEmissivity(0.95)                                                                  // Set emissivity, (epsilon) → Unit
        sensor.setReflectedTemperature(null)                                                        // Set reflected temperature, (celsius) → Unit (null = Ta − 8 °C)
        sensor.readFrame()                                                                          // Read frame, () → DoubleArray(768) °C
        System.out.printf("centre: ε=1.0 %.2f °C, ε=%.2f %.2f °C%n", centre,
            sensor.getEmissivity(), sensor.readPixel(12, 16))                                       // Read emissivity, () → Double; Read pixel, (row, column) → Double °C
        sensor.setEmissivity(1.0)                                                                   // Set emissivity, (epsilon) → Unit

        // --- 16-bit resolution and subpage 0 only ---
        sensor.setResolution(16)                                                                    // Set ADC resolution, (bits) → Unit
        sensor.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0)                                    // Set subpage mode, (mode) → Unit
        sensor.clearDataReady()                                                                     // Clear new_data, () → Unit
        while (!sensor.dataReady()) Thread.sleep(10)                                                // Read new_data, () → Boolean
        val sub = sensor.readSubpage()                                                              // Read subpage, () → Subpage(subpage, values)
        System.out.printf("subpage %d at 16 bit: centre %.1f °C%n", sub.subpage, sub.values[12 * 32 + 16])
        val raw = sensor.readRaw()                                                                  // Read raw RAM, () → IntArray(832)
        println("raw Ta_PTAT ${raw[800]} VDDpix ${raw[810]}")

        // --- Step mode trigger and raw register access ---
        sensor.stepMeasurement()                                                                    // Start step measurement, () → Unit
        System.out.printf("status 0x%04X%n", sensor.readRegister(0x8000))                           // Read register, (address) → Int

        // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
        sensor.setChessMode(true)                                                                   // Set reading pattern, (chess) → Unit
        sensor.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE)                                   // Set subpage mode, (mode) → Unit
        sensor.setResolution(18)                                                                    // Set ADC resolution, (bits) → Unit
        val control = sensor.readRegister(0x800D)                                                   // Read register, (address) → Int
        sensor.writeRegister(0x800D, (control and 0x0380.inv()) or (2 shl 7))                       // Write register, (address, value) → Unit
        println("restored ${sensor.getRefreshRate()} Hz")                                           // Read refresh rate, () → Double Hz

        // --- Skipped: writes the EEPROM (about 10 write cycles) ---
        // sensor.setI2cAddress(0x34, true)                                                         // Program I²C address, (address, allowEepromWrite) → Unit
    }
}
