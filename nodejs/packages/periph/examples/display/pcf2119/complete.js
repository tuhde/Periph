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
                                                             // layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
    console.log(lcd.rows, lcd.columns);                       // Current layout, (getters) → number, number
    await lcd.setVlcd(5.0);                                   // Character-mode LCD voltage, (volts|null) → void — 2.2 .. 6.5 V, null = generator off
    await lcd.setIconVlcd(5.0);                               // Icon-mode LCD voltage, (volts|null) → void
    await lcd.setVoltageMultiplier(4);                        // HV generator stages, (stages 2..4) → void
    await lcd.setTemperatureCoefficient(0);                   // Temperature coefficient, (level 0..3) → void
    await lcd.clear();                                        // Clear display, () → void
                                                             // fills DDRAM with spaces, cursor to home (2 ms)
    await lcd.printAt(0, 0, 'Complete example');              // Write text, (col, row, text) → void
    await lcd.setCursor(0, 1);                                // Move cursor, (col, row) → void
    await lcd.write('Cursor + blink');                        // Write text at the cursor, (text) → void
    await lcd.cursor(true, true);                             // Cursor, (on, blink=false) → void
    await sleep(2000);
    await lcd.cursor(false, false);                           // Cursor, (on, blink=false) → void

    const heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    const arrow = [0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00];
    await lcd.createChar(8, heart);                           // Define user character, (index 0..15, rows[8]) → void
                                                             // 8 rows of 5 bits into CGRAM, address counter back where it was
    await lcd.createChar(9, arrow);                           // Define user character, (index 0..15, rows[8]) → void
    await lcd.clear();                                        // Clear display, () → void
    await lcd.setCursor(0, 0);                                // Move cursor, (col, row) → void
    await lcd.write('I ');                                    // Write text at the cursor, (text) → void
    await lcd.writeChar(8);                                   // Write raw character code, (code) → void
    await lcd.writeChars(Buffer.from([0x20, 0x41, 0x42, 0x43, 0x20, 9])); // Write raw character codes, (codes) → void
    await sleep(2000);

    await lcd.clear();                                        // Clear display, () → void
    await lcd.setEntryMode(true, false);                      // Entry mode, (increment, shift=false) → void
    await lcd.printAt(0, 0, 'Shift display ->');              // Write text, (col, row, text) → void
    await lcd.printAt(0, 1, '0123456789ABCDEF');              // Write text, (col, row, text) → void
    await sleep(1000);
    for (let i = 0; i < 6; i++) {
        await lcd.shiftDisplay(true);                         // Shift display, (right) → void
        await sleep(300);
    }
    await lcd.home();                                         // Return home, () → void — undoes the display shift
    await lcd.shiftCursor(true);                              // Shift cursor, (right) → void
    await sleep(1000);

    await lcd.setIcon(0, true);                               // Icon on/off, (index 0..159, on, blink=false) → void
    await lcd.setIcon(1, true, true);                         // Icon on/off, (index 0..159, on, blink=false) → void
    await lcd.setIconMode(false, true, false);                // Icon control, (iconsOnly, blink=false, direct=false) → void
                                                             // direct = true must NOT be used with an external VLCD supply
    await sleep(1500);
    await lcd.clearIcons();                                   // All icons off, () → void
    await lcd.setOrientation(true, true);                     // Mirror columns / rows, (mirrorColumns, mirrorRows) → void
    await sleep(1000);
    await lcd.setOrientation(false, false);                   // Mirror columns / rows, (mirrorColumns, mirrorRows) → void
    await lcd.setScreen(false);                               // Split-screen column connection, (mirrored) → void

    await lcd.display(false);                                 // Display on/off, (on) → void
    await sleep(800);
    await lcd.display(true);                                  // Display on/off, (on) → void
    await lcd.resetByInstruction();                           // Re-run the initialisation sequence, () → void
    await lcd.readBusy();                                     // Busy flag and address counter, () → {busy, address} — needs a connection that can read

    await connection.close();
    console.log('===DONE: 0 passed, 0 failed===');
})();
