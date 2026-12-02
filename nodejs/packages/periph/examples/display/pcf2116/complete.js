'use strict';
const { I2CConnection } = require('../../../src/connection/i2c');
const { PCF2116Full } = require('../../../src/chips/display/pcf2116');

const I2C_BUS  = parseInt(process.env.I2C_BUS  || '1',  10);
const I2C_ADDR = parseInt(process.env.I2C_ADDR  || '0x3A', 16);

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const connection = new I2CConnection(I2C_BUS, I2C_ADDR);
const lcd = new PCF2116Full(connection);                     // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)

(async () => {
    await lcd.configure(PCF2116Full.LAYOUT_2X24, false);     // Function set, (layout, generator=false) → void
                                                             // layouts: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24, LAYOUT_4X12
    console.log(lcd.lines, lcd.columns);                     // Current layout, (getters) → number, number
    await lcd.clear();                                       // Clear display, () → void
                                                             // fills DDRAM with spaces, cursor to home (2 ms)
    await lcd.printAt(0, 0, 'Complete example');             // Write text, (col, row, text) → void
    await lcd.setCursor(0, 1);                               // Move cursor, (col, row) → void
    await lcd.write('Cursor + blink');                       // Write text at the cursor, (text) → void
    await lcd.cursor(true, true);                            // Cursor, (on, blink=false) → void
    await sleep(2000);
    await lcd.cursor(false, false);                          // Cursor, (on, blink=false) → void

    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    const arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00];
    await lcd.createChar(0, heart);                          // Define user character, (index 0..15, rows[8]) → void
                                                             // 8 rows of 5 bits into CGRAM, address counter back to DDRAM 0
    await lcd.createChar(9, arrow);                          // Define user character, (index 0..15, rows[8]) → void
    await lcd.clear();                                       // Clear display, () → void
    await lcd.setCursor(0, 0);                               // Move cursor, (col, row) → void
    await lcd.write('I ');                                   // Write text at the cursor, (text) → void
    await lcd.writeChar(0);                                  // Write raw character code, (code) → void
    await lcd.writeChars(Buffer.from([0x20, 0x41, 0x42, 0x43, 0x20, 9])); // Write raw character codes, (codes) → void
    await sleep(2000);

    await lcd.clear();                                       // Clear display, () → void
    await lcd.setEntryMode(true, false);                     // Entry mode, (increment, shift=false) → void
    await lcd.printAt(0, 0, 'Shift display ->');             // Write text, (col, row, text) → void
    await lcd.printAt(0, 1, '0123456789ABCDEFGHIJKLMN');     // Write text, (col, row, text) → void
    await sleep(1000);
    for (let i = 0; i < 6; i++) {
        await lcd.shiftDisplay(true);                        // Shift display, (right) → void
        await sleep(300);
    }
    await lcd.home();                                        // Return home, () → void — undoes the display shift
    await lcd.shiftCursor(true);                             // Shift cursor, (right) → void
    await sleep(1000);

    await lcd.display(false);                                // Display on/off, (on) → void
    await sleep(800);
    await lcd.display(true);                                 // Display on/off, (on) → void
    await lcd.resetByInstruction();                          // Initialisation by instruction, () → void — datasheet Table 9
    const { busy, address } = await lcd.readBusy();          // Busy flag and address counter, () → {busy, address}
    console.log(busy, address);                              // needs a connection that can read

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
