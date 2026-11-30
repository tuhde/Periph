///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-kotlin:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gas.Scd41Full

fun classify(co2: Double): String = when {
    co2 < 1000 -> "good"
    co2 <= 1500 -> "moderate"
    else -> "poor"
}

fun main() {
    val bus  = System.getenv().getOrDefault("I2C_BUS", "1").toInt()
    val addr = System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", "").toInt(16)

    I2CConnection(bus, addr).use { connection ->
        val sensor = Scd41Full(connection)                                                          // Create SCD41 driver, (connection) → Scd41Full
        sensor.init()                                                                               // Stop, read serial, start periodic, () → Unit

        /* --- Identity and settings ---
         * Settings live in RAM until persistSettings(); after power-up they are the
         * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
        System.out.println("serial " + java.lang.Long.toHexString(sensor.serialNumber()))           // Serial number, () → Long
        System.out.printf("offset %.2f K, altitude %d m, ASC %s%n", sensor.getTemperatureOffset(),  // Temperature offset, () → Double K
                sensor.getAltitude(), sensor.getAutoCalibration())                                  // Altitude, () → Int m / ASC, () → Boolean

        /* --- Room air-quality monitor ---
         * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
         * 1500 ppm it should be ventilated. A sample arrives every 5 s. */
        val end = System.currentTimeMillis() + 30000
        while (System.currentTimeMillis() < end) {
            val r = sensor.read()                                                                   // Next sample, () → Scd41Measurement {co2Ppm, temperatureC, humidityRh}
            System.out.printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH%n", r.co2Ppm, classify(r.co2Ppm),
                    r.temperatureC, r.humidityRh)
        }

        /* --- Self-heating compensation ---
         * The offset is subtracted from the temperature and the humidity is
         * recomputed; CO2 is not affected. Every setting change costs one sample
         * because the sensor has to be stopped (500 ms) and restarted. */
        val before = sensor.read()                                                                  // Next sample, () → Scd41Measurement
        val oldOffset = sensor.getTemperatureOffset()                                               // Temperature offset, () → Double K
        sensor.setTemperatureOffset(oldOffset + 4.0)                                                // Temperature offset, (kelvin) → Unit
        val t = sensor.readTemperature()                                                            // Temperature of a fresh sample, () → Double °C
        val rh = sensor.readHumidity()                                                              // Humidity of a fresh sample, () → Double %RH
        System.out.printf("offset +4 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH%n",
                before.temperatureC, t, before.humidityRh, rh)
        sensor.setTemperatureOffset(oldOffset)                                                      // Temperature offset, (kelvin) → Unit

        /* --- Altitude and pressure compensation ---
         * CO2 absorption depends on the air density. Give the altitude once (idle
         * only), or feed the current ambient pressure in pascals at any time. */
        val oldAltitude = sensor.getAltitude()                                                      // Altitude, () → Int m
        sensor.setAltitude(500)                                                                     // Altitude, (metres) → Unit
        System.out.printf("altitude 500 m: CO2 %.0f ppm%n", sensor.readCo2())                       // CO₂ of a fresh sample, () → Double ppm
        sensor.setAmbientPressure(95000)                                                            // Ambient pressure, (pressurePa) → Unit
        System.out.printf("pressure 95000 Pa: CO2 %.0f ppm%n", sensor.readCo2())                    // CO₂ of a fresh sample, () → Double ppm
        sensor.setAltitude(oldAltitude)                                                             // Altitude, (metres) → Unit

        /* --- Data-ready --- */
        System.out.println("data ready: " + sensor.dataReady())                                     // New sample available, () → Boolean
        while (!sensor.dataReady()) Thread.sleep(100)                                               // New sample available, () → Boolean
        System.out.println("sample: " + sensor.readMeasurement())                                   // Sample without waiting, () → Scd41Measurement

        /* --- Low-power periodic mode ---
         * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
        sensor.stopPeriodic()                                                                       // Stop measuring, () → Unit
        sensor.startLowPowerPeriodic()                                                              // Low-power periodic mode, () → Unit
        System.out.println("low power: " + sensor.read())                                           // Next sample, () → Scd41Measurement
        sensor.startPeriodic()                                                                      // Standard periodic mode, () → Unit

        /* --- Single-shot mode ---
         * The SCD41 can also measure on demand: the sensor idles between shots,
         * which is how battery devices reach 0.45 mA average with one shot every
         * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
         * 50 ms. The first two readings after power-up are discarded. */
        val periodic = sensor.read()                                                                // Next sample, () → Scd41Measurement
        sensor.stopPeriodic()                                                                       // Stop measuring, () → Unit
        repeat(2) { sensor.measureSingleShot() }                                                    // Single-shot measurement, () → Scd41Measurement
        System.out.println("single shot: " + sensor.measureSingleShot())                            // Single-shot measurement, () → Scd41Measurement
        System.out.println("periodic:    " + periodic)
        System.out.println("RHT-only shot: " + sensor.measureSingleShotRhtOnly())                   // Single-shot T/RH only, () → Scd41RhtMeasurement
        sensor.startPeriodic()                                                                      // Standard periodic mode, () → Unit

        /* --- Automatic self-calibration ---
         * ASC learns the 400 ppm baseline from the lowest readings of the past
         * week; in rooms that never see fresh air, disable it and use FRC. */
        val asc = sensor.getAutoCalibration()                                                       // ASC, () → Boolean
        sensor.setAutoCalibration(false)                                                            // ASC, (enabled) → Unit
        System.out.println("ASC off: " + !sensor.getAutoCalibration())                              // ASC, () → Boolean
        sensor.setAutoCalibration(asc)                                                              // ASC, (enabled) → Unit

        /* --- Persisting settings ---
         * Settings are lost at power-off unless stored; the EEPROM endures at least
         * 2000 writes, so this is skipped by default. */
        val persist = false
        if (persist) sensor.persistSettings()                                                       // Store settings in the EEPROM, () → Unit
        System.out.println("persistSettings skipped")

        /* --- Forced recalibration ---
         * FRC sets the current reading to a known reference concentration. Only do
         * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
        val referenceGas = false
        if (referenceGas) System.out.println("FRC correction " + sensor.forceRecalibration(420) + " ppm")// Forced recalibration, (ppm) → Int ppm
        System.out.println("forced recalibration skipped")
        val factoryReset = false
        if (factoryReset) sensor.factoryReset()                                                     // Factory reset, () → Unit

        /* --- Self test, raw access and reinit --- */
        System.out.println("self test ok: " + sensor.selfTest())                                    // Self test (10 s), () → Boolean
        System.out.println("raw data-ready word: 0x" + Integer.toHexString(sensor.readWord(0xE4B8)))// Raw read, (command) → Int
        sensor.writeWord(0xE000, 1013)                                                              // Raw write, (command, value) → Unit
        sensor.reinit()                                                                             // Reload settings from the EEPROM, () → Unit
        System.out.println("after reinit: " + sensor.read())                                        // Next sample, () → Scd41Measurement
    }
}
