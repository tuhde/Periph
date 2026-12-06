///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-kotlin:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Scd30Full

fun classify(co2: Double): String = when {
    co2 < 1000 -> "good"
    co2 <= 1500 -> "moderate"
    else -> "poor"
}

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Scd30Full(connection)                                                          // Create SCD30 driver, (connection) → Scd30Full
        sensor.init()                                                                               // Read firmware/interval, start measuring, () → Unit

        /* --- Identity and settings ---
         * All settings live in the module's non-volatile memory; the driver does not
         * rewrite them on start-up, so this shows what earlier sessions left behind. */
        val fw = sensor.firmwareVersion()                                                           // Firmware version, () → Pair(major, minor)
        System.out.printf("firmware %d.%d, interval %d s, ASC %b, FRC %d ppm, offset %.2f K, altitude %d m%n",
                fw.first, fw.second, sensor.getInterval(), sensor.getAutoCalibration(),             // Measurement interval, () → Int s / ASC, () → Boolean
                sensor.getForcedCalibration(), sensor.getTemperatureOffset(),                       // FRC reference, () → Int ppm / Temperature offset, () → Double K
                sensor.getAltitude())                                                               // Altitude compensation, () → Int m

        /* --- Room air-quality monitor ---
         * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
         * 1500 ppm it should be ventilated. A sample arrives every 2 s. */
        val end = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < end) {
            val r = sensor.read()                                                                   // Next sample, () → Scd30Measurement
            System.out.printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH%n",
                    r.co2Ppm, classify(r.co2Ppm), r.temperatureC, r.humidityRh)
        }

        /* --- Self-heating compensation ---
         * The module warms itself by a few kelvin. The offset is subtracted from the
         * temperature, and the humidity is recomputed for the corrected temperature. */
        val before = sensor.read()                                                                  // Next sample, () → Scd30Measurement
        val oldOffset = sensor.getTemperatureOffset()                                               // Temperature offset, () → Double K
        sensor.setTemperatureOffset(oldOffset + 2.0)                                                // Temperature offset, (kelvin) → Unit
        Thread.sleep(4000)
        val t = sensor.readTemperature()                                                            // Temperature of a fresh sample, () → Double °C
        val h = sensor.readHumidity()                                                               // Humidity of a fresh sample, () → Double %RH
        System.out.printf("offset +2 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH%n",
                before.temperatureC, t, before.humidityRh, h)
        sensor.setTemperatureOffset(oldOffset)                                                      // Temperature offset, (kelvin) → Unit

        /* --- Altitude and pressure compensation ---
         * CO₂ absorption depends on the air density. Give the altitude once, or the
         * current ambient pressure (in pascals) with every start. */
        val oldAltitude = sensor.getAltitude()                                                      // Altitude compensation, () → Int m
        sensor.setAltitude(500)                                                                     // Altitude compensation, (metres) → Unit
        System.out.printf("altitude 500 m: CO2 %.0f ppm%n", sensor.readCo2())                       // CO₂ of a fresh sample, () → Double ppm
        sensor.start(95000)                                                                         // Start measuring, (pressurePa) → Unit
        System.out.printf("pressure 95000 Pa: CO2 %.0f ppm%n", sensor.readCo2())                    // CO₂ of a fresh sample, () → Double ppm
        sensor.start()                                                                              // Start measuring, () → Unit
        sensor.setAltitude(oldAltitude)                                                             // Altitude compensation, (metres) → Unit

        /* --- Automatic self-calibration ---
         * ASC learns the 400 ppm baseline from the lowest readings of the past days;
         * the sensor must see fresh air at least once a week. */
        val asc = sensor.getAutoCalibration()                                                       // ASC, () → Boolean
        sensor.setAutoCalibration(true)                                                             // ASC, (enabled) → Unit
        System.out.println("ASC on: " + sensor.getAutoCalibration())                                // ASC, () → Boolean
        sensor.setAutoCalibration(asc)                                                              // ASC, (enabled) → Unit

        /* --- Data-ready, stop and start --- */
        System.out.println("data ready: " + sensor.dataReady())                                     // New sample available, () → Boolean
        sensor.stop()                                                                               // Stop measuring, () → Unit
        Thread.sleep(3000)
        System.out.println("stopped, data ready: " + sensor.dataReady())                            // New sample available, () → Boolean
        sensor.start()                                                                              // Start measuring, () → Unit
        while (!sensor.dataReady()) Thread.sleep(100)                                               // New sample available, () → Boolean
        System.out.println("restarted: " + sensor.readMeasurement())                                // Current sample without waiting, () → Scd30Measurement

        /* --- Slower interval ---
         * A longer interval saves power; read() waits up to the interval plus 1 s. */
        sensor.setInterval(5)                                                                       // Measurement interval, (seconds) → Unit
        System.out.printf("interval %d s: CO2 %.0f ppm%n", sensor.getInterval(), sensor.readCo2())  // Measurement interval, () → Int s / CO₂, () → Double ppm
        sensor.setInterval(2)                                                                       // Measurement interval, (seconds) → Unit

        /* --- Forced recalibration ---
         * FRC sets the current reading to a known reference concentration. Only do
         * this with the sensor in reference gas (or fresh outdoor air) for at least
         * 2 minutes; it is skipped here. */
        val referenceGas = false
        if (referenceGas) sensor.setForcedCalibration(420)                                          // Forced recalibration, (ppm 400–2000) → Unit
        System.out.printf("FRC reference %d ppm (skipped)%n", sensor.getForcedCalibration())        // FRC reference, () → Int ppm

        /* --- Raw commands and reset --- */
        val raw = sensor.readWord(0x4600)                                                           // Raw read, (command) → Int
        System.out.println("raw interval word: " + raw)
        sensor.writeWord(0x4600, raw)                                                               // Raw write, (command, value) → Unit
        sensor.softReset()                                                                          // Soft reset, () → Unit
        System.out.println("after reset: " + sensor.read())                                         // Next sample, () → Scd30Measurement
    }
}
