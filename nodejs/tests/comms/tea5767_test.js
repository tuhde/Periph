'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { TEA5767Full } = require('../../packages/periph/src/chips/comms/tea5767');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x60', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else           { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const near = (a, b) => Math.abs(a - b) < 0.06;

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const fm = new TEA5767Full(connection, 100.0);
    await fm.init();

    checkTrue('is_ready after init', await fm.isReady());
    checkTrue('frequency near 100.0 MHz', near(await fm.frequency(), 100.0));

    await fm.setFrequency(97.5);
    checkTrue('set_frequency: frequency near 97.5 MHz', near(await fm.frequency(), 97.5));
    let rejected = false;
    try { await fm.setFrequency(120.0); } catch (e) { rejected = e instanceof RangeError; }
    checkTrue('set_frequency rejects 120 MHz', rejected);

    const s = await fm.readStatus();
    checkTrue('signal_level in range', s.signalLevel >= 0 && s.signalLevel <= 15);
    checkTrue('if_counter in range', s.ifCounter >= 0 && s.ifCounter <= 127);

    await fm.mute(true);
    await fm.mute(false);
    checkTrue('mute/unmute keeps frequency', near(await fm.frequency(), 97.5));

    const freq = await fm.seek(true);
    checkTrue('seek: result is number or null', freq === null || typeof freq === 'number');
    if (freq !== null) checkTrue('seek: frequency matches chip', near(await fm.frequency(), freq));

    await fm.configure({ clock: TEA5767Full.CLOCK_32K, highSideInjection: false });
    await fm.setFrequency(100.0);
    checkTrue('low-side injection: frequency near 100.0 MHz', near(await fm.frequency(), 100.0));
    await fm.configure({ highSideInjection: true });

    await fm.standby(true);
    await sleep(10);
    await fm.standby(false);
    checkTrue('after standby cycle: is_ready', await fm.isReady());

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
