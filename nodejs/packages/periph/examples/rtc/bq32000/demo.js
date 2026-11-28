'use strict';

// Demo for the BQ32000 — a backup clock that keeps time without main power.
//
// Checks the oscillator-fail flag and seeds the clock from the host time on first use, prints
// the time for 10 s, trims the oscillator by +12.2 ppm, outputs the 1 Hz calibration signal on
// IRQ for 5 s, and invites you to pull VCC to watch the clock keep running from the backup
// supply. Pass --supercap to enable the trickle charger (only with a supercap).

const { I2CConnection } = require('periph/src/connection/i2c');
const { BQ32000Full } = require('periph/src/chips/rtc/bq32000');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pad = (n) => String(n).padStart(2, '0');
const SUPERCAP = process.argv.includes('--supercap');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new BQ32000Full(connection);                                       // Create BQ32000 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None

    const show = async () => {
        const dt = await rtc.getDatetime();                                        // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
        console.log(`${dt.year}-${pad(dt.month)}-${pad(dt.day)} ${pad(dt.hour)}:${pad(dt.minute)}:${pad(dt.second)}`);
    };

    // --- Is the stored time valid? ---
    // OF is always set after the very first power-up and after any oscillator dropout. Then the
    // oscillator is force-started (STOP 1 → 0) and the clock seeded from the host time;
    // setDatetime also clears OF.
    const failed = await rtc.oscillatorFailed();                                   // Query oscillator-fail flag, () → bool
    console.log('oscillatorFailed:', failed);
    if (failed) {
        await rtc.stopOscillator();                                                // Stop the oscillator, () → None
        await rtc.startOscillator();                                               // Start the oscillator, () → None
        const t = new Date();
        await rtc.setDatetime(t.getFullYear(), t.getMonth() + 1, t.getDate(), t.getDay(), // Set the calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → None
            t.getHours(), t.getMinutes(), t.getSeconds());
        console.log('clock seeded from host time');
    }

    // --- Watch it tick ---
    for (let i = 0; i < 10; i++) {
        await show();
        await sleep(1000);
    }

    // --- Trim the crystal ---
    // +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm). Verify the
    // direction with a frequency counter on the 1 Hz output.
    await rtc.setCalibration(12.2);                                                // Set calibration, (ppm −126.5…+63.5) → None
    console.log(`calibration: ${(await rtc.getCalibration()).toFixed(2)} ppm`);    // Read calibration, () → ppm

    // --- 1 Hz calibration signal on IRQ for 5 s ---
    // Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz output includes the
    // ppm adjustment; 512 Hz would not.
    await rtc.setCalibrationOutput(1);                                             // Output test signal on IRQ, (hz 512|1|null) → None
    await sleep(5000);
    await rtc.setCalibrationOutput(null);                                          // Turn the test signal off, (null) → None

    // --- Optional: charge a supercap ---
    if (SUPERCAP) {
        await rtc.enableTrickleCharge();                                           // Enable trickle charger, (fetBypass=false) → None
        console.log('trickle charger enabled (supercap)');
    }

    // --- Backup switchover ---
    // Manual step: disconnect VCC for a few seconds while VBACK (coin cell or supercap) stays
    // connected, then reconnect it. The clock keeps running; wait > 1 s after VCC returns before
    // trusting the registers.
    console.log('disconnect VCC briefly now, then reconnect it ...');
    await sleep(16100);
    await show();

    await connection.close();
})();
