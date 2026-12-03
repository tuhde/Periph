'use strict';

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { MLX90614Minimal, MLX90614Full } = require('../../packages/periph/src/chips/temperature/mlx90614');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x5A', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function checkRejects(label, fn) {
    try {
        await fn();
        checkTrue(label, false);
    } catch (e) {
        checkTrue(label, true);
    }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// Hardware test (bus at 100 kHz or less). Sleep is not exercised: no wake pin.
async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const minimal = new MLX90614Minimal(connection, I2C_ADDR);
    await minimal.init();
    const full = new MLX90614Full(connection, I2C_ADDR);
    await full.init();
    await sleep(300);

    const tObj = await minimal.readObjectTemperature();
    checkTrue('object_plausible', tObj >= -70 && tObj <= 380);
    const tAmb = await full.readAmbientTemperature();
    checkTrue('ambient_plausible', tAmb >= -40 && tAmb <= 125);
    checkTrue('ram_matches_ambient', Math.abs((await full.readRam(0x06)) * 0.02 - 273.15 - tAmb) < 1.0);
    checkTrue('raw_ir_int', Number.isInteger(await full.readRawIr(1)));
    checkTrue('flags_init', ((await full.readFlags()) & MLX90614Full.FLAG_INIT) !== 0);
    checkTrue('flags_not_busy', ((await full.readFlags()) & MLX90614Full.FLAG_EEBUSY) === 0);
    checkTrue('address_matches', (await full.getAddress()) === I2C_ADDR);
    checkTrue('id_nonzero', (await full.readId()) !== 0n);
    const config = await full.getConfig();
    checkTrue('config_matches_eeprom', config === (await full.readEeprom(0x05)));
    checkTrue('fir_code_valid', ((config >> 8) & 7) >= 4);
    if (config & 0x40) {
        const t2 = await full.readObject2Temperature();
        checkTrue('object2_plausible', t2 >= -70 && t2 <= 380);
    } else {
        await checkRejects('object2_single_zone', () => full.readObject2Temperature());
    }
    const [toMin, toMax] = await full.getRange();
    checkTrue('range_ordered', toMin <= toMax);

    const eps = await full.getEmissivity();
    checkTrue('emissivity_range', eps >= 0.1 && eps <= 1.0);
    const word = await full.readEeprom(0x04);
    await full.setEmissivity(word / 65535);
    checkTrue('emissivity_roundtrip', (await full.readEeprom(0x04)) === word);

    await checkRejects('write_eeprom_protected', () => full.writeEeprom(0x0F, 0));
    await checkRejects('write_eeprom_id', () => full.writeEeprom(0x1C, 0));
    await checkRejects('raw_ir_channel', () => full.readRawIr(3));
    await checkRejects('wake_without_pin', () => full.wake());

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
}

main().catch((e) => { console.error(e); process.exit(1); });
