'use strict';
// Complete example for the PCF8577C — every API method once.
// Calls every PCF8577CFull method once.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8577CFull } = require('periph/src/chips/display/pcf8577c');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8577CFull.I2C_ADDRESS);
    const lcd = new PCF8577CFull(connection);                                    // Create PCF8577C driver, (connection)
    await lcd.init();                                                  // Initialise, () → void
                                                                   // direct drive, bank A, all 32 segments off
    await lcd.writeSegments(0x0000FFFF);    // Write all segments, (bits 32-bit mask) → void
                                            // S1–S16 on, S17–S32 off, one transaction
    await sleep(1000);
    await lcd.setSegment(1, false);         // Set segment, (segment 1–32, on=true) → void
                                            // S1 off, the shadow copy keeps the other 15
    await lcd.setSegment(32, true);         // Set segment, (segment 1–32, on=true) → void
                                            // S32 on
    await sleep(1000);
    await lcd.writeRaw([0x7F, 0x00, 0x70, 0x00]);  // Write raw bank-A bytes, (data 1–4 bytes) → void
                                                   // registers 0–3: S1–S7, none, S21–S23, none
    await sleep(1000);
    await lcd.clear();                      // Clear display, () → void
                                            // all 32 segments off
    await lcd.writeBank(1, 0x55555555);     // Load a display memory, (bank 0/1, bits 32-bit mask) → void
                                            // fills bank B while bank A stays displayed
    await lcd.showBank(1);                  // Display a bank, (bank 0/1) → void
                                            // control byte only: flips to bank B, data untouched
    await sleep(1000);
    await lcd.showBank(0);                  // Display a bank, (bank 0/1) → void
                                            // back to bank A (blank)
    await lcd.setMode(true);                // Select drive mode, (duplex) → void
                                            // duplex: 64 segments on BP1 + BP2
    await lcd.writeDuplex(0x0000FFFF, 0x7FFF0000);  // Write both backplanes, (bp1 mask, bp2 mask) → void
                                                    // one 8-byte transaction, SBV advances by 1
    await lcd.setSegmentDuplex(1, 2, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
                                             // S1 on BP2
    await sleep(1000);
    await lcd.setMode(false);               // Select drive mode, (duplex) → void
                                            // back to direct drive
    await lcd.setSubaddress(0);             // Select cascade device, (subaddress 0–7) → void
                                            // V5:V3 of the next control bytes; no bus access
    await lcd.writeRawAt(0, [0x0F, 0x00, 0x70, 0x00]);  // Write at a segment byte vector, (sbv 0–63, data) → void
                                                        // SBV 0 = device 0, register 0; +2 per byte in direct drive
    await lcd.outputExpander(0x0000000F);   // Use outputs as expander, (bits 32-bit mask) → void
                                            // S1–S4 driven, same as write_segments
    await sleep(1000);
    await lcd.clear();                      // Clear display, () → void
                                            // all 32 segments off

    await connection.close();
})();
