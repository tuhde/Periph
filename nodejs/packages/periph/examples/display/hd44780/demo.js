'use strict';
// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF8574CharLcdConnection } = require('../../../src/connection/charlcd_pcf8574');
const { HD44780Full } = require('../../../src/chips/display/hd44780');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x27', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const link = new PCF8574CharLcdConnection(connection);       // Create backpack link, (connection, pins={rs:0, rw:1, e:2, backlight:3, d4..d7:4..7})
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
// Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the backpack:
//   new I2CCharLcdConnection(connection)                    AiP31068 0x3E / RW1063 0x3C..0x3F
//   new ParallelCharLcdConnection({ rs, e, d4, d5, d6, d7 })  4-bit GPIO, R/W tied to GND
const lcd = new HD44780Full(link);                           // Create HD44780 driver, (connection, columns=16, rows=2, rom='A00', tallFont=false)

(async () => {
    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
    // can grow one pixel column at a time.
    for (let index = 0; index < 5; index++) {
        const pattern = (0x1F << (4 - index)) & 0x1F;
        await lcd.createChar(index, Array(8).fill(pattern)); // Define user character, (index 0..7, rows[8]) → void
    }

    // --- Title ---
    // The degree, ohm and micro signs prove that the ROM variant matches the module.
    await lcd.printAt(0, 0, 'Status 25°C Ω µ');              // Write text, (col, row, text) → void

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for (let step = 0; step <= 80; step++) {
        await lcd.setCursor(0, 1);                           // Move cursor, (col, row) → void
        for (let i = 0; i < Math.floor(step / 5); i++) await lcd.writeChar(4); // Write raw character code, (code) → void
        if (step % 5) await lcd.writeChar(step % 5 - 1);     // Write raw character code, (code) → void
        await sleep(100);
    }

    // --- Scroll the title away and switch the backlight off ---
    for (let i = 0; i < 16; i++) {
        await lcd.shiftDisplay(false);                       // Shift display, (right) → void
        await sleep(200);
    }
    await lcd.clear();                                       // Clear display, () → void
    await lcd.backlight(false);                              // Backlight, (on) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
