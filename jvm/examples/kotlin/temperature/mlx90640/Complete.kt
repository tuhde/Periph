///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-kotlin:1.7.0

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90640Full

const val WRITE_EEPROM = false   // set true to program a new I²C address (limited EEPROM write cycles)

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]".toRegex(), "").toInt(16)

    I2CConnection(bus, addr, null, null, 2).use { connection ->                                     // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
        val sensor = Mlx90640Full(connection)                                                       // Create MLX90640 Full driver, (connection) → Mlx90640Full
        sensor.init()                                                                               // Read the EEPROM calibration, () → Unit
                                                                                                    // waits 80 ms + one refresh period, 832 EEPROM words
        val frame = sensor.readFrame()                                                              // Read frame, () → DoubleArray(768) °C
                                                                                                    // two subpages, NaN for failed pixels
        System.out.printf("pixel (0,0) %.1f °C%n", frame[0])
        System.out.printf("ambient %.2f °C%n", sensor.readAmbient())                                // Read ambient, () → Double °C
                                                                                                    // Ta from a new subpage
        val sub = sensor.readSubpage()                                                              // Read subpage, () → Subpage(subpage, values)
                                                                                                    // only that subpage's chess pixels are valid
        println("subpage ${sub.subpage}")
        System.out.printf("pixel (12,16) %.2f °C%n", sensor.readPixel(12, 16))                      // Read pixel, (row, column) → Double °C
                                                                                                    // from the latest frame
        val raw = sensor.readRaw()                                                                  // Read raw RAM, () → IntArray(832)
                                                                                                    // 0x0400–0x073F, signed
        println("raw VDDpix ${raw[810]} PTAT ${raw[800]}")
        println("data ready ${sensor.dataReady()}")                                                 // Read new_data, () → Boolean
                                                                                                    // status register bit 3
        sensor.clearDataReady()                                                                     // Clear new_data, () → Unit

        sensor.setRefreshRate(4.0)                                                                  // Set refresh rate, (hertz) → Unit
                                                                                                    // 0.5–64 Hz per subpage
        println("refresh rate ${sensor.getRefreshRate()} Hz")                                       // Read refresh rate, () → Double Hz
        sensor.setResolution(19)                                                                    // Set ADC resolution, (bits) → Unit
                                                                                                    // 16–19, corrected in the calculation
        println("resolution ${sensor.getResolution()} bit")                                         // Read ADC resolution, () → Int bits
        sensor.setResolution(18)                                                                    // Set ADC resolution, (bits) → Unit
        sensor.setChessMode(false)                                                                  // Set reading pattern, (chess) → Unit
                                                                                                    // interleaved: offset correction, lower accuracy
        sensor.setChessMode(true)                                                                   // Set reading pattern, (chess) → Unit
        sensor.setSubpageMode(Mlx90640Full.SubpageMode.SUBPAGE0)                                    // Set subpage mode, (mode) → Unit
                                                                                                    // ALTERNATE, SUBPAGE0, SUBPAGE1
        sensor.setSubpageMode(Mlx90640Full.SubpageMode.ALTERNATE)                                   // Set subpage mode, (mode) → Unit

        sensor.setEmissivity(0.95)                                                                  // Set emissivity, (epsilon) → Unit
                                                                                                    // 0.1–1.0, driver-side only
        println("emissivity ${sensor.getEmissivity()}")                                             // Read emissivity, () → Double
        sensor.setReflectedTemperature(20.0)                                                        // Set reflected temperature, (celsius) → Unit
                                                                                                    // null = Ta − 8 °C
        sensor.setReflectedTemperature(null)                                                        // Set reflected temperature, (celsius) → Unit
        sensor.setEmissivity(1.0)                                                                   // Set emissivity, (epsilon) → Unit

        println("bad pixels ${sensor.badPixels()}")                                                 // List bad pixels, () → List<Int>
                                                                                                    // frame indices: failed (0x0000) or outlier
        sensor.correctBadPixels(true)                                                               // Enable bad-pixel correction, (on) → Unit
                                                                                                    // mean of the valid neighbours in readFrame
        sensor.readFrame()                                                                          // Read frame, () → DoubleArray(768) °C
        sensor.correctBadPixels(false)                                                              // Enable bad-pixel correction, (on) → Unit

        sensor.stepMeasurement()                                                                    // Start step measurement, () → Unit
                                                                                                    // sets start_of_measurement in 0x8000

        val control = sensor.readRegister(0x800D)                                                   // Read register, (address) → Int
                                                                                                    // control register 1
        System.out.printf("control register 1 0x%04X%n", control)
        sensor.writeRegister(0x800D, control)                                                       // Write register, (address, value) → Unit
                                                                                                    // EEPROM region 0x2400–0x273F refused
        if (WRITE_EEPROM) {
            sensor.setI2cAddress(0x34, true)                                                        // Program I²C address, (address, allowEepromWrite) → Unit
                                                                                                    // erase + write 0x240F, active after power cycle
        }
    }
}
