'use strict';
// Hardware smoke test of the GC9A01 driver (Raspberry Pi: SPI0 + opengpio).
// The picture itself is verified by eye (see the demo example).
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../packages/periph/src/connection/display');
const { GpioOutputPin } = require('../../packages/periph/src/connection/output_pin');
const { GC9A01Full, WHITE, RED, GREEN, BLUE, color565 } = require('../../packages/periph/src/chips/display/gc9a01');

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
    const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res, maxSpeedHz: 10000000 });
    const tft = new GC9A01Full(connection);
    try {
        await tft.ready();
        check('init_valid', true);
    } catch (e) {
        check('init_valid', false);
        console.log(`===DONE: ${passed} passed, ${failed} failed===`);
        process.exit(1);
    }
    check('geometry_240x240', tft.width === 240 && tft.height === 240);
    await tft.setRotation(1);
    check('rotation_keeps_size', tft.width === 240 && tft.height === 240);
    await tft.setRotation(0);
    check('color565', color565(255, 0, 0) === RED);
    check('window_outside_rejected', await rejects(() => tft.beginPixels(0, 0, 241, 1)));
    try {
        await tft.fill(BLUE);
        await tft.fillRect(10, 10, 40, 30, RED);
        await tft.drawLine(0, 0, 239, 239, WHITE);
        await tft.drawRect(20, 60, 50, 40, GREEN);
        await tft.blit(5, 5, 4, 4, Buffer.alloc(32));
        await tft.beginPixels(100, 100, 8, 8);
        await tft.writePixels(Buffer.alloc(128));
        await tft.endPixels();
        await tft.setScrollArea(0, 0);
        await tft.scroll(10);
        await tft.scrollOff();
        await tft.setPartialArea(0, 99);
        await tft.partialOff();
        await tft.setIdle(true);
        await tft.setIdle(false);
        await tft.setDotInversion(4);
        await tft.setBrightness(255);
        await tft.setPowerControl(19, 19, 34);
        await tft.sleep();
        await tft.wake();
        await tft.displayOff();
        await tft.displayOn();
        check('commands_accepted', true);
    } catch (e) { check('commands_accepted', false); }
    connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
