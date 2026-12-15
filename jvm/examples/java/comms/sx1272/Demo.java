///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection;
import it.uhde.periph.chips.comms.SX1272Full;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * SX1272 demo — two-node round-trip link test.
 *
 * Hardware: two SX1272 boards, or one board and a second node that echoes every packet back. Both
 * use 868 MHz, SF7, 125 kHz, CR 4/5.
 *
 * Runs 10 exchanges: checks that the channel is free, sends an incrementing 4-byte big-endian
 * counter, then waits up to 1 s for the echo. Prints the round-trip time, RSSI and SNR of each
 * exchange and the number of lost packets at the end.
 *
 * Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU 863–870 MHz
 * band). Reduce the power and respect the duty cycle there.
 */
public class Demo {
    private static final int TOTAL = 10;

    public static void main(String[] args) throws Exception {
        try (var connection = new SPIConnection(0, 0, 0, 5_000_000, 0, null)) {   // open SPI bus 0, CS 0, (busNum, deviceNum, mode=0, maxSpeedHz, readBit=0, multiByteBit=null) → SPIConnection
            var radio = new SX1272Full(connection, 868_000_000L, true);          // create SX1272 full driver, (connection, frequencyHz, paBoost=true) → SX1272Full

            // SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window.
            radio.configure(7, 125, 5, true, 0);                                  // configure LoRa modem, (sf=7, bandwidthKhz=125, codingRate=5, crc=true, implicitLength=0) → void

            int lost = 0;
            for (int n = 0; n < TOTAL; n++) {
                if (radio.channelActive()) {                                      // channel activity detection, () → boolean
                    System.out.printf("[%2d] channel busy, skipping%n", n);
                    lost++;
                    continue;
                }
                byte[] tx = ByteBuffer.allocate(4).putInt(n).array();
                long t0 = System.nanoTime();
                radio.send(tx);                                                   // send packet, (data=byte[] 1–255 B) → void
                byte[] rx = radio.receive(1000);                                  // receive single packet, (timeoutMs=1000) → byte[] | null
                long rtt = (System.nanoTime() - t0) / 1_000_000L;

                if (rx != null && Arrays.equals(rx, tx)) {
                    System.out.printf("[%2d] echo=%d B  rtt=%d ms  rssi=%.1f dBm  snr=%.1f dB%n", n, rx.length, rtt,
                        radio.lastPacketRssi(),                                   // last packet RSSI, () → float dBm
                        radio.lastPacketSnr());                                   // last packet SNR, () → float dB
                } else {
                    lost++;
                    System.out.printf("[%2d] no echo%n", n);
                }
                Thread.sleep(200);
            }
            System.out.printf("done — %d/%d successful, %d lost%n", TOTAL - lost, TOTAL, lost);
        }
    }
}
