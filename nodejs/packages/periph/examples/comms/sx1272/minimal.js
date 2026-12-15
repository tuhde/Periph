'use strict';

const { SPIConnection } = require('../../../src/connection/spi');
const { SX1272Minimal } = require('../../../src/chips/comms/sx1272');

const SPI_BUS  = parseInt(process.env.SPI_BUS || '0', 10);
const SPI_DEV  = parseInt(process.env.SPI_DEV || '0', 10);
const FREQ_HZ  = parseInt(process.env.SX1272_FREQ || '868000000', 10);

(async () => {
    const connection = new SPIConnection(SPI_BUS, SPI_DEV, { mode: 0, maxSpeedHz: 5_000_000 });   // open SPI bus, (busNumber, deviceNumber, options) → SPIConnection
    const radio = new SX1272Minimal(connection, FREQ_HZ);                                         // create SX1272 driver, (connection, frequencyHz=860e6–1020e6, paBoost=true) → SX1272Minimal
    await radio.init();                                                                            // reset, check RegVersion, run the init sequence, () → Promise<void>
                                                                                                  // SF7, 125 kHz, CR 4/5, CRC on, +17 dBm on PA_BOOST

    await radio.send(Buffer.from('hello'));                                                        // send packet, (data=Buffer 1–255 B) → Promise<void>
                                                                                                  // STDBY → fill FIFO → TX → wait TxDone → STDBY
    const pkt = await radio.receive(2000);                                                         // receive single packet, (timeoutMs=2000) → Promise<Buffer | null>
                                                                                                  // null on timeout or payload CRC error
    console.log('sent; received:', pkt);

    await connection.close();
})();
