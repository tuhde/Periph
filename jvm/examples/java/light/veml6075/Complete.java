///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.7.0
//DEPS it.uhde:periph-java:1.7.0

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.light.Veml6075Full;
import it.uhde.periph.chips.light.Veml6075Minimal;

import java.util.Arrays;

/**
 * Complete example: exercise every method of Veml6075Full — UV index and raw
 * channels, compensation channels, irradiance, integration time, dynamic setting,
 * shutdown, active force, coefficients and device ID.
 */
public class Complete {
    public static void main(String[] args) throws Exception {
        int bus = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS", "1"));

        try (var connection = new I2CConnection(bus, Veml6075Minimal.DEFAULT_ADDRESS)) {           // open I²C bus, device address, (bus, address=0x10) → I2CConnection
            var sensor = new Veml6075Full(connection);                                 // construct driver, (connection) → Veml6075Full
            // checks ID 0x0026 (mask 0x0FFF), 100 ms, continuous, powered on

            System.out.printf("id 0x%04X%n", sensor.deviceId());                                   // Read the ID register, () → int
            // low byte 0x26 for the VEML6075
            System.out.println(sensor.read());                                                     // Read UV, () → Reading(uva, uvb, uvIndex)
            // raw counts and the compensated UV index
            System.out.println(sensor.readUva());                                                  // Read raw UVA, () → int counts
            // UVA_DATA, 0–65535
            System.out.println(sensor.readUvb());                                                  // Read raw UVB, () → int counts
            // UVB_DATA, 0–65535
            System.out.println(Arrays.toString(sensor.readComp()));                                // Read compensation, () → int[] {uvcomp1, uvcomp2}
            // visible and infrared response
            System.out.println(sensor.readAll());                                                   // Read all channels, () → Channels(uva, uvb, uvcomp1, uvcomp2)
            // the four raw counts
            System.out.println(sensor.readUvIndex());                                              // Read UV index, () → double
            // visible/IR contribution subtracted
            System.out.println(sensor.readUvaIrradiance());                                        // Read UVA irradiance, () → double W/m²
            // 0.93 counts per µW/cm² at 50 ms, uncompensated
            System.out.println(sensor.readUvbIrradiance());                                        // Read UVB irradiance, () → double W/m²
            // 2.1 counts per µW/cm² at 50 ms, uncompensated

            sensor.setIntegrationTime(200);                                                        // Integration time, (milliseconds 50/100/200/400/800) → void
            // longer = more counts per µW/cm²; IllegalArgumentException for other values
            System.out.println(sensor.getIntegrationTime());                                       // Integration time, () → int ms
            // read back from UV_CONF
            sensor.setHighDynamic(true);                                                           // Dynamic setting, (on) → void
            // HD = 1 extends the range
            sensor.setHighDynamic(false);                                                          // Dynamic setting, (on) → void
            // back to the normal dynamic setting
            Thread.sleep(250);

            sensor.shutdown();                                                                     // Shut down, () → void
            // SD = 1, 0.8 µA, last results kept
            sensor.powerOn();                                                                      // Power on, () → void
            // SD = 0; wait one integration time
            Thread.sleep(250);

            sensor.setActiveForce(true);                                                           // Active-force mode, (on) → void
            // measure only on trigger
            System.out.println(sensor.trigger());                                                  // Trigger, () → Channels
            // one measurement, waits one integration time
            sensor.setActiveForce(false);                                                          // Active-force mode, (on) → void
            // back to continuous measurement

            sensor.setCompensationCoefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591);
            // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
            // defaults for the open-air sensor at 100 ms
        }
    }
}
