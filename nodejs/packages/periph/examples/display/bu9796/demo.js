'use strict';

// Segment tester: lights every segment one by one (all SEG × COM, 100 ms
// each), flashes all pixels on and off, sweeps the contrast through EVR
// 0–31, steps through the 80/71/64/50 Hz frame rates, toggles line/frame
// inversion, prints REG1 and REG2 after each change and finishes with the
// display off.

const { I2CConnection } = require('periph/src/connection/i2c');
const { BU9796Full } = require('periph/src/chips/display/bu9796');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const hex = (v) => `0x${v.toString(16).toUpperCase().padStart(2, '0')}`;

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, BU9796Full.I2C_ADDRESS);
    const lcd = new BU9796Full(connection);                                        // Create BU9796 Full driver, (connection)
    await lcd.init();                                                              // Run start sequence, () → void

    const showRegisters = async (label) => {
        const reg1 = await lcd.readRegister(1);                                    // Read register, (which 1–2) → number
        const reg2 = await lcd.readRegister(2);                                    // Read register, (which 1–2) → number
        console.log(`${label.padEnd(16)} REG1=${hex(reg1)} REG2=${hex(reg2)}`);
    };

    // --- Walk every segment ---
    // Each SEG × COM crossing is one bit of the 15-byte RAM; lighting them one
    // at a time shows which glass segment hangs on which driver pin.
    for (let seg = 0; seg < BU9796Full.SEGMENTS; seg++) {
        for (let com = 0; com < BU9796Full.COMMONS; com++) {
            await lcd.setSegment(seg, com, true);                                  // Set one segment, (seg 0–14, com 0–7, on bool) → void
            await sleep(100);
            await lcd.setSegment(seg, com, false);                                 // Clear one segment, (seg 0–14, com 0–7, on bool) → void
        }
    }
    await showRegisters('after walk');

    // --- All pixels on / off ---
    // APCTL overrides the RAM without touching it.
    await lcd.allPixels('on');                                                     // All-pixel mode, (mode 'normal'/'on'/'off') → void
    await sleep(1000);
    await lcd.allPixels('off');                                                    // All-pixel mode, (mode 'normal'/'on'/'off') → void
    await sleep(1000);
    await lcd.allPixels('on');                                                     // All-pixel mode, (mode 'normal'/'on'/'off') → void
    await showRegisters('all pixels on');

    // --- Contrast sweep ---
    // EVR 0 drives V0 = VLCD; each step lowers V0 towards 0.49 × VLCD.
    for (let evr = 0; evr < 32; evr++) {
        await lcd.setContrast(evr);                                                // Set EVR, (evr 0–31) → void
        await sleep(100);
    }
    await lcd.setContrast(0);                                                      // Set EVR, (evr 0–31) → void
    await showRegisters('contrast 0');

    // --- Frame frequencies ---
    // Lower frame rates save power but may flicker.
    for (const hz of [80, 71, 64, 50]) {
        await lcd.setFrameRate(hz);                                                // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void
        await sleep(1000);
        await showRegisters(`${hz} Hz`);
    }
    await lcd.setFrameRate(80);                                                    // Set frame frequency, (hz 80/71/64/50/233/197/160/122) → void

    // --- Inversion mode ---
    await lcd.setInversion(true);                                                  // Set drive waveform, (line bool) → void
    await showRegisters('line inversion');
    await sleep(1000);
    await lcd.setInversion(false);                                                 // Set drive waveform, (line bool) → void
    await showRegisters('frame inversion');

    await lcd.allPixels('normal');                                                 // All-pixel mode, (mode 'normal'/'on'/'off') → void
    await lcd.displayOff();                                                        // Display off, () → void
    await showRegisters('display off');

    await connection.close();
})();
