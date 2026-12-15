'use strict';
const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { I2CCharLcdConnection } = require('../../packages/periph/src/connection/charlcd_i2c');
const { ST7032Minimal, ST7032Full } = require('../../packages/periph/src/chips/display/st7032');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3E', 16);

let passed = 0, failed = 0;

function check(label, condition) {
    if (condition) { console.log('PASS ' + label); passed++; }
    else { console.log('FAIL ' + label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
    const link = new I2CCharLcdConnection(connection);

    // The driver is write-only, so the tests check that every call completes without a bus
    // error (a NACK rejects); the display is judged by eye.
    try {
        const lcd = new ST7032Minimal(link);
        await lcd.clear();
        await lcd.printAt(0, 0, 'ST7032 test');
        await lcd.setCursor(30, 5); // out of range, ignored
        await lcd.write('21 C');
        await lcd.writeChar(0x41);
        await lcd.home();
        check('minimal', true);
    } catch (e) { console.log('FAIL minimal: ' + e.message); failed++; }

    const full = new ST7032Full(link);
    try {
        await full.display(true);
        await full.cursor(true, true);
        await full.cursor(false);
        await full.setEntryMode(true, false);
        await full.shiftDisplay(true);
        await full.shiftDisplay(false);
        await full.shiftCursor(true);
        await full.shiftCursor(false);
        await full.setDdramAddress(0x10);
        await full.home();
        check('display_control', true);
    } catch (e) { console.log('FAIL display_control: ' + e.message); failed++; }

    try {
        await full.createChar(0, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]);
        await full.printAt(0, 1, '\x00');
        await full.setContrast(40);
        await full.setBooster(true);
        await full.setFollower(true, 4);
        await full.setBias(false);
        await full.setOscFrequency(4);
        await full.setDoubleHeight(true);
        await full.setDoubleHeight(false);
        await full.icon(false);
        await full.writeIcon(0, 0);
        await full.sendCommand(0x0C);
        await full.sendData(0x2A);
        check('custom_char_and_ext', true);
    } catch (e) { console.log('FAIL custom_char_and_ext: ' + e.message); failed++; }

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
}

main();
