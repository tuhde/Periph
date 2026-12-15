'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF2119Full } = require('../../../src/chips/display/pcf2119');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
// vlcd = 5.0 V switches the internal LCD voltage generator on; use null with an external VLCD supply
// (a board without external supply shows nothing while vlcd is null).
const lcd = new PCF2119Full(connection, 2119, 'A', 5.0);     // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=null)

(async () => {
    await lcd.configure(PCF2119Full.LAYOUT_2_LINES);          // Function set, (layout) → void

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
    const degree = [0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00];
    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    await lcd.createChar(8, degree);                          // Define user character, (index 0..15, rows[8]) → void
    await lcd.createChar(9, heart);                           // Define user character, (index 0..15, rows[8]) → void

    // --- Static title line ---
    await lcd.clear();                                        // Clear display, () → void
    await lcd.printAt(0, 0, 'Periph PCF2119');                // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (let seconds = 0; seconds < 10; seconds++) {
        await lcd.setCursor(0, 1);                            // Move cursor, (col, row) → void
        await lcd.write(`Up ${String(seconds).padStart(3)} s 21.5`); // Write text at the cursor, (text) → void
        await lcd.writeChar(8);                               // Write raw character code, (code) → void
        await lcd.write('C');                                 // Write text at the cursor, (text) → void
        await lcd.writeChar(9);                               // Write raw character code, (code) → void
        await sleep(1000);
    }

    // --- Light the first 10 icons one by one ---
    // A module without icon segments shows nothing for the icon steps.
    for (let i = 0; i < 10; i++) {
        await lcd.setIcon(i, true);                           // Icon on/off, (index 0..159, on, blink=false) → void
        await sleep(200);
    }

    // --- Let one icon blink ---
    await lcd.setIcon(3, true, true);                         // Icon on/off, (index 0..159, on, blink=false) → void
    await lcd.setIconMode(false, true, false);                // Icon control, (iconsOnly, blink=false, direct=false) → void
    await sleep(3000);
    await lcd.setIconMode(false, false, false);               // Icon control, (iconsOnly, blink=false, direct=false) → void

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (let i = 0; i < 8; i++) {
        await lcd.shiftDisplay(false);                        // Shift display, (right) → void
        await sleep(200);
    }
    for (let i = 0; i < 8; i++) {
        await lcd.shiftDisplay(true);                         // Shift display, (right) → void
        await sleep(200);
    }
    await lcd.home();                                         // Return home, () → void

    // --- Rotate by 180 degrees and back ---
    await lcd.setOrientation(true, true);                     // Mirror columns / rows, (mirrorColumns, mirrorRows) → void
    await sleep(2000);
    await lcd.setOrientation(false, false);                   // Mirror columns / rows, (mirrorColumns, mirrorRows) → void

    await lcd.clearIcons();                                   // All icons off, () → void
    await lcd.clear();                                        // Clear display, () → void
    await lcd.display(false);                                 // Display on/off, (on) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
