'use strict';
// Blank or solid display? Check contrast (setContrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
const { I2CConnection } = require('../../../src/connection/i2c');
const { I2CCharLcdConnection } = require('../../../src/connection/charlcd_i2c');
const { ST7032Full } = require('../../../src/chips/display/st7032');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR || '0x3E', 16);

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const link = new I2CCharLcdConnection(connection);           // Create I2C character LCD link, (connection)
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
// Two-row status display on a 2 x 16 I2C module (Newhaven NHD-C0216CiZ, 3.3 V).
const lcd = new ST7032Full(link);                           // Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=null)

(async () => {
    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress bar
    // can grow one pixel column at a time.
    for (let index = 0; index < 5; index++) {
        const pattern = (0x1F << (4 - index)) & 0x1F;
        await lcd.createChar(index, Array(8).fill(pattern)); // Define user character, (index 0..7, rows[8]) → void
    }

    // --- Title ---
    await lcd.printAt(0, 0, 'Periph ST7032');                // Write text, (col, row, text) → void

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for (let step = 0; step <= 80; step++) {
        await lcd.setCursor(0, 1);                           // Move cursor, (col, row) → void
        for (let i = 0; i < Math.floor(step / 5); i++) await lcd.writeChar(4); // Write raw character code, (code) → void
        if (step % 5) await lcd.writeChar(step % 5 - 1);     // Write raw character code, (code) → void
        await sleep(100);
    }

    // --- Contrast sweep ---
    for (let c = 24; c <= 56; c++) {
        await lcd.setContrast(c);                            // Contrast, (value 0..63) → void
        await sleep(80);
    }
    await lcd.setContrast(40);                               // Contrast, (value 0..63) → void

    // --- Marquee: shift the whole display ---
    await lcd.printAt(0, 1, 'Shifted display ');             // Write text, (col, row, text) → void
    for (let i = 0; i < 8; i++) {
        await lcd.shiftDisplay(true);                        // Shift display, (right) → void
        await sleep(250);
    }
    await lcd.returnHome();                                  // Return home, () → void

    // --- Double-height message ---
    await lcd.clear();                                       // Clear display, () → void
    await lcd.setDoubleHeight(true);                         // Double height, (on) → void
    await lcd.printAt(0, 0, 'Periph ST7032');                // Write text, (col, row, text) → void
    await sleep(3000);
    await lcd.setDoubleHeight(false);                        // Double height, (on) → void
    await lcd.clear();                                       // Clear display, () → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
