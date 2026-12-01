'use strict';

// Exercises every public method of the BU9796 Full driver: shadow-RAM
// segments, raw display data, contrast, duty, frame frequency, inversion,
// all-pixel mode, register read-back, software reset and display on/off.

const { I2CConnection } = require('periph/src/connection/i2c');
const { BU9796Full } = require('periph/src/chips/display/bu9796');

const hex = (v) => `0x${v.toString(16).toUpperCase().padStart(2, '0')}`;

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, BU9796Full.I2C_ADDRESS);
    const lcd = new BU9796Full(connection);                                        // Create BU9796 Full driver, (connection)
    await lcd.init();                                                              // Run start sequence, () → void
                                                                                   // reset, 80 Hz, EVR 0, 1/8 duty, RAM cleared, display on

    await lcd.setSegment(3, 5);                                                    // Set one segment, (seg 0–14, com 0–7, on bool) → void
                                                                                   // updates the shadow RAM and writes that column
    console.log('pixel 3/5:', lcd.getPixel(3, 5));                                 // Read shadow pixel, (seg 0–14, com 0–7) → bool
                                                                                   // no bus access
    await lcd.writeRaw(0, [0xFF, 0x81, 0x42]);                                     // Write display data, (address 0–14, data bytes) → void
                                                                                   // bit n = COMn; also copied into the shadow RAM
    await lcd.update();                                                            // Write whole shadow RAM, () → void
                                                                                   // one transaction of 15 bytes
    await lcd.clear();                                                             // Clear all segments, () → void
    await lcd.setContrast(10);                                                     // Set EVR, (evr 0–31) → void
                                                                                   // V0 = 0.75 × VLCD at EVR 10
    await lcd.setDuty(true);                                                       // Set duty, (duty8 bool) → void
                                                                                   // true = 1/8 duty + 1/4 bias, false = 1/4 duty + 1/3 bias
    await lcd.setFrameRate(71);                                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void
                                                                                   // DISCTL plus the MODESET 200 Hz-mode bit
    await lcd.setInversion(true);                                                  // Set drive waveform, (line bool) → void
                                                                                   // true = line inversion, false = frame inversion
    await lcd.allPixels('on');                                                     // All-pixel mode, (mode 'normal'/'on'/'off') → void
    await lcd.allPixels('normal');                                                 // All-pixel mode, (mode 'normal'/'on'/'off') → void
                                                                                   // back to showing the RAM
    console.log('REG1:', hex(await lcd.readRegister(1)));                          // Read register, (which 1–2) → number
    console.log('REG2:', hex(await lcd.readRegister(2)));                          // Read register, (which 1–2) → number
                                                                                   // REG2 bit 2 = display on
    await lcd.softwareReset();                                                     // Software reset, () → void
                                                                                   // display off, defaults restored, RAM kept
    await lcd.update();                                                            // Write whole shadow RAM, () → void
    await lcd.displayOn();                                                         // Display on, () → void
                                                                                   // waits two frames before returning
    await lcd.displayOff();                                                        // Display off, () → void
    console.log('done');

    await connection.close();
})();
