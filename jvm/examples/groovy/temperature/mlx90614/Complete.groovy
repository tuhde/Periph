///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.chips.temperature.MLX90614Full

// Exercises every method in the MLX90614 public API; EEPROM settings are rewritten with their current values. GPIO 4 is wired to SDA through 1 kΩ for wake(). Run the I²C bus at 100 kHz or less.

def bus = System.getenv("I2C_BUS") ? Integer.parseInt(System.getenv("I2C_BUS")) : 1

def connection = new I2CConnection(bus, MLX90614Full.DEFAULT_ADDRESS)                                 // open I²C bus, device address, (bus, address=0x5A) → I2CConnection
def wakePin = new SysfsOutputPin(4)                                                                   // wake pin wired to SDA, (gpio) → SysfsOutputPin
try {
    wakePin.set(true)
    def sensor = new MLX90614Full(connection, MLX90614Full.DEFAULT_ADDRESS, wakePin)                  // construct driver (no bus access), (connection, address=0x5A, wakePin=null) → MLX90614Full

    printf("object %.2f °C%n", sensor.readObjectTemperature())                                        // Read object temperature, () → double °C
                                                                                                      // TOBJ1, 0.02 K per LSB, PEC verified
    printf("ambient %.2f °C%n", sensor.readAmbientTemperature())                                      // Read ambient temperature, () → double °C
                                                                                                      // TA, die temperature
    try {
        printf("object 2 %.2f °C%n", sensor.readObject2Temperature())                                 // Read object 2 temperature, () → double °C
                                                                                                      // dual-zone parts only, IOException otherwise
    } catch (IOException e) {
        println("object 2: single-zone part")
    }
    printf("raw IR1 %d%n", sensor.readRawIr(1))                                                       // Read raw IR, (channel 1–2) → int
                                                                                                      // sign-magnitude decoded
    printf("RAM 0x06 0x%04X%n", sensor.readRam(0x06))                                                 // Read RAM word, (address 0x00–0x1F) → int
                                                                                                      // here TA
    printf("EEPROM 0x05 0x%04X%n", sensor.readEeprom(0x05))                                           // Read EEPROM word, (address 0x00–0x1F) → int
                                                                                                      // here CONFIG1

    def eps = sensor.getEmissivity()                                                                  // Read emissivity, () → double
                                                                                                      // EEPROM 0x04 / 65535
    sensor.setEmissivity(eps)                                                                         // Write emissivity, (epsilon 0.1–1.0) → void
                                                                                                      // erase + write + verify, effective after power cycle
    int config = sensor.getConfig()                                                                   // Read CONFIG1, () → int
    printf("config 0x%04X%n", config)
    int firCode = (config >> 8) & 7
    sensor.setFilters(firCode >= 4 ? 128 << (firCode - 4) : 1024, config & 7)                         // Set filters, (fir 128–1024, iir 0–7) → void
                                                                                                      // CONFIG1 bits 10:8 and 2:0 only
    sensor.setGain((config >> 11) & 7)                                                                // Set gain, (code 0–7) → void
                                                                                                      // CONFIG1 bits 13:11 only
    int address = sensor.getAddress()                                                                 // Read slave address, () → int
                                                                                                      // EEPROM 0x0E bits 6:0
    sensor.setAddress(address)                                                                        // Write slave address, (address 0x01–0x7F) → void
                                                                                                      // effective after power cycle
    double[] range = sensor.getRange()                                                                // Read PWM range, () → {toMinC, toMaxC} °C
    printf("range %.2f..%.2f °C%n", range[0], range[1])
    sensor.setRange(range[0], range[1])                                                               // Write PWM range, (toMinC, toMaxC) → void
                                                                                                      // TOMIN/TOMAX = 100 × (T + 273.15)
    sensor.writeEeprom(0x04, sensor.readEeprom(0x04))                                                 // Write EEPROM word, (address, value) → void
                                                                                                      // refuses 0x0F, 0x19 and the ID cells

    printf("flags 0x%04X%n", sensor.readFlags())                                                      // Read flags, () → int
                                                                                                      // EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
    printf("ID 0x%016X%n", sensor.readId())                                                           // Read device ID, () → long
                                                                                                      // 64 bits from EEPROM 0x1C–0x1F

    sensor.sleep()                                                                                    // Enter sleep, () → void
                                                                                                      // command 0xFF + PEC, about 2.5 µA
    Thread.sleep(1000)
    sensor.wake()                                                                                     // Wake, () → void
                                                                                                      // SDA low 40 ms via wakePin, then 250 ms until valid
    printf("object %.2f °C%n", sensor.readObjectTemperature())                                        // Read object temperature, () → double °C
} finally {
    wakePin.close()
    connection.close()
}
