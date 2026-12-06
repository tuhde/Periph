'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { ITG3200Minimal, ITG3200Full } = require('../../packages/periph/src/chips/gyroscope/itg3200');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x68', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const small = (v, lim) => v.every((x) => Math.abs(x) < lim);

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const minimal = new ITG3200Minimal(connection);
    await minimal.init();
    const full = new ITG3200Full(connection);
    await full.init();
    await sleep(100);

    checkTrue('who_am_i', ((await full.whoAmI()) & 0x7E) === 0x68);
    checkTrue('rates_at_rest_plausible', small(await minimal.readGyro(), 50));
    const raw = await full.readRaw();
    checkTrue('raw_plausible', raw.length === 3 && Math.abs(raw[0]) < 800);
    const t = await full.readTemperature();
    checkTrue('temperature_plausible', t >= -40 && t <= 125);
    const [t2, rates] = await full.readAll();
    checkTrue('read_all', Math.abs(t2 - t) < 5 && rates.length === 3);

    checkTrue('default_sample_rate', full.getSampleRate() === 1000);
    await full.setSampleRate(100);
    checkTrue('set_sample_rate', full.getSampleRate() === 100);
    await full.setDlpf(42);
    checkTrue('set_dlpf_keeps_rate', Math.abs(full.getSampleRate() - 100) < 1);
    await full.setDlpf(256);
    await full.setSampleRate(1000);

    await full.setClockSource(0);
    await full.setClockSource(1);
    checkTrue('clock_source', true);
    await full.setStandby(false, false, true);
    await full.setStandby(false, false, false);
    await full.sleep();
    await full.wake();
    await sleep(50);
    checkTrue('standby_sleep_wake', true);

    const off = await full.calibrate(20);
    checkTrue('calibrate_offset_small', small(off, 20));
    checkTrue('calibrated_rate_near_zero', small(await full.readGyro(), 5));
    full.setOffset(0, 0, 0);
    checkTrue('offset_cleared', full.getOffset().every((v) => v === 0));

    await full.configureInterrupt(false, false, true, true);
    await full.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);
    await sleep(50);
    checkTrue('data_ready_flag', ((await full.pollInterrupt()) & ITG3200Full.SOURCE_DATA_READY) !== 0);
    await full.disableInterrupt(ITG3200Full.SOURCE_DATA_READY);

    await full.reset();
    checkTrue('reset_restores_defaults', full.getSampleRate() === 1000);

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => { console.error(e); process.exit(1); });
