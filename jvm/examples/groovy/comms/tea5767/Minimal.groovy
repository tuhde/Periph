///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-connection:1.6.1
//DEPS it.uhde:periph-groovy:1.6.1

import it.uhde.periph.connection.I2CConnection
import it.uhde.periph.chips.comms.TEA5767Minimal

def connection = new I2CConnection(1, 0x60)                  // open I²C bus 1, device 0x60, (bus, address) → I2CConnection
try {
    def fm = new TEA5767Minimal(connection, 100.0d)          // construct driver, (connection, frequencyMhz=100.0 MHz) → TEA5767Minimal

    while (true) {
        Double freq = fm.seek(true)                          // seek next station, (up=true) → Double MHz or null
        if (freq == null) {
            fm.setFrequency(87.5d)                           // tune to frequency, (frequencyMhz MHz)
        } else {
            printf("%.2f MHz%n", freq)
        }
        Thread.sleep(3000)
    }
} finally {
    connection.close()
}
