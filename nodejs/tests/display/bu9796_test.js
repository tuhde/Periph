'use strict';
// Hardware test for the BU9796: runs the start sequence, writes segments and
// raw data, and checks contrast, duty, frame frequency, all-pixel mode,
// inversion, display on/off and the software reset through REG1/REG2.

const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { BU9796Minimal, BU9796Full } = require('../../packages/periph/src/chips/display/bu9796');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3E', 16);

let passed = 0;
let failed = 0;

function checkTrue(label, condition) {
    if (condition) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const lcd = new BU9796Minimal(connection);
    await lcd.init();
    checkTrue('init', true);

    try {
        await lcd.setSegment(0, 0);
        await lcd.setSegment(14, 7);
        await lcd.writeRaw(5, [0xFF, 0x81]);
        await lcd.update();
        await lcd.clear();
        checkTrue('write_segments', true);
    } catch (e) {
        checkTrue(`write_segments (${e.message})`, false);
    }

    const full = new BU9796Full(connection);
    await full.init();
    const reg1 = () => full.readRegister(1);
    const reg2 = () => full.readRegister(2);
    checkTrue('reg2_display_on', ((await reg2()) & 0x04) !== 0);
    checkTrue('reg2_fixed_bits', ((await reg2()) & 0x30) === 0x20);

    await full.setContrast(17);
    checkTrue('reg1_evr', ((await reg1()) & 0x1F) === 17);
    await full.setContrast(0);
    checkTrue('reg1_evr_zero', ((await reg1()) & 0x1F) === 0);

    await full.setDuty(false);
    const dutyQuarter = ((await reg1()) & 0x40) !== 0;
    await full.setDuty(true);
    checkTrue('reg1_duty', dutyQuarter && ((await reg1()) & 0x40) === 0);

    await full.setFrameRate(233);
    checkTrue('reg1_frsel', ((await reg1()) & 0x80) !== 0);
    await full.setFrameRate(50);
    checkTrue('reg2_frame_frequency', ((await reg2()) >> 6) === 3 && ((await reg1()) & 0x80) === 0);
    await full.setFrameRate(80);

    await full.allPixels('on');
    checkTrue('reg2_apon', ((await reg2()) & 0x03) === 0x02);
    await full.allPixels('off');
    checkTrue('reg2_apoff', ((await reg2()) & 0x03) === 0x01);
    await full.allPixels('normal');
    checkTrue('reg2_normal', ((await reg2()) & 0x03) === 0);

    await full.setInversion(true);
    const line = (await reg2()) & 0x08;
    await full.setInversion(false);
    checkTrue('reg2_waveform_toggles', line !== ((await reg2()) & 0x08));

    await full.displayOff();
    checkTrue('reg2_display_off', ((await reg2()) & 0x04) === 0);
    await full.displayOn();

    await full.setSegment(4, 3);
    checkTrue('get_pixel', full.getPixel(4, 3) && !full.getPixel(4, 2));

    await full.softwareReset();
    checkTrue('software_reset_display_off', ((await reg2()) & 0x04) === 0);
    await full.update();
    await full.displayOn();
    checkTrue('display_on_after_reset', ((await reg2()) & 0x04) !== 0);
    await full.displayOff();

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main().catch((e) => {
    console.log('FAIL exception', e.message);
    console.log(`===DONE: ${passed} passed, ${failed + 1} failed===`);
    process.exit(1);
});
