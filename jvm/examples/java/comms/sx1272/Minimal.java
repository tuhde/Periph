///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection;
import it.uhde.periph.chips.comms.SX1272Minimal;

public class Minimal {
    public static void main(String[] args) throws Exception {
        try (var connection = new SPIConnection(0, 0, 0, 5_000_000, 0, null)) {   // open SPI bus 0, CS 0, (busNum, deviceNum, mode=0, maxSpeedHz, readBit=0, multiByteBit=null) → SPIConnection
                                                                                  // the driver builds the address byte itself, so no read bit
            var radio = new SX1272Minimal(connection, 868_000_000L, true);       // create SX1272 driver, (connection, frequencyHz=860e6–1020e6, paBoost=true) → SX1272Minimal
                                                                                  // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

            radio.send("hello".getBytes());                                       // send packet, (data=byte[] 1–255 B) → void
                                                                                  // STDBY → fill FIFO → TX → wait TxDone → STDBY
            byte[] pkt = radio.receive(2000);                                     // receive single packet, (timeoutMs=2000) → byte[] | null
                                                                                  // null on timeout or payload CRC error
            System.out.println("sent; received " + (pkt == null ? "nothing" : pkt.length + " bytes"));
        }
    }
}
