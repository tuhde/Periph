'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF2116Full } = require('../../../src/chips/display/pcf2116');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const lcd = new PCF2116Full(connection);                     // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)

(async () => {
    await lcd.configure(PCF2116Full.LAYOUT_2X24);            // Function set, (layout, generator=false) → void

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
    const degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00];
    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    await lcd.createChar(0, degree);                         // Define user character, (index 0..15, rows[8]) → void
    await lcd.createChar(1, heart);                          // Define user character, (index 0..15, rows[8]) → void

    // --- Static title line ---
    await lcd.clear();                                       // Clear display, () → void
    await lcd.printAt(0, 0, 'Periph PCF2116 status');        // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (let seconds = 0; seconds < 10; seconds++) {
        await lcd.setCursor(0, 1);                           // Move cursor, (col, row) → void
        await lcd.write(`Up ${String(seconds).padStart(3)} s  21.5`); // Write text at the cursor, (text) → void
        await lcd.writeChar(0);                              // Write raw character code, (code) → void
        await lcd.write('C ');                               // Write text at the cursor, (text) → void
        await lcd.writeChar(1);                              // Write raw character code, (code) → void
        await sleep(1000);
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (let i = 0; i < 8; i++) {
        await lcd.shiftDisplay(false);                       // Shift display, (right) → void
        await sleep(200);
    }
    for (let i = 0; i < 8; i++) {
        await lcd.shiftDisplay(true);                        // Shift display, (right) → void
        await sleep(200);
    }
    await lcd.home();                                        // Return home, () → void

    // --- Cursor and blink ---
    await lcd.setCursor(21, 0);                              // Move cursor, (col, row) → void
    await lcd.cursor(true, false);                           // Cursor, (on, blink=false) → void
    await sleep(1500);
    await lcd.cursor(true, true);                            // Cursor, (on, blink=false) → void
    await sleep(1500);
    await lcd.cursor(false, false);                          // Cursor, (on, blink=false) → void

    await lcd.clear();                                       // Clear display, () → void
    await lcd.display(false);                                // Display on/off, (on) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
