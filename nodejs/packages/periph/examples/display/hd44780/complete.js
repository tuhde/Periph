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
// Other links:
//   new I2CCharLcdConnection(connection)                    AiP31068 0x3E / RW1063 0x3C..0x3F
//   new ParallelCharLcdConnection({ rs, e, d4, d5, d6, d7 })  4-bit GPIO, R/W tied to GND
const lcd = new HD44780Full(link);                           // Create HD44780 driver, (connection, columns=16, rows=2, rom='A00', tallFont=false)

(async () => {
    await lcd.clear();                                       // Clear display, () → void
                                                             // spaces to all DDRAM, cursor to (0, 0) (5 ms)
    await lcd.printAt(0, 0, 'Complete example');             // Write text, (col, row, text) → void
                                                             // mapped to the ROM variant, one cell per code point
    await lcd.setCursor(0, 1);                               // Move cursor, (col, row) → void
                                                             // out-of-range positions are ignored
    await lcd.write('21°C 4.7µF');                           // Write text at the cursor, (text) → void
                                                             // degree and micro signs exist in the A00 ROM
    await lcd.writeChar(0xF4);                               // Write raw character code, (code) → void
                                                             // 0xF4 is the ohm sign in A00
    await sleep(2000);

    await lcd.cursor(true, true);                            // Cursor, (on, blink=false) → void
                                                             // underline cursor plus blinking block
    await sleep(2000);
    await lcd.cursor(false);                                 // Cursor, (on, blink=false) → void

    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    await lcd.createChar(0, heart);                          // Define user character, (index 0..7, rows[8]) → void
                                                             // 8 rows of 5 bits into CGRAM, DDRAM address restored
    await lcd.clear();                                       // Clear display, () → void
    await lcd.write('I ');                                   // Write text at the cursor, (text) → void
    await lcd.writeChar(0);                                  // Write raw character code, (code) → void
                                                             // codes 0..7 show the CGRAM characters
    await sleep(2000);

    await lcd.home();                                        // Return home, () → void
                                                             // address 0 and display shift undone, DDRAM kept
    await lcd.shiftCursor(true);                             // Move cursor, (right) → void
                                                             // one cell without writing
    await lcd.setDdramAddress(16);                           // Raw DDRAM address, (address 0x00..0x7F) → void
                                                             // first cell right of the visible window
    await lcd.write('hidden text');                          // Write text at the cursor, (text) → void
    for (let i = 0; i < 16; i++) {
        await lcd.shiftDisplay(false);                       // Shift display, (right) → void
                                                             // scrolls every row, DDRAM unchanged
        await sleep(200);
    }
    await lcd.home();                                        // Return home, () → void

    await lcd.setEntryMode(false, false);                    // Entry mode, (increment, shift) → void
                                                             // the cursor now moves left after each character
    await lcd.printAt(15, 1, 'desrever');                    // Write text, (col, row, text) → void
    await lcd.setEntryMode(true, false);                     // Entry mode, (increment, shift) → void
    await sleep(2000);

    await lcd.sendCommand(0x0C);                             // Raw instruction, (value) → void
                                                             // display on, cursor off; bypasses address tracking
    await lcd.setCursor(0, 0);                               // Move cursor, (col, row) → void
    await lcd.sendData(0x2A);                                // Raw data byte, (value) → void
                                                             // writes '*' at the cursor
    await sleep(1000);

    await lcd.display(false);                                // Display on/off, (on) → void
                                                             // DDRAM content is kept
    await sleep(800);
    await lcd.display(true);                                 // Display on/off, (on) → void
    await lcd.backlight(false);                              // Backlight, (on) → void
    await sleep(800);
    await lcd.backlight(true);                               // Backlight, (on) → void

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
