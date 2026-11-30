///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd41Full;

public class Demo {

    static String classify(double co2) {
        if (co2 < 1000) return "good";
        if (co2 <= 1500) return "moderate";
        return "poor";
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x62").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Scd41Full(connection);                                                 // Create SCD41 driver, (connection) → Scd41Full
            sensor.init();                                                                          // Stop, read serial, start periodic, () → void

            /* --- Identity and settings ---
             * Settings live in RAM until persistSettings(); after power-up they are the
             * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
            System.out.println("serial " + Long.toHexString(sensor.serialNumber()));                // Serial number, () → long
            System.out.printf("offset %.2f K, altitude %d m, ASC %s%n", sensor.getTemperatureOffset(),// Temperature offset, () → double K
                    sensor.getAltitude(), sensor.getAutoCalibration());                             // Altitude, () → int m / ASC, () → boolean

            /* --- Room air-quality monitor ---
             * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
             * 1500 ppm it should be ventilated. A sample arrives every 5 s. */
            long end = System.currentTimeMillis() + 30000;
            while (System.currentTimeMillis() < end) {
                var r = sensor.read();                                                              // Next sample, () → Measurement {co2Ppm, temperatureC, humidityRh}
                System.out.printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH%n", r.co2Ppm(), classify(r.co2Ppm()),
                        r.temperatureC(), r.humidityRh());
            }

            /* --- Self-heating compensation ---
             * The offset is subtracted from the temperature and the humidity is
             * recomputed; CO2 is not affected. Every setting change costs one sample
             * because the sensor has to be stopped (500 ms) and restarted. */
            var before = sensor.read();                                                             // Next sample, () → Measurement
            double oldOffset = sensor.getTemperatureOffset();                                       // Temperature offset, () → double K
            sensor.setTemperatureOffset(oldOffset + 4.0);                                           // Temperature offset, (kelvin) → void
            double t = sensor.readTemperature();                                                    // Temperature of a fresh sample, () → double °C
            double rh = sensor.readHumidity();                                                      // Humidity of a fresh sample, () → double %RH
            System.out.printf("offset +4 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH%n",
                    before.temperatureC(), t, before.humidityRh(), rh);
            sensor.setTemperatureOffset(oldOffset);                                                 // Temperature offset, (kelvin) → void

            /* --- Altitude and pressure compensation ---
             * CO2 absorption depends on the air density. Give the altitude once (idle
             * only), or feed the current ambient pressure in pascals at any time. */
            int oldAltitude = sensor.getAltitude();                                                 // Altitude, () → int m
            sensor.setAltitude(500);                                                                // Altitude, (metres) → void
            System.out.printf("altitude 500 m: CO2 %.0f ppm%n", sensor.readCo2());                  // CO₂ of a fresh sample, () → double ppm
            sensor.setAmbientPressure(95000);                                                       // Ambient pressure, (pressurePa) → void
            System.out.printf("pressure 95000 Pa: CO2 %.0f ppm%n", sensor.readCo2());               // CO₂ of a fresh sample, () → double ppm
            sensor.setAltitude(oldAltitude);                                                        // Altitude, (metres) → void

            /* --- Data-ready --- */
            System.out.println("data ready: " + sensor.dataReady());                                // New sample available, () → boolean
            while (!sensor.dataReady()) Thread.sleep(100);                                          // New sample available, () → boolean
            System.out.println("sample: " + sensor.readMeasurement());                              // Sample without waiting, () → Measurement

            /* --- Low-power periodic mode ---
             * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
            sensor.stopPeriodic();                                                                  // Stop measuring, () → void
            sensor.startLowPowerPeriodic();                                                         // Low-power periodic mode, () → void
            System.out.println("low power: " + sensor.read());                                      // Next sample, () → Measurement
            sensor.startPeriodic();                                                                 // Standard periodic mode, () → void

            /* --- Single-shot mode ---
             * The SCD41 can also measure on demand: the sensor idles between shots,
             * which is how battery devices reach 0.45 mA average with one shot every
             * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
             * 50 ms. The first two readings after power-up are discarded. */
            var periodic = sensor.read();                                                           // Next sample, () → Measurement
            sensor.stopPeriodic();                                                                  // Stop measuring, () → void
            for (int i = 0; i < 2; i++) sensor.measureSingleShot();                                 // Single-shot measurement, () → Measurement
            System.out.println("single shot: " + sensor.measureSingleShot());                       // Single-shot measurement, () → Measurement
            System.out.println("periodic:    " + periodic);
            System.out.println("RHT-only shot: " + sensor.measureSingleShotRhtOnly());              // Single-shot T/RH only, () → RhtMeasurement
            sensor.startPeriodic();                                                                 // Standard periodic mode, () → void

            /* --- Automatic self-calibration ---
             * ASC learns the 400 ppm baseline from the lowest readings of the past
             * week; in rooms that never see fresh air, disable it and use FRC. */
            boolean asc = sensor.getAutoCalibration();                                              // ASC, () → boolean
            sensor.setAutoCalibration(false);                                                       // ASC, (enabled) → void
            System.out.println("ASC off: " + !sensor.getAutoCalibration());                         // ASC, () → boolean
            sensor.setAutoCalibration(asc);                                                         // ASC, (enabled) → void

            /* --- Persisting settings ---
             * Settings are lost at power-off unless stored; the EEPROM endures at least
             * 2000 writes, so this is skipped by default. */
            boolean persist = false;
            if (persist) sensor.persistSettings();                                                  // Store settings in the EEPROM, () → void
            System.out.println("persistSettings skipped");

            /* --- Forced recalibration ---
             * FRC sets the current reading to a known reference concentration. Only do
             * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
            boolean referenceGas = false;
            if (referenceGas) System.out.println("FRC correction " + sensor.forceRecalibration(420) + " ppm");// Forced recalibration, (ppm) → int ppm
            System.out.println("forced recalibration skipped");
            boolean factoryReset = false;
            if (factoryReset) sensor.factoryReset();                                                // Factory reset, () → void

            /* --- Self test, raw access and reinit --- */
            System.out.println("self test ok: " + sensor.selfTest());                               // Self test (10 s), () → boolean
            System.out.println("raw data-ready word: 0x" + Integer.toHexString(sensor.readWord(0xE4B8)));// Raw read, (command) → int
            sensor.writeWord(0xE000, 1013);                                                         // Raw write, (command, value) → void
            sensor.reinit();                                                                        // Reload settings from the EEPROM, () → void
            System.out.println("after reinit: " + sensor.read());                                   // Next sample, () → Measurement
        }
    }
}
