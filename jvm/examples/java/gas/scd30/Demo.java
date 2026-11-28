///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.0
//DEPS it.uhde:periph-java:1.6.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Scd30Full;

public class Demo {

    static String classify(double co2) {
        if (co2 < 1000) return "good";
        if (co2 <= 1500) return "moderate";
        return "poor";
    }

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x61").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Scd30Full(connection);                                                 // Create SCD30 driver, (connection) → Scd30Full
            sensor.init();                                                                          // Read firmware/interval, start measuring, () → void

            /* --- Identity and settings ---
             * All settings live in the module's non-volatile memory; the driver does not
             * rewrite them on start-up, so this shows what earlier sessions left behind. */
            int[] fw = sensor.firmwareVersion();                                                    // Firmware version, () → int[] {major, minor}
            System.out.printf("firmware %d.%d, interval %d s, ASC %b, FRC %d ppm, offset %.2f K, altitude %d m%n",
                    fw[0], fw[1], sensor.getInterval(), sensor.getAutoCalibration(),                // Measurement interval, () → int s / ASC, () → boolean
                    sensor.getForcedCalibration(), sensor.getTemperatureOffset(),                   // FRC reference, () → int ppm / Temperature offset, () → double K
                    sensor.getAltitude());                                                          // Altitude compensation, () → int m

            /* --- Room air-quality monitor ---
             * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
             * 1500 ppm it should be ventilated. A sample arrives every 2 s. */
            long end = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < end) {
                var r = sensor.read();                                                              // Next sample, () → Measurement
                System.out.printf("CO2 %4.0f ppm (%s)  %.2f C  %.1f %%RH%n",
                        r.co2Ppm(), classify(r.co2Ppm()), r.temperatureC(), r.humidityRh());
            }

            /* --- Self-heating compensation ---
             * The module warms itself by a few kelvin. The offset is subtracted from the
             * temperature, and the humidity is recomputed for the corrected temperature. */
            var before = sensor.read();                                                             // Next sample, () → Measurement
            double oldOffset = sensor.getTemperatureOffset();                                       // Temperature offset, () → double K
            sensor.setTemperatureOffset(oldOffset + 2.0);                                           // Temperature offset, (kelvin) → void
            Thread.sleep(4000);
            double t = sensor.readTemperature();                                                    // Temperature of a fresh sample, () → double °C
            double h = sensor.readHumidity();                                                       // Humidity of a fresh sample, () → double %RH
            System.out.printf("offset +2 K: %.2f C -> %.2f C, %.1f %%RH -> %.1f %%RH%n",
                    before.temperatureC(), t, before.humidityRh(), h);
            sensor.setTemperatureOffset(oldOffset);                                                 // Temperature offset, (kelvin) → void

            /* --- Altitude and pressure compensation ---
             * CO₂ absorption depends on the air density. Give the altitude once, or the
             * current ambient pressure (in pascals) with every start. */
            int oldAltitude = sensor.getAltitude();                                                 // Altitude compensation, () → int m
            sensor.setAltitude(500);                                                                // Altitude compensation, (metres) → void
            System.out.printf("altitude 500 m: CO2 %.0f ppm%n", sensor.readCo2());                  // CO₂ of a fresh sample, () → double ppm
            sensor.start(95000);                                                                    // Start measuring, (pressurePa) → void
            System.out.printf("pressure 95000 Pa: CO2 %.0f ppm%n", sensor.readCo2());               // CO₂ of a fresh sample, () → double ppm
            sensor.start();                                                                         // Start measuring, () → void
            sensor.setAltitude(oldAltitude);                                                        // Altitude compensation, (metres) → void

            /* --- Automatic self-calibration ---
             * ASC learns the 400 ppm baseline from the lowest readings of the past days;
             * the sensor must see fresh air at least once a week. */
            boolean asc = sensor.getAutoCalibration();                                              // ASC, () → boolean
            sensor.setAutoCalibration(true);                                                        // ASC, (enabled) → void
            System.out.println("ASC on: " + sensor.getAutoCalibration());                           // ASC, () → boolean
            sensor.setAutoCalibration(asc);                                                         // ASC, (enabled) → void

            /* --- Data-ready, stop and start --- */
            System.out.println("data ready: " + sensor.dataReady());                                // New sample available, () → boolean
            sensor.stop();                                                                          // Stop measuring, () → void
            Thread.sleep(3000);
            System.out.println("stopped, data ready: " + sensor.dataReady());                       // New sample available, () → boolean
            sensor.start();                                                                         // Start measuring, () → void
            while (!sensor.dataReady()) Thread.sleep(100);                                          // New sample available, () → boolean
            System.out.println("restarted: " + sensor.readMeasurement());                           // Current sample without waiting, () → Measurement

            /* --- Slower interval ---
             * A longer interval saves power; read() waits up to the interval plus 1 s. */
            sensor.setInterval(5);                                                                  // Measurement interval, (seconds) → void
            System.out.printf("interval %d s: CO2 %.0f ppm%n", sensor.getInterval(), sensor.readCo2());  // Measurement interval, () → int s / CO₂, () → double ppm
            sensor.setInterval(2);                                                                  // Measurement interval, (seconds) → void

            /* --- Forced recalibration ---
             * FRC sets the current reading to a known reference concentration. Only do
             * this with the sensor in reference gas (or fresh outdoor air) for at least
             * 2 minutes; it is skipped here. */
            boolean referenceGas = false;
            if (referenceGas) sensor.setForcedCalibration(420);                                     // Forced recalibration, (ppm 400–2000) → void
            System.out.printf("FRC reference %d ppm (skipped)%n", sensor.getForcedCalibration());   // FRC reference, () → int ppm

            /* --- Raw commands and reset --- */
            int raw = sensor.readWord(0x4600);                                                      // Raw read, (command) → int
            System.out.println("raw interval word: " + raw);
            sensor.writeWord(0x4600, raw);                                                          // Raw write, (command, value) → void
            sensor.softReset();                                                                     // Soft reset, () → void
            System.out.println("after reset: " + sensor.read());                                    // Next sample, () → Measurement
        }
    }
}
