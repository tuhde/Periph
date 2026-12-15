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
const lcd = new ST7032Full(link);                           // Create ST7032 driver, (connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=null)

(async () => {
    await lcd.clear();                                       // Clear display, () → void
                                                             // spaces to all DDRAM, cursor to (0, 0) (2 ms)
    await lcd.printAt(0, 0, 'Complete example');             // Write text, (col, row, text) → void
                                                             // ASCII 0x20..0x7D, anything else becomes '?'
    await lcd.setCursor(0, 1);                               // Move cursor, (col, row) → void
                                                             // out-of-range positions are ignored
    await lcd.write('Cursor + blink');                       // Write text at the cursor, (text) → void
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

    await lcd.setContrast(16);                               // Contrast, (value 0..63) → void
                                                             // table 1: Power byte + Contrast low byte
    await sleep(1000);
    await lcd.setContrast(56);                               // Contrast, (value 0..63) → void
    await sleep(1000);
    await lcd.setContrast(40);                               // Contrast, (value 0..63) → void
                                                             // 40 is the 3.3 V preset
    await lcd.setBooster(true);                              // Voltage booster, (on) → void
    await lcd.setFollower(true, 4);                          // Voltage follower, (on, ratio 0..7) → void
                                                             // 1 + Rb/Ra = 2
    await lcd.setBias(false);                                // LCD bias, (quarter) → void
                                                             // false = 1/5 bias
    await lcd.setOscFrequency(4);                            // Internal oscillator, (value 0..7) → void
                                                             // 4 = 183 Hz frame frequency (reset value)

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
    await lcd.returnHome();                                  // Return home, () → void

    await lcd.setEntryMode(false, false);                    // Entry mode, (increment, shift=false) → void
                                                             // the cursor now moves left after each character
    await lcd.printAt(15, 1, 'desrever');                    // Write text, (col, row, text) → void
    await lcd.setEntryMode(true, false);                     // Entry mode, (increment, shift=false) → void
    await sleep(2000);

    await lcd.clear();                                       // Clear display, () → void
    await lcd.printAt(0, 0, 'Double height');                // Write text, (col, row, text) → void
    await lcd.setDoubleHeight(true);                         // Double height, (on) → void
                                                             // one line of 16 characters, only row 0 addressable
    await sleep(2000);
    await lcd.setDoubleHeight(false);                        // Double height, (on) → void

    await lcd.icon(true);                                    // ICON display, (on) → void
                                                             // the reference module has no icons
    await lcd.writeIcon(0, 0x10);                            // Write ICON RAM, (address 0..15, value) → void
    await lcd.icon(false);                                   // ICON display, (on) → void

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

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
