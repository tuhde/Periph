'use strict';
// Hardware smoke test of the PCD8544 driver (Raspberry Pi: SPI0 + opengpio).
// The picture itself is verified by eye (see the demo example).
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../packages/periph/src/connection/display');
const { GpioOutputPin } = require('../../packages/periph/src/connection/output_pin');
const { PCD8544Full } = require('../../packages/periph/src/chips/display/pcd8544');

const CHIP = parseInt(process.env.GPIO_CHIP_NUM || '0', 10);
const DC = parseInt(process.env.DISPLAY_DC || '25', 10);
const RES = parseInt(process.env.DISPLAY_RES || '17', 10);

let passed = 0;
let failed = 0;
function check(label, ok) {
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

async function rejects(fn) {
    try { await fn(); } catch (e) { return e instanceof RangeError; }
    return false;
}

(async () => {
    const dc = new GpioOutputPin(Default.output({ chip: CHIP, line: DC }));
    const res = new GpioOutputPin(Default.output({ chip: CHIP, line: RES }));
    const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 4000000 });
    const lcd = new PCD8544Full(connection);
    try {
        await lcd.ready();
        check('init_valid', true);
    } catch (e) {
        check('init_valid', false);
        console.log(`===DONE: ${passed} passed, ${failed} failed===`);
        process.exit(1);
    }
    check('geometry_84x48', lcd.width === 84 && lcd.height === 48);
    lcd.drawRect(0, 0, 84, 48);
    check('framebuffer_readback', lcd.getPixel(0, 0) && !lcd.getPixel(5, 5));
    check('contrast_range_rejected', await rejects(() => lcd.setContrast(91)));
    check('bias_range_rejected', await rejects(() => lcd.setBias(8)));
    try {
        await lcd.show();
        lcd.drawLine(0, 0, 83, 47);
        await lcd.showPage(0);
        await lcd.setContrast(70);
        await lcd.setContrast(60);
        await lcd.setBias(4);
        await lcd.setBias(3);
        await lcd.setTempCoefficient(2);
        await lcd.setTempCoefficient(0);
        await lcd.setInvert(true);
        await lcd.setInvert(false);
        await lcd.setAllOn(true);
        await lcd.setAllOn(false);
        await lcd.setDisplay(false);
        await lcd.setDisplay(true);
        await lcd.sleep();
        await lcd.wake();
        await lcd.refresh();
        check('commands_accepted', true);
    } catch (e) { check('commands_accepted', false); }
    connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
