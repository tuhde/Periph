///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.2
//DEPS it.uhde:periph-groovy:1.6.2

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.temperature.Mlx90640Minimal

def bus  = System.getenv().getOrDefault("I2C_BUS", "1") as int
def addr = Integer.parseInt(System.getenv().getOrDefault("I2C_ADDR", "0x33").replaceFirst("^0[xX]", ""), 16)

def connection = new I2CConnection(bus, addr, null, null, 2)                                        // open I²C bus, 16-bit register addresses, (bus, address=0x33, null, null, regBytes=2) → I2CConnection
try {
    def sensor = new Mlx90640Minimal(connection)                                                    // Create MLX90640 driver, (connection) → Mlx90640Minimal
    sensor.init()                                                                                   // Read the EEPROM calibration, () → void

    while (true) {
        double[] frame = sensor.readFrame()                                                         // Read frame, () → double[768] °C, row-major 24 × 32
        def valid = frame.findAll { !Double.isNaN(it) }
        double ambient = sensor.readAmbient()                                                       // Read ambient, () → double °C
        System.out.printf("min %.1f °C  max %.1f °C  centre %.1f °C  ambient %.1f °C%n",
                valid.min(), valid.max(), frame[12 * 32 + 16], ambient)
    }
} finally {
    connection.close()
}
