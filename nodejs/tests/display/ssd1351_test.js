'use strict';
// Hardware smoke test of the SSD1351 driver (Raspberry Pi: SPI0 + opengpio).
// The picture itself is verified by eye (see the demo example).
const { Default } = require('opengpio');
const { DisplayConnection } = require('../../packages/periph/src/connection/display');
const { GpioOutputPin } = require('../../packages/periph/src/connection/output_pin');
const { SSD1351Full, WHITE, RED, GREEN, BLUE, MODE_INVERSE, MODE_NORMAL } = require('../../packages/periph/src/chips/display/ssd1351');

const CHIP = parseInt(process.env.GPIO_CHIP_NUM || '0', 10);
const DC = parseInt(process.env.DISPLAY_DC || '25', 10);
const RES = parseInt(process.env.DISPLAY_RES || '17', 10);

let passed = 0;
let failed = 0;
function check(label, ok) {
    if (ok) { console.log('PASS', label); passed++; }
    else { console.log('FAIL', label); failed++; }
}

(async () => {
    const dc = new GpioOutputPin(Default.output({ chip: CHIP, line: DC }));
    const res = new GpioOutputPin(Default.output({ chip: CHIP, line: RES }));
    const connection = new DisplayConnection({ busNumber: 0, deviceNumber: 0, dc, res });
    const oled = new SSD1351Full(connection);
    try {
        await oled.ready();
        check('init_valid', true);
    } catch (e) {
        check('init_valid', false);
        console.log(`===DONE: ${passed} passed, ${failed} failed===`);
        process.exit(1);
    }
    oled.clear(BLUE);
    check('clear_readback', oled.getPixel(0, 0) === BLUE && oled.getPixel(127, 127) === BLUE);
    oled.setPixel(5, 6, RED);
    check('pixel_readback', oled.getPixel(5, 6) === RED);
    oled.drawRect(10, 10, 20, 10, GREEN, true);
    check('draw_rect_fill', oled.getPixel(15, 15) === GREEN);
    oled.drawLine(0, 0, 127, 127, WHITE);
    check('draw_line_endpoints', oled.getPixel(0, 0) === WHITE && oled.getPixel(127, 127) === WHITE);
    try {
        await oled.show();
        await oled.showRegion(8, 8, 32, 16);
        await oled.setContrast(0x80, 0x80, 0x80);
        await oled.setMasterContrast(8);
        await oled.setDisplayMode(MODE_INVERSE);
        await oled.setDisplayMode(MODE_NORMAL);
        await oled.setFlip(false, false);
        await oled.setColorOrder(true);
        await oled.setStartLine(0);
        await oled.scrollHorizontal(true, 1, 0, 128, 1);
        await oled.scrollStart();
        await oled.scrollStop();
        await oled.sleep();
        await oled.wake();
        await oled.displayOff();
        await oled.displayOn();
        check('commands_accepted', true);
    } catch (e) { check('commands_accepted', false); }
    connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
    process.exit(failed ? 1 : 0);
})();
