'use strict';
// Demo example for the PCF8577C — segment walk with bank flip.
// Segment walk with bank flip: lights S1…S32 one at a time, prepares a second image in bank B and
// flips between the banks every 500 ms, then walks S1…S32 on both backplanes in duplex mode and clears the display.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8577CFull } = require('periph/src/chips/display/pcf8577c');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, PCF8577CFull.I2C_ADDRESS);
    const lcd = new PCF8577CFull(connection);                                    // Create PCF8577C driver, (connection)
    await lcd.init();                                                  // Initialise, () → void

    // --- Segment walk: light S1…S32 one at a time ---
    // Each single-segment update changes the shadow copy and sends one 5-byte transaction.
    for (let s = 1; s <= 32; s++) {
        await lcd.setSegment(s, true);      // Set segment, (segment 1–32, on=true) → void
        await sleep(50);
    }
    await lcd.clear();                      // Clear display, () → void

    // --- Two images, flipped with the BANK bit ---
    // Direct drive keeps two complete images (bank A = even, bank B = odd registers).
    // Loading a bank does not change what is shown; flipping to it sends only the
    // control byte, so the flip costs a single byte on the bus.
    await lcd.writeSegments(0x55555555);    // Write all segments, (bits 32-bit mask) → void
    await lcd.writeBank(1, 0x2AAAAAAA);     // Load a display memory, (bank 0/1, bits 32-bit mask) → void
    for (let i = 0; i <= 5; i++) {
        await lcd.showBank(i % 2);          // Display a bank, (bank 0/1) → void
        await sleep(500);
    }
    await lcd.showBank(0);                  // Display a bank, (bank 0/1) → void
    await lcd.clear();                      // Clear display, () → void

    // --- Duplex: walk S1…S32 on BP1, then on BP2 ---
    // Duplex drive doubles the capacity to 64 segments; even registers drive BP1, odd BP2.
    // The register layout is the same, so the data written above is still in place.
    await lcd.setMode(true);                // Select drive mode, (duplex) → void
    for (let s = 1; s <= 32; s++) {
        await lcd.setSegmentDuplex(s, 1, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
        await sleep(50);
        await lcd.setSegmentDuplex(s, 1, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
    }
    for (let s = 1; s <= 32; s++) {
        await lcd.setSegmentDuplex(s, 2, true);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
        await sleep(50);
        await lcd.setSegmentDuplex(s, 2, false);  // Set duplex segment, (segment 1–32, backplane 1/2, on=true) → void
    }

    // --- Finish: blank both backplanes, back to direct drive ---
    await lcd.writeDuplex(0, 0);            // Write both backplanes, (bp1 mask, bp2 mask) → void
    await lcd.setMode(false);               // Select drive mode, (duplex) → void
    await lcd.clear();                      // Clear display, () → void

    await connection.close();
})();
