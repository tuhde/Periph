'use strict';
const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { PCF2116Minimal, PCF2116Full } = require('../../packages/periph/src/chips/display/pcf2116');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

let passed = 0, failed = 0;

function check(label, condition) {
    if (condition) { console.log('PASS ' + label); passed++; }
    else { console.log('FAIL ' + label); failed++; }
}

async function main() {
    const connection = new I2CConnection(I2C_BUS, I2C_ADDR);

    // The chip has no ID register and the drivers are write-only, so the tests check that every
    // call completes without a bus error (a NACK rejects); the display is judged by eye.
    try {
        const lcd = new PCF2116Minimal(connection);
        await lcd.clear();
        await lcd.printAt(0, 0, 'PCF2116 test');
        await lcd.setCursor(30, 5); // out of range, ignored
        await lcd.write('café'); // non-ASCII becomes '?'
        await lcd.writeChar(0x41);
        await lcd.home();
        check('minimal', true);
    } catch (e) { console.log('FAIL minimal: ' + e.message); failed++; }

    const full = new PCF2116Full(connection);
    try {
        await full.configure(PCF2116Full.LAYOUT_2X24, false);
        check('configure', full.lines === 2 && full.columns === 24);
    } catch (e) { console.log('FAIL configure: ' + e.message); failed++; }

    try {
        await full.display(true);
        await full.cursor(true, true);
        await full.cursor(false, false);
        await full.setEntryMode(true, false);
        await full.shiftDisplay(true);
        await full.shiftDisplay(false);
        await full.shiftCursor(true);
        await full.shiftCursor(false);
        await full.home();
        check('display_control', true);
    } catch (e) { console.log('FAIL display_control: ' + e.message); failed++; }

    try {
        await full.createChar(0, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]);
        await full.createChar(9, [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00]);
        await full.writeChars(Buffer.from([0, 1, 9]));
        check('custom_chars', true);
    } catch (e) { console.log('FAIL custom_chars: ' + e.message); failed++; }

    try {
        await full.resetByInstruction();
        check('reset_by_instruction', true);
    } catch (e) { console.log('FAIL reset_by_instruction: ' + e.message); failed++; }

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
}

main();
