///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-java:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection;
import it.uhde.periph.connection.SysfsOutputPin;
import it.uhde.periph.chips.comms.SX1272Full;
import it.uhde.periph.chips.comms.SX1272Minimal;

public class Complete {
    public static void main(String[] args) throws Exception {
        try (var connection = new SPIConnection(0, 0, 0, 5_000_000, 0, null);    // open SPI bus 0, CS 0, (busNum, deviceNum, mode=0, maxSpeedHz, readBit=0, multiByteBit=null) → SPIConnection
             var reset = new SysfsOutputPin(17)) {                                // RESET pin (GPIO17, active high), (gpioNumber) → OutputPin
            var radio = new SX1272Full(connection, 868_000_000L, true, reset);   // create SX1272 full driver, (connection, frequencyHz, paBoost=true, resetPin=null) → SX1272Full

            System.out.printf("version: 0x%02X%n", radio.version());            // read silicon revision, () → int
                                                                                  // 0x22 for SX1272 and SX1273

            radio.reset();                                                        // pulse RESET and re-run init, () → void
                                                                                  // restores all defaults; needs a reset pin
            radio.configure(9, 125, 5, true, 0);                                  // configure LoRa modem, (sf=6–12, bandwidthKhz=125|250|500, codingRate=5–8, crc=true, implicitLength=0) → void
                                                                                  // implicitLength > 0 selects implicit header; SF6 requires it
            radio.setFrequency(868_100_000L);                                     // change carrier frequency, (frequencyHz=860e6–1020e6) → void
            radio.setTxPower(14, null);                                           // set TX power, (powerDbm, paBoost=null) → void
                                                                                  // PA_BOOST +2…+17 (or +20), RFO −1…+14; null keeps the pin
            radio.setPreambleLength(8);                                           // set preamble length, (symbols=6–65535) → void
            radio.setSyncWord(0x12);                                              // set sync word, (syncWord) → void
                                                                                  // 0x12 private network, 0x34 LoRaWAN
            radio.setInvertIq(false, false);                                      // invert IQ, (rx=false, tx=false) → void

            System.out.printf("time on air (10 B): %.1f ms%n", radio.timeOnAir(10) * 1000.0); // time on air, (length) → double s

            if (!radio.channelActive()) {                                         // channel activity detection, () → boolean
                                                                                  // true if a LoRa preamble is on the channel
                radio.send("hello sx1272".getBytes());                            // send packet, (data=byte[] 1–255 B) → void
            }

            byte[] pkt = radio.receive(2000, false);                              // receive single packet, (timeoutMs=2000, useInterrupt=false) → byte[] | null
                                                                                  // useInterrupt=true needs connection.intPin(); SPIConnection has none on Linux
            if (pkt != null) {
                System.out.println("packet " + pkt.length + " B, rssi=" + radio.lastPacketRssi()   // last packet RSSI, () → float dBm
                    + " snr=" + radio.lastPacketSnr());                                             // last packet SNR, () → float dB
            }

            radio.onInterrupt(status -> {                                         // subscribe to DIO0 events, (callback(status)) → void
                if ((status & SX1272Minimal.SOURCE_RX_DONE) != 0) {               // without an int pin a 5 ms polling thread delivers them
                    System.out.println("rx done");
                }
            });
            radio.receiveContinuous();                                            // enter continuous RX, () → void
            for (int i = 0; i < 100; i++) {
                System.out.println("channel rssi: " + radio.rssi());              // current channel RSSI, () → float dBm
                Thread.sleep(100);
            }
            byte[] cont = radio.readPacket();                                     // fetch continuous-mode packet, () → byte[] | null
            radio.offInterrupt();                                                 // unsubscribe, () → void
            radio.stopReceive();                                                  // return to STDBY, () → void

            radio.sleep();                                                        // enter SLEEP mode, () → void
                                                                                  // lowest power; FIFO contents are lost
            Thread.sleep(250);
            radio.standby();                                                      // enter STANDBY mode, () → void
            System.out.println("continuous packet: " + (cont == null ? "none" : cont.length + " B"));
        }
    }
}
