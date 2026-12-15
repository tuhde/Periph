///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 22+
//JAVA_OPTIONS --enable-native-access=ALL-UNNAMED
//DEPS it.uhde:periph-kotlin:${periph.version:RELEASE}

import it.uhde.periph.connection.SPIConnection
import it.uhde.periph.connection.SysfsOutputPin
import it.uhde.periph.chips.comms.SX1272Full
import it.uhde.periph.chips.comms.SX1272Minimal

fun main() {
    SPIConnection(0, 0, 0, 5_000_000, 0, null).use { connection ->           // open SPI bus 0, CS 0, (busNum, deviceNum, mode=0, maxSpeedHz, readBit=0, multiByteBit=null) → SPIConnection
        SysfsOutputPin(17).use { reset ->                                     // RESET pin (GPIO17, active high), (gpioNumber) → OutputPin
            val radio = SX1272Full(connection, 868_000_000L, true, reset)    // create SX1272 full driver, (connection, frequencyHz, paBoost=true, resetPin=null) → SX1272Full

            println("version: 0x%02X".format(radio.version()))                // read silicon revision, () → Int
                                                                              // 0x22 for SX1272 and SX1273

            radio.reset()                                                     // pulse RESET and re-run init, () → Unit
                                                                              // restores all defaults; needs a reset pin
            radio.configure(9, 125, 5, true, 0)                               // configure LoRa modem, (sf=6–12, bandwidthKhz=125|250|500, codingRate=5–8, crc=true, implicitLength=0) → Unit
                                                                              // implicitLength > 0 selects implicit header; SF6 requires it
            radio.setFrequency(868_100_000L)                                  // change carrier frequency, (frequencyHz=860e6–1020e6) → Unit
            radio.setTxPower(14, null)                                        // set TX power, (powerDbm, paBoost=null) → Unit
                                                                              // PA_BOOST +2…+17 (or +20), RFO −1…+14; null keeps the pin
            radio.setPreambleLength(8)                                        // set preamble length, (symbols=6–65535) → Unit
            radio.setSyncWord(0x12)                                           // set sync word, (syncWord) → Unit
                                                                              // 0x12 private network, 0x34 LoRaWAN
            radio.setInvertIq(false, false)                                   // invert IQ, (rx=false, tx=false) → Unit

            println("time on air (10 B): %.1f ms".format(radio.timeOnAir(10) * 1000.0)) // time on air, (length) → Double s

            if (!radio.channelActive()) {                                     // channel activity detection, () → Boolean
                                                                              // true if a LoRa preamble is on the channel
                radio.send("hello sx1272".toByteArray())                      // send packet, (data=ByteArray 1–255 B) → Unit
            }

            val pkt = radio.receive(2000, false)                              // receive single packet, (timeoutMs=2000, useInterrupt=false) → ByteArray?
                                                                              // useInterrupt=true needs connection.intPin(); SPIConnection has none on Linux
            if (pkt != null) {
                println("packet ${pkt.size} B, rssi=${radio.lastPacketRssi()}" + // last packet RSSI, () → Float dBm
                    " snr=${radio.lastPacketSnr()}")                          // last packet SNR, () → Float dB
            }

            radio.onInterrupt { status ->                                     // subscribe to DIO0 events, (callback(status)) → Unit
                if ((status and SX1272Minimal.SOURCE_RX_DONE) != 0) {         // without an int pin a 5 ms polling thread delivers them
                    println("rx done")
                }
            }
            radio.receiveContinuous()                                         // enter continuous RX, () → Unit
            repeat(100) {
                println("channel rssi: ${radio.rssi()}")                      // current channel RSSI, () → Float dBm
                Thread.sleep(100)
            }
            val cont = radio.readPacket()                                     // fetch continuous-mode packet, () → ByteArray?
            radio.offInterrupt()                                              // unsubscribe, () → Unit
            radio.stopReceive()                                               // return to STDBY, () → Unit

            radio.sleep()                                                     // enter SLEEP mode, () → Unit
                                                                              // lowest power; FIFO contents are lost
            Thread.sleep(250)
            radio.standby()                                                   // enter STANDBY mode, () → Unit
            println("continuous packet: " + (cont?.let { "${it.size} B" } ?: "none"))
        }
    }
}
