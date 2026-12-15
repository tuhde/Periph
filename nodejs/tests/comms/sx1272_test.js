'use strict';

const { SPIConnection } = require('../../packages/periph/src/connection/spi');
const { SX1272Full }    = require('../../packages/periph/src/chips/comms/sx1272');

const SPI_BUS  = parseInt(process.env.SPI_BUS  || '0', 10);
const SPI_DEV  = parseInt(process.env.SPI_DEV  || '0', 10);
const FREQ_HZ  = parseInt(process.env.SX1272_FREQ || '868000000', 10);

let passed = 0;
let failed = 0;

function checkEq(label, got, expected) {
    if (got === expected) { console.log('PASS', label); passed++; }
    else { console.log(`FAIL ${label}: got ${got}, expected ${expected}`); failed++; }
}

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

(async () => {
    const connection = new SPIConnection(SPI_BUS, SPI_DEV, { mode: 0, maxSpeedHz: 5_000_000 });
    const radio = new SX1272Full(connection, FREQ_HZ);
    await radio.init();

    checkEq('version', await radio.version(), 0x22);

    await radio.configure(7, 125, 5);
    checkEq('configure_sf7', (await radio._readReg(0x1E)) >> 4, 7);

    await radio.setFrequency(868_500_000);
    checkEq('frequency_msb', await radio._readReg(0x06), 0xD9);
    checkEq('frequency_mid', await radio._readReg(0x07), 0x20);

    await radio.standby();
    checkEq('standby_mode', (await radio._readReg(0x01)) & 0x07, 0x01);

    await radio.send(Buffer.from('test123'));
    checkEq('irq_tx_done_cleared', (await radio._readReg(0x12)) & 0x08, 0x00);
    checkEq('payload_length', await radio._readReg(0x22), 7);

    checkTrue('cad_returns_bool', typeof (await radio.channelActive()) === 'boolean');
    checkTrue('receive_timeout_null', (await radio.receive(100)) === null);

    await radio.sleep();
    checkEq('sleep_mode', (await radio._readReg(0x01)) & 0x07, 0x00);

    await radio.standby();

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
})();
