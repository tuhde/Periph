///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection
import it.uhde.periph.chips.comms.SX1272Minimal

fun main() {
    SPIConnection(0, 0, 0, 5_000_000, 0, null).use { connection ->           // open SPI bus 0, CS 0, (busNum, deviceNum, mode=0, maxSpeedHz, readBit=0, multiByteBit=null) → SPIConnection
                                                                              // the driver builds the address byte itself, so no read bit
        val radio = SX1272Minimal(connection, 868_000_000L, true)            // create SX1272 driver, (connection, frequencyHz=860e6–1020e6, paBoost=true) → SX1272Minimal
                                                                              // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST
        radio.send("hello".toByteArray())                                     // send packet, (data=ByteArray 1–255 B) → Unit
                                                                              // STDBY → fill FIFO → TX → wait TxDone → STDBY
        val pkt = radio.receive(2000)                                         // receive single packet, (timeoutMs=2000) → ByteArray?
                                                                              // null on timeout or payload CRC error
        println("sent; received " + (pkt?.let { "${it.size} bytes" } ?: "nothing"))
    }
}
