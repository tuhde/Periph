// SX1272 demo: two-node round-trip link test.
//
// Hardware: two SX1272 boards, or one board and a second node that echoes every packet back.
// Both nodes use 868 MHz, SF7, 125 kHz, CR 4/5.
//
// The demo runs 10 exchanges: it checks that the channel is free, sends an incrementing 4-byte
// big-endian counter, then waits up to 1 s for the echo. It prints the round-trip time, RSSI and
// SNR of each exchange and the number of lost packets at the end.
//
// Regulation: +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the EU 863–870 MHz
// band). Reduce the power and respect the duty cycle there.
'use strict';

const { SPIConnection } = require('../../../src/connection/spi');
const { SX1272Full }    = require('../../../src/chips/comms/sx1272');

const SPI_BUS  = parseInt(process.env.SPI_BUS || '0', 10);
const SPI_DEV  = parseInt(process.env.SPI_DEV || '0', 10);
const FREQ_HZ  = parseInt(process.env.SX1272_FREQ || '868000000', 10);

(async () => {
    const connection = new SPIConnection(SPI_BUS, SPI_DEV, { mode: 0, maxSpeedHz: 5_000_000 });   // open SPI bus, (busNumber, deviceNumber, options) → SPIConnection
    const radio = new SX1272Full(connection, FREQ_HZ);                                            // create SX1272 full driver, (connection, frequencyHz, paBoost=true, resetPin=null) → SX1272Full
    await radio.init();                                                                            // () → Promise<void>

    // SF7 / 125 kHz / 4/5 keeps the airtime low so the round trip fits in a 1 s window.
    await radio.configure(7, 125, 5);                                                              // configure LoRa modem, (sf=7, bandwidthKhz=125, codingRate=5, crc=true, implicitLength=0) → Promise<void>

    const TOTAL = 10;
    let lost = 0;

    for (let n = 0; n < TOTAL; n++) {
        // Listen before talk.
        if (await radio.channelActive()) {                                                         // channel activity detection, () → Promise<boolean>
            console.log(`[${String(n).padStart(2)}] channel busy, skipping`);
            lost++;
            continue;
        }

        // Send a 4-byte big-endian counter.
        const tx = Buffer.alloc(4);
        tx.writeUInt32BE(n);
        const t0 = Date.now();
        await radio.send(tx);                                                                      // send packet, (data=Buffer 1–255 B) → Promise<void>

        // Wait for the echo from the second node.
        const pkt = await radio.receive(1000);                                                     // receive single packet, (timeoutMs=1000) → Promise<Buffer | null>
        const t1 = Date.now();

        if (pkt && pkt.equals(tx)) {
            const rssi = await radio.lastPacketRssi();                                             // last packet RSSI, () → Promise<number> dBm
            const snr = await radio.lastPacketSnr();                                               // last packet SNR, () → Promise<number> dB
            console.log(`[${String(n).padStart(2)}] echo=${pkt.length} B  rtt=${t1 - t0} ms  rssi=${rssi.toFixed(1)} dBm  snr=${snr.toFixed(1)} dB`);
        } else {
            lost++;
            console.log(`[${String(n).padStart(2)}] no echo  pkt=${pkt}`);
        }
        await new Promise(r => setTimeout(r, 200));
    }

    console.log(`done — ${TOTAL - lost}/${TOTAL} successful, ${lost} lost`);
    await connection.close();
})();
