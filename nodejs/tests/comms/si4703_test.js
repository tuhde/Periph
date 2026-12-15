'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { Si4703Full } = require('../../packages/periph/src/chips/comms/si4703');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x10', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

// The chip must already have been reset into 2-wire mode (see the spec, "Bus mode selection").
async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new Si4703Full(connection, 100.0, 8);
    await fm.init();

    checkTrue('part_info device is Si4702 or Si4703', [1, 9].includes(fm.partInfo().device));
    let f = await fm.frequency();
    checkTrue('frequency near 100.0 MHz', Math.abs(f - 100.0) < 0.2);

    await fm.setFrequency(97.5);
    f = await fm.frequency();
    checkTrue('setFrequency: frequency near 97.5 MHz', Math.abs(f - 97.5) < 0.2);

    await fm.setVolume(10);
    const rssi = await fm.signalStrength();
    checkTrue('signalStrength in range', rssi >= 0 && rssi <= 75);
    checkTrue('isStereo is boolean', typeof (await fm.isStereo()) === 'boolean');

    await fm.mute(true);
    await fm.mute(false);

    const seekFreq = await fm.seek(true);
    checkTrue('seek: result is number or null', seekFreq === null || typeof seekFreq === 'number');

    await fm.setMono(true);
    await fm.setMono(false);
    await fm.configureSeek({ threshold: 25, snr: 4, impulse: 8 });
    checkTrue('pollInterrupt is a number', typeof (await fm.pollInterrupt()) === 'number');

    await fm.standby(true);
    await fm.standby(false);
    f = await fm.frequency();
    checkTrue('standby/wake: frequency still valid', f > 87.4 && f < 108.1);

    await connection.close();

    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
