'use strict';

// Demo for the DS1307 — a battery-backed clock with a scratch-pad RAM.
//
// Checks whether the clock holds a valid time and sets a fixed date and time if it was halted,
// prints the time every second for 10 s, switches to 12-hour mode and back, halts and restarts
// the oscillator, outputs a 1 Hz square wave and then a static high/low level on SQW/OUT,
// stores a short message in the battery-backed RAM and reads it back, and finally invites you
// to cycle the main supply to see that time and RAM survive on the backup cell (skipped unless
// --battery is passed).

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1307Full } = require('periph/src/chips/rtc/ds1307');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pad = (n) => String(n).padStart(2, '0');
const hex = (n) => `0x${n.toString(16).toUpperCase().padStart(2, '0')}`;
const BATTERY = process.argv.includes('--battery');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new DS1307Full(connection);                                        // Create DS1307 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None

    const show = async () => {
        const dt = await rtc.getDatetime();                                        // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
        console.log(`${dt.year}-${pad(dt.month)}-${pad(dt.day)} ${pad(dt.hour)}:${pad(dt.minute)}:${pad(dt.second)}`);
    };

    // --- Is the stored time valid? ---
    // A fresh chip (or one whose backup cell was missing) powers up with CH = 1: the oscillator
    // is stopped and the time is meaningless. setDatetime writes all seven registers in one
    // transaction and clears CH, starting the clock.
    if (!(await rtc.valid())) {                                                    // Query time validity, () → bool
        await rtc.setDatetime(2026, 11, 29, 7, 12, 0, 0);                          // Set the calendar clock, (year, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → None
        console.log('clock was halted: set to 2026-11-29 12:00:00');
    }
    console.log('running:', await rtc.isRunning());                               // Query oscillator, () → bool

    // --- Watch it tick ---
    for (let i = 0; i < 10; i++) {
        await show();
        await sleep(1000);
    }

    // --- 12-hour mode ---
    // The chip can count in 12-hour AM/PM format; the driver still returns 0–23, so only the
    // raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
    await rtc.setHourMode(true);                                                   // Select 12/24-hour mode, (hour12) → None
    console.log('12-hour mode, time', await rtc.getTime());                        // Read the time, () → {hour, minute, second}
    await rtc.setHourMode(false);                                                  // Back to 24-hour mode, (hour12) → None

    // --- Halt and restart ---
    // While halted (CH = 1) the time stands still and the backup current drops.
    await rtc.halt();                                                              // Stop the oscillator, () → None
    const before = await rtc.getTime();
    await sleep(2000);
    console.log('halted for 2 s:', before, '->', await rtc.getTime());
    await rtc.start();                                                             // Start the oscillator, () → None

    // --- Correct the time and date separately ---
    const now = await rtc.getTime();
    await rtc.setTime(now.hour, now.minute, 0);                                    // Set the time, (hour, minute, second) → None
    await rtc.setDate(2026, 11, 29, 7);                                            // Set the date, (year, month, day, weekday) → None
    console.log('date:', await rtc.getDate());                                     // Read the date, () → {year, month, day, weekday}

    // --- SQW/OUT ---
    // Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At 1 Hz the LED
    // blinks; the clock registers update on its falling edge.
    await rtc.setSquareWave(1);                                                    // Enable square wave, (frequencyHz 1|4096|8192|32768|null) → None
    console.log('1 Hz square wave for 5 s, CONTROL =', hex(await rtc.getControl())); // Read CONTROL, () → int
    await sleep(5000);
    await rtc.setOutput(false);                                                    // Drive SQW/OUT as a level, (level) → None
    console.log('static low for 2 s');
    await sleep(2000);
    await rtc.setOutput(true);
    console.log('static high (released), CONTROL =', hex(await rtc.getControl()));

    // --- Battery-backed RAM ---
    // 56 bytes survive a power loss as long as the backup cell is fitted.
    await rtc.writeRam(0, Buffer.from('hello DS1307'));                            // Write battery-backed RAM, (address 0–55, data) → None
    console.log('RAM:', (await rtc.readRam(0, 12)).toString());                    // Read battery-backed RAM, (address 0–55, length) → Buffer

    // --- Power cycle (only with a backup cell) ---
    // Manual step: remove the 5 V supply for a few seconds while the 3 V cell on VBAT stays
    // connected, then restore it. Time keeps running and the RAM keeps the message.
    if (BATTERY) {
        console.log('remove VCC briefly now, then restore it ...');
        await sleep(15000);
        await show();
        console.log('RAM after power cycle:', (await rtc.readRam(0, 12)).toString());
    }

    await connection.close();
})();
