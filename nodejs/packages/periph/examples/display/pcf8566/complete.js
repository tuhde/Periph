'use strict';
// Complete example for the PCF8566 — every API method once.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8566Full } = require('periph/src/chips/display/pcf8566');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8566Full.I2C_ADDRESS);
    const SEG = PCF8566Full.SEVEN_SEG;
    const lcd = new PCF8566Full(connection);                                       // Create PCF8566 driver, (connection)
                                                                                   // no bus access until init()
    await lcd.init();                                                              // Initialise, () → void
                                                                                   // 1:4 mux, 1/3 bias, display on, RAM cleared
    await lcd.setDigit7seg(0, SEG[1] | PCF8566Full.SEG_DP);                        // Write one digit, (position 0–11, segments) → void
                                                                                   // "1." at RAM column 0 (two columns per digit)
    await lcd.writeRaw(2, [SEG[2], SEG[3]]);                                       // Write raw display data, (address 0–23, data) → void
                                                                                   // "23" at columns 2–5, one byte per digit in 1:4 mode
    await sleep(1000);
    await lcd.disable();                                                           // Disable the display, () → void
                                                                                   // blanks the panel, RAM is kept
    await sleep(1000);
    await lcd.enable();                                                            // Enable the display, () → void
                                                                                   // shows the RAM contents again
    await lcd.setBlink(PCF8566Full.BLINK_2_HZ);                                    // Set blinking, (frequency 0–3, alternateBank=false) → void
                                                                                   // blinks the whole display at about 2 Hz
    await sleep(2000);
    await lcd.setBlink(PCF8566Full.BLINK_OFF);                                     // Set blinking, (frequency 0–3, alternateBank=false) → void
                                                                                   // stops blinking
    await lcd.setPowerSaving(true);                                                // Set power-saving mode, (on) → void
                                                                                   // LP = 1: lower current, needs the slower clock
    await lcd.setPowerSaving(false);                                               // Set power-saving mode, (on) → void
                                                                                   // back to normal mode
    await lcd.deviceSelect(0);                                                     // Select device, (subaddress 0–7) → void
                                                                                   // subaddress counter for cascaded drivers
    await lcd.setMode(1, PCF8566Full.BIAS_1_2);                                    // Set drive mode, (backplanes 1–4, bias=0) → void
                                                                                   // static drive, 1/2 bias; E and LP are kept
    console.log('columns per byte:', lcd.columnsPerByte());                       // Columns per data byte, () → number
                                                                                   // 8 in static mode
    await lcd.setBank(1, 0);                                                       // Select RAM banks, (inputBank 0/1, outputBank 0/1) → void
                                                                                   // write to bank 1 while bank 0 stays displayed
    await lcd.setBank(0, 0);                                                       // Select RAM banks, (inputBank 0/1, outputBank 0/1) → void
                                                                                   // write to and display bank 0
    await lcd.setMode(4, PCF8566Full.BIAS_1_3);                                    // Set drive mode, (backplanes 1–4, bias=0) → void
                                                                                   // back to 1:4 multiplex, 1/3 bias
    await lcd.clear();                                                             // Clear the display RAM, () → void
                                                                                   // zero bytes over all 24 columns
    await connection.close();
})();
