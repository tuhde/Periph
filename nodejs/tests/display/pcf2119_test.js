'use strict';
const { I2CConnection } = require('../../packages/periph/src/connection/i2c');
const { PCF2119Minimal, PCF2119Full } = require('../../packages/periph/src/chips/display/pcf2119');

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
        const lcd = new PCF2119Minimal(connection, 2119, 'A', 5.0);
        await lcd.clear();
        await lcd.printAt(0, 0, 'PCF2119 test');
        await lcd.setCursor(30, 5); // out of range, ignored
        await lcd.write('café'); // non-ASCII becomes '?'
        await lcd.writeChar(0x41);
        await lcd.home();
        check('minimal', true);
    } catch (e) { console.log('FAIL minimal: ' + e.message); failed++; }

    const full = new PCF2119Full(connection, 2119, 'A', 5.0);
    try {
        await full.configure(PCF2119Full.LAYOUT_2_LINES);
        check('configure', full.rows === 2 && full.columns === 16);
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
        await full.createChar(8, [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00]);
        await full.createChar(9, [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00]);
        await full.writeChars(Buffer.from([8, 9]));
        check('custom_chars', true);
    } catch (e) { console.log('FAIL custom_chars: ' + e.message); failed++; }

    try {
        await full.setVlcd(5.0);
        await full.setIconVlcd(5.0);
        await full.setVoltageMultiplier(4);
        await full.setTemperatureCoefficient(0);
        await full.setOrientation(true, true);
        await full.setOrientation(false, false);
        await full.setScreen(false);
        check('voltage_orientation', true);
    } catch (e) { console.log('FAIL voltage_orientation: ' + e.message); failed++; }

    try {
        await full.setIcon(0, true);
        await full.setIcon(1, true, true);
        await full.setIconMode(false, true, false);
        await full.setIconMode(false, false, false);
        await full.clearIcons();
        check('icons', true);
    } catch (e) { console.log('FAIL icons: ' + e.message); failed++; }

    try {
        await full.resetByInstruction();
        check('reset_by_instruction', true);
    } catch (e) { console.log('FAIL reset_by_instruction: ' + e.message); failed++; }

    await connection.close();
    console.log(`===DONE: ${passed} passed, ${failed} failed===`);
}

main();
