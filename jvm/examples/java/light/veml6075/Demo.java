///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6075Full;
import it.uhde.periph.chips.light.Veml6075Minimal;

/**
 * UV-index monitor: prints the device ID and settings, reads UVA, UVB, the
 * compensation channels and the UV index every second for 20 s with a risk band,
 * steps through the integration times 50–800 ms, toggles the high-dynamic setting,
 * shows shutdown and wake-up, takes on-demand measurements in active-force mode,
 * prints the UVA/UVB irradiance in W/m² and overrides the UV-index coefficients.
 */
public class Demo {
    static String riskBand(double uvIndex) {
        if (uvIndex < 3) return "low";
        if (uvIndex < 6) return "moderate";
        if (uvIndex < 8) return "high";
        if (uvIndex < 11) return "very high";
        return "extreme";
    }

    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
            var sensor = new Veml6075Full(connection);                                 // construct driver, (connection) → Veml6075Full
            System.out.printf("ID 0x%04X%n", sensor.deviceId());                                   // Read the ID register, () → int
            System.out.printf("integration %d ms%n", sensor.getIntegrationTime());                 // Integration time, () → int ms

            // --- UV-index monitor ---
            // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise with the
            // UV light, the compensation channels follow visible and infrared light and are
            // subtracted before the UV index is computed.
            for (int i = 0; i < 20; i++) {
                var r = sensor.read();                                                             // Read UV, () → Reading
                int[] comp = sensor.readComp();                                                    // Read compensation, () → int[] {uvcomp1, uvcomp2}
                System.out.printf("UVA %5d  UVB %5d  comp %5d %5d  UV index %5.2f (%s)%n",
                        r.uva(), r.uvb(), comp[0], comp[1], r.uvIndex(), riskBand(r.uvIndex()));
                Thread.sleep(1000);
            }

            // --- Integration times ---
            // The counts scale with the integration time; the UV index stays the same
            // because the driver scales the responses with it.
            for (int ms : new int[]{50, 100, 200, 400, 800}) {
                sensor.setIntegrationTime(ms);                                                     // Integration time, (milliseconds) → void
                Thread.sleep(ms * 6 / 5);
                var all = sensor.readAll();                                                        // Read all channels, () → Channels
                System.out.printf("%3d ms: UVA %5d  UVB %5d  UV index %5.2f%n",
                        ms, all.uva(), all.uvb(), sensor.readUvIndex());                           // Read UV index, () → double
            }
            sensor.setIntegrationTime(100);

            // --- Dynamic setting ---
            // The high dynamic setting extends the range for bright sunlight.
            for (boolean hd : new boolean[]{true, false}) {
                sensor.setHighDynamic(hd);                                                         // Dynamic setting, (on) → void
                Thread.sleep(150);
                System.out.printf("HD %b: UVA %5d  UVB %5d%n", hd,
                        sensor.readUva(), sensor.readUvb());                                       // Read raw UVA / UVB, () → int counts
            }

            // --- Shutdown and wake-up ---
            // In shutdown the sensor draws 0.8 µA and keeps the last results.
            sensor.shutdown();                                                                     // Shut down, () → void
            System.out.println("shut down, last UVA " + sensor.readUva());
            Thread.sleep(1000);
            sensor.powerOn();                                                                      // Power on, () → void
            Thread.sleep(150);
            System.out.println("awake, UVA " + sensor.readUva());

            // --- Active force ---
            // In active-force mode the sensor measures only when triggered, which saves
            // power between readings.
            sensor.setActiveForce(true);                                                           // Active-force mode, (on) → void
            for (int i = 0; i < 3; i++) {
                System.out.println("triggered " + sensor.trigger());                               // Trigger, () → Channels
                Thread.sleep(1000);
            }
            sensor.setActiveForce(false);                                                          // Active-force mode, (on) → void
            Thread.sleep(150);

            // --- Irradiance ---
            System.out.printf("UVA %.4f W/m²  UVB %.4f W/m²%n",
                    sensor.readUvaIrradiance(),                                                    // Read UVA irradiance, () → double W/m²
                    sensor.readUvbIrradiance());                                                   // Read UVB irradiance, () → double W/m²

            // --- Coefficients ---
            // A cover glass changes the coefficients; calibrate against a reference meter
            // and set your own.
            System.out.printf("default UV index %.2f%n", sensor.readUvIndex());
            sensor.setCompensationCoefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028);                // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
            System.out.printf("custom UV index %.2f%n", sensor.readUvIndex());
        }
    }
}
