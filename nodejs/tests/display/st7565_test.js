'use strict';
// Hardware smoke test of the ST7565 driver (Raspberry Pi: SPI0 + opengpio).
// The picture itself is verified by eye (see the demo example).
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../packages/periph/src/connection/display');
const { GpioOutputPin } = require('../../packages/periph/src/connection/output_pin');
const { ST7565Full } = require('../../packages/periph/src/chips/display/st7565');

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
    const lcd = new ST7565Full(connection);
    try {
        await lcd.ready();
        check('init_valid', true);
    } catch (e) {
        check('init_valid', false);
        console.log(`===DONE: ${passed} passed, ${failed} failed===`);
        process.exit(1);
    }
    check('geometry_128x64', lcd.width === 128 && lcd.height === 64);
    lcd.drawRect(0, 0, 128, 64);
    check('framebuffer_readback', lcd.getPixel(0, 0) && !lcd.getPixel(5, 5));
    check('contrast_range_rejected', await rejects(() => lcd.setContrast(64)));
    check('booster_rejected', await rejects(() => lcd.setBooster(7)));
    try {
        await lcd.show();
        lcd.drawLine(0, 0, 127, 63);
        await lcd.showPage(0);
        await lcd.writeIcons(Buffer.alloc(128));
        await lcd.setContrast(30);
        await lcd.setContrast(22);
        await lcd.setRegulationRatio(6.0);
        await lcd.setRegulationRatio(6.5);
        await lcd.setBias(7);
        await lcd.setBias(9);
        await lcd.setInvert(true);
        await lcd.setInvert(false);
        await lcd.setAllOn(true);
        await lcd.setAllOn(false);
        await lcd.setFlip(true, true);
        await lcd.setFlip(false, false);
        await lcd.setStartLine(16);
        await lcd.setStartLine(0);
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
