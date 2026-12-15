'use strict';

const { Default } = require('opengpio');
const { SPIConnection } = require('../../../src/connection/spi');
const { GpioOutputPin } = require('../../../src/connection/output_pin');
const { PollingInputPin } = require('../../../src/connection/input_pin');
const { SX1272Full, SOURCE } = require('../../../src/chips/comms/sx1272');

const SPI_BUS  = parseInt(process.env.SPI_BUS || '0', 10);
const SPI_DEV  = parseInt(process.env.SPI_DEV || '0', 10);

(async () => {
    const reset = new GpioOutputPin(Default.output({ chip: 0, line: 17 }));                        // create RESET pin, (chip, line=17) → OutputPin — active high
    const dio0In = Default.input({ chip: 0, line: 27 });
    const dio0 = new PollingInputPin(() => (dio0In.value ? 1 : 0), 5);                             // create DIO0 pin, (chip, line=27) → InputPin
    const connection = new SPIConnection(SPI_BUS, SPI_DEV, { mode: 0, maxSpeedHz: 5_000_000, intPin: dio0 });   // open SPI bus, (busNumber, deviceNumber, {mode, maxSpeedHz, intPin}) → SPIConnection
    const radio = new SX1272Full(connection, 868_000_000, true, reset);                            // create SX1272 full driver, (connection, frequencyHz, paBoost=true, resetPin=null) → SX1272Full
    await radio.init();                                                                            // reset (pulse RESET high 1 ms, wait 5 ms) and initialise, () → Promise<void>

    console.log('version: 0x' + (await radio.version()).toString(16));                            // read silicon revision, () → Promise<number>
                                                                                                  // 0x22 for SX1272 and SX1273

    await radio.configure(9, 125, 5, true, 0);                                                     // configure LoRa modem, (sf=6–12, bandwidthKhz=125|250|500, codingRate=5–8, crc=true, implicitLength=0) → Promise<void>
                                                                                                  // implicitLength > 0 selects implicit header; SF6 requires it
    await radio.setFrequency(868_100_000);                                                         // change carrier frequency, (frequencyHz=860e6–1020e6) → Promise<void>
    await radio.setTxPower(14, null);                                                              // set TX power, (powerDbm, paBoost=null) → Promise<void>
                                                                                                  // PA_BOOST +2…+17 (or +20), RFO −1…+14; null keeps the pin
    await radio.setPreambleLength(8);                                                              // set preamble length, (symbols=6–65535) → Promise<void>
    await radio.setSyncWord(0x12);                                                                 // set sync word, (syncWord) → Promise<void>
                                                                                                  // 0x12 private network, 0x34 LoRaWAN
    await radio.setInvertIq(false, false);                                                         // invert IQ, (rx=false, tx=false) → Promise<void>

    console.log('time on air (10 B):', (radio.timeOnAir(10) * 1000).toFixed(1), 'ms');             // time on air, (length) → number s

    if (!(await radio.channelActive())) {                                                          // channel activity detection, () → Promise<boolean>
                                                                                                  // true if a LoRa preamble is on the channel
        await radio.send(Buffer.from('hello sx1272'));                                             // send packet, (data=Buffer 1–255 B) → Promise<void>
    }

    const pkt = await radio.receive(2000, true);                                                   // receive single packet, (timeoutMs=2000, useInterrupt=false) → Promise<Buffer | null>
                                                                                                  // useInterrupt waits on the DIO0 level
    if (pkt) {
        console.log('packet:', pkt.toString('hex'),
            'rssi=', await radio.lastPacketRssi(),                                                 // last packet RSSI, () → Promise<number> dBm
            'snr=', await radio.lastPacketSnr());                                                  // last packet SNR, () → Promise<number> dB
    }

    await radio.onInterrupt(async (status) => {                                                    // subscribe to DIO0, (callback(status)) → Promise<void>
        if (status & SOURCE.RX_DONE) console.log('rx done:', await radio.readPacket());            // fetch continuous-mode packet, () → Promise<Buffer | null>
    });                                                                                            // rising edge; status is the RegIrqFlags value
    await radio.receiveContinuous();                                                               // enter continuous RX, () → Promise<void>
    for (let i = 0; i < 100; i++) {
        console.log('channel rssi:', await radio.rssi());                                          // current channel RSSI, () → Promise<number> dBm
        await new Promise(r => setTimeout(r, 100));
    }
    await radio.offInterrupt();                                                                    // unsubscribe, () → Promise<void>
    console.log('pending flags:', await radio.pollInterrupt());                                    // read and clear RegIrqFlags, () → Promise<number>
    await radio.stopReceive();                                                                     // return to STDBY, () → Promise<void>

    await radio.sleep();                                                                           // enter SLEEP mode, () → Promise<void>
                                                                                                  // lowest power; FIFO contents are lost
    await new Promise(r => setTimeout(r, 250));
    await radio.standby();                                                                         // enter STANDBY mode, () → Promise<void>
    await radio.reset();                                                                           // pulse RESET and re-run init, () → Promise<void>
                                                                                                  // restores all defaults; needs resetPin

    await connection.close();
})();
