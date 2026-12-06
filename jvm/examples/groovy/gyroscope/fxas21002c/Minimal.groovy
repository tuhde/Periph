///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.0-SNAPSHOT
//DEPS it.uhde:periph-kotlin:1.0-SNAPSHOT

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.gyroscope.FXAS21002CMinimal

def bus = (System.getenv('I2C_BUS') ?: '1') as int
def conn = new I2CConnection(bus, 0x20)
try {
    def gyro = new FXAS21002CMinimal(conn)                       // Create FXAS21002C driver, (connection)
    10.times {
        def w = gyro.gyro()                                      // Read angular rate, () → [x, y, z] rad/s
        printf('x=%.3f y=%.3f z=%.3f rad/s%n', w[0], w[1], w[2])
        Thread.sleep(100)
    }
} finally {
    conn.close()
}
