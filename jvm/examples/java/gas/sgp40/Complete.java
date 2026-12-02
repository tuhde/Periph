///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-java:1.6.1

import it.uhde.periph.connection.I2CConnection;
import it.uhde.periph.chips.gas.Sgp40Full;

public class Complete {

    public static void main(String[] args) throws Exception {
        int bus  = Integer.parseInt(System.getenv().getOrDefault("I2C_BUS",  "1"));
        int addr = Integer.parseInt(
                System.getenv().getOrDefault("I2C_ADDR", "0x59").replaceFirst("^0[xX]", ""), 16);

        try (var connection = new I2CConnection(bus, addr)) {
            var sensor = new Sgp40Full(connection);                                                 // Create SGP40 driver, (connection) → Sgp40Full
            // The sensor has the fixed address 0x59 (no ID register; the serial number is the presence check).
            sensor.init();                                                                          // Read serial number, () → void
            // No measurement is started; the hotplate starts with the first read.

            System.out.printf("serial %012x%n", sensor.serialNumber());                             // Serial number, () → long (48 bit)
            // Command 0x3682, three CRC-checked words.
            System.out.println("self-test passed: " + sensor.selfTest());                          // Self-test, () → boolean
            // Command 0x280E, 320 ms; true if the result byte is 0xD4.
            System.out.println(sensor.read());                                                      // Measure VOC signal, () → Measurement {vocRaw, vocIndex}
            // Command 0x260F with the stored compensation (default 50 %RH / 25 °C), waits 30 ms; call once per second.
            System.out.println(sensor.readRaw());                                                   // Raw signal, () → int ticks
            // One SRAW_VOC measurement; the Gas Index Algorithm is not advanced.
            System.out.println(sensor.readRaw(45.0, 22.5));                                         // Raw signal with live compensation, (humidityRh, temperatureC) → int ticks
            // Humidity and temperature are converted to ticks with CRC.
            System.out.println(sensor.readVocIndex());                                              // VOC Index, () → int
            // One raw measurement followed by the Gas Index Algorithm; 0 during the initial blackout.
            System.out.println(sensor.readVocIndex(45.0, 22.5));                                    // VOC Index with live compensation, (humidityRh, temperatureC) → int
            sensor.setCompensation(45.0, 22.5);                                                     // Store compensation, (humidityRh, temperatureC) → void
            // Used by later read / readRaw / readVocIndex calls.
            sensor.clearCompensation();                                                             // Default compensation, () → void
            sensor.resetAlgorithm();                                                                // Reset the algorithm, () → void
            // Drops the learned baseline; the 45 s blackout restarts.
            sensor.heaterOff();                                                                     // Heater off, () → void
            // Command 0x3615; the next measurement restarts the hotplate (allow warm-up).
            System.out.printf("serial word 0: 0x%04x%n", sensor.readWord(0x3682));                  // Raw read, (command) → int
            // Writes the command, waits 30 ms, reads one CRC-checked word.
            sensor.writeCommand(0x260F, new byte[] {(byte) 0x80, 0x00, 0x66, 0x66});                // Raw write, (command, data) → void
            // The driver appends a CRC to every parameter word.
            // sensor.softReset(generalCall);                                                       // General-call soft reset, (generalCall) → void
            // generalCall is a Connection bound to address 0x00; resets every general-call device on the bus.
        }
    }
}
