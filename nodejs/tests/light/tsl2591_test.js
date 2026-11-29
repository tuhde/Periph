'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { TSL2591Minimal, TSL2591Full } = require('../../packages/periph/src/chips/light/tsl2591');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x29', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const sensor = new TSL2591Minimal(connection);
    await sensor.init();
    checkTrue('init', true);
    try {
        const lx = await sensor.read();
        checkTrue('read lux in range', lx >= 0 && lx <= 100000);
    } catch (e) {
        checkTrue('read lux in range', /saturated/.test(e.message));
    }

    const full = new TSL2591Full(connection);
    await full.init();
    checkTrue('device id', (await full.deviceId()) === 0x50);
    checkTrue('data valid', await full.dataValid());
    const { ch0, ch1 } = await full.readRaw();
    checkTrue('read raw ranges', ch0 >= 0 && ch0 <= 65535 && ch1 >= 0 && ch1 <= 65535);

    await full.setGain(TSL2591Minimal.GAIN_LOW);
    await full.setIntegrationTime(TSL2591Minimal.ATIME_200MS);
    checkTrue('gain integration roundtrip', full.getGain() === TSL2591Minimal.GAIN_LOW && full.getIntegrationTime() === 1);
    checkTrue('integration time s', Math.abs(full.integrationTime() - 0.2) < 1e-9);
    await full.setIntegrationTime(TSL2591Minimal.ATIME_100MS);
    const gain = await full.autoGain();
    checkTrue('auto gain valid', gain >= TSL2591Minimal.GAIN_LOW && gain <= TSL2591Minimal.GAIN_MAX);

    await full.setThresholds(0, 65535);
    await full.setThresholds(0, 65535, true);
    await full.setPersistence(3);
    await full.forceInterrupt();
    checkTrue('force interrupt status', (await full.status()).aint);
    await full.clearInterrupt({ both: true });
    const st = await full.status();
    checkTrue('clear interrupt status', !st.aint && !st.npintr);
    checkTrue('poll interrupt none', (await full.pollInterrupt()) === 0);

    await full.disable();
    await full.enable();
    checkTrue('enable reads', (await full.readRaw()).ch0 >= 0);
    await full.reset();
    checkTrue('reset defaults', full.getGain() === TSL2591Minimal.GAIN_MEDIUM && (await full.dataValid()));

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
