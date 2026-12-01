'use strict';

// Minute alarm clock: checks whether the clock survived a power failure
// (POWF) and sets it from the host time if not, prints the time every second
// for 10 s, arms an alarm for the next full minute (hours and minutes only)
// and reports it when COMP fires, then rounds the time with adjustTime and
// restarts the seconds with resetPrescaler.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8573Full } = require('periph/src/chips/rtc/pcf8573');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pad = (n) => String(n).padStart(2, '0');
const fmt = (t) => `${pad(t.month)}-${pad(t.day)} ${pad(t.hour)}:${pad(t.minute)}`;

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new PCF8573Full(connection);                                       // Create PCF8573 Full driver, (connection)
    await rtc.init();                                                              // Initialise, () → None

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    const failed = await rtc.powerFailed();                                        // Read the power-fail flag, () → bool
    console.log('power failed:', failed);
    if (failed) {
        const n = new Date();
        await rtc.setTime(n.getMonth() + 1, n.getDate(), n.getHours(), n.getMinutes());  // Set the clock, (month, day, hour, minute) → None
        console.log('clock set from the host time, flags', await rtc.readFlags()); // Read the flags byte, () → {noda, comp, powf, secLevel, minLevel}
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    for (let i = 0; i < 10; i++) {
        console.log(fmt(await rtc.getTime()));                                     // Read the clock, () → {month, day, hour, minute}
        await sleep(1000);
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    const t = await rtc.getTime();                                                 // Read the clock, () → {month, day, hour, minute}
    let minute = t.minute + 1;
    let hour = t.hour;
    if (minute === 60) { minute = 0; hour = (hour + 1) % 24; }
    await rtc.clearAlarmFlag();                                                    // Clear the alarm flag, () → None
    await rtc.setAlarm(t.month, t.day, hour, minute);                              // Set the alarm, (month, day, hour, minute) → None
    await rtc.setCompareDate(false);                                               // Select date compare, (compareDate) → None
    console.log('alarm set for', fmt(await rtc.getAlarm()));                       // Read the alarm, () → {month, day, hour, minute}

    let fired = false;
    await rtc.onInterrupt(() => { fired = true; });                                // Subscribe to alarms, (callback, intPin=null) → None
    const deadline = Date.now() + 65000;
    while (!fired && Date.now() < deadline) {
        if (await rtc.pollInterrupt()) fired = true;                               // Poll & clear COMP, () → bool
        await sleep(500);
    }
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None
    console.log(fired ? `ALARM at ${fmt(await rtc.getTime())}` : 'no alarm within 65 s');
    console.log('alarm flag now:', await rtc.alarmFlag());                         // Read the alarm flag, () → bool
    await rtc.clearAlarmFlag();                                                    // Clear the alarm flag, () → None

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    await rtc.adjustTime();                                                        // Round to the nearest minute, () → None
    await rtc.resetPrescaler();                                                    // Restart the seconds, () → None
    const after = await rtc.getTime();                                             // Read the clock, () → {month, day, hour, minute}
    console.log('after adjust:', fmt(after));

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself on
    // 28 February before midnight. Here only the current day is rewritten.
    await rtc.setDay(after.day);                                                   // Write the days counter, (day 1–31) → None
    await rtc.clearPowerFailed();                                                  // Clear the power-fail flag, () → None
    console.log('done');
    await connection.close();
})();
