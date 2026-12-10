'use strict';
const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { SSD1327Full } = require('../../packages/periph/src/chips/display/ssd1327');

const I2C_BUS = parseInt(process.env.I2C_BUS || '1', 10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3C', 16);

let passed = 0;
let failed = 0;
function check(label, ok) {
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function run(chip) {
    // The SSD1327 is write-only: the picture is verified by eye (see the demo example).
    check('geometry_128x128', chip.width === 128 && chip.height === 128);

    chip.clear();
    for (let g = 0; g < 16; g++) chip.drawRect(g * 8, 0, 8, 128, g, true);
    chip.drawRect(0, 0, 128, 128);
    chip.drawLine(0, 0, 127, 127, 8);
    await chip.show();
    check('framebuffer_pixels', chip.getPixel(8, 5) === 1 && chip.getPixel(127, 5) === 15);
    chip.drawRect(100, 100, 20, 20, 15, true);
    await chip.showRegion(100, 100, 20, 20);

    await chip.setContrast(0x40);
    await chip.setContrast(0x7F);
    await chip.setInvert(true);
    await chip.setInvert(false);
    await chip.setAllOn(1);
    await chip.setAllOn(2);
    await chip.setAllOn(0);
    await chip.setFlip(true, true);
    await chip.setFlip(false, false);
    await chip.setStartLine(16);
    await chip.setStartLine(0);
    await chip.setDisplayOffset(0);
    await chip.setMultiplex(128);
    await chip.setClock(1, 0);
    await chip.setPhaseLength(4, 7);
    await chip.setSecondPrecharge(false, 4);
    await chip.setPrechargeVoltage(5);
    await chip.setVcomh(5);
    await chip.setGrayTable([1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28]);
    await chip.setGrayTable(null);
    await chip.setCommandLock(false);
    await chip.setScrollHorizontal(true, 0, 127, 0);
    await chip.scrollStart();
    await chip.scrollStop();
    await chip.sleep();
    await chip.wake();
    await chip.show();
    check('commands_accepted', true);
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    try {
        const chip = new SSD1327Full(connection);
        await chip.ready();
        await run(chip);
    } catch (e) {
        console.log('FAIL exception: ' + e.message);
        failed++;
    }
    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed === 0 ? 0 : 1);
}

main();
