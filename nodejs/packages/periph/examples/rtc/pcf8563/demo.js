'use strict';

// Alarm clock: checks whether the clock survived (voltage-low flag), sets it
// from the host time if not, prints the time for 10 s, arms an alarm for the
// next full minute and reports it through the INT callback, runs a 3 s
// one-shot countdown, then puts a 1 Hz square wave on CLKOUT for a few seconds.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8563Full } = require('periph/src/chips/rtc/pcf8563');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const pad = (n) => String(n).padStart(2, '0');
const fmt = (dt) => `${dt.year}-${pad(dt.month)}-${pad(dt.day)} ${pad(dt.hour)}:${pad(dt.minute)}:${pad(dt.second)}`;

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x51);
    const rtc = new PCF8563Full(connection);                                       // Create PCF8563 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None

    // --- Has the clock kept time? ---
    // VL is set at power-up and whenever VDD dropped below the low-voltage
    // threshold; the time can only be trusted again after it has been set.
    const valid = await rtc.clockValid();                                          // Query clock integrity, () → bool
    console.log('clock valid:', valid);
    if (!valid) {
        const n = new Date();
        await rtc.setDatetime(n.getFullYear(), n.getMonth() + 1, n.getDate(), n.getDay(),
            n.getHours(), n.getMinutes(), n.getSeconds());                         // Set the calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → None
        console.log('clock set from the host time');
    }

    // --- Show the time ---
    for (let i = 0; i < 10; i++) {
        console.log(fmt(await rtc.getDatetime()));                                 // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
        await sleep(1000);
    }

    // --- Alarm at the next full minute ---
    // The alarm has minute resolution: matching on the minute alone fires
    // once the seconds roll over to 00.
    let events = 0;
    await rtc.onInterrupt((flags) => { events |= flags; });                        // Subscribe to interrupts, (callback, intPin=null) → None
    const now = await rtc.getDatetime();                                           // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
    const nextMinute = (now.minute + 1) % 60;
    await rtc.setAlarm({ minute: nextMinute });                                    // Configure alarm, ({minute, hour, day, weekday}) → None
    await rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM);                           // Enable sources, (source) → None
    console.log('alarm set for minute', nextMinute);
    const alarmDeadline = Date.now() + 65000;
    while (!(events & PCF8563Full.SOURCE_ALARM) && Date.now() < alarmDeadline) await sleep(200);
    console.log('ALARM at', fmt(await rtc.getDatetime()));                         // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
    await rtc.disableAlarm();                                                      // Disable alarm, () → None

    // --- 3 s one-shot countdown ---
    // The timer reloads automatically; stop it after the first TF to make it
    // one-shot.
    events = 0;
    await rtc.configureTimer(3, '1hz');                                            // Start countdown timer, (value 1–255, source, pulsed=false) → None
    await rtc.enableInterrupt(PCF8563Full.SOURCE_TIMER);                           // Enable sources, (source) → None
    const start = Date.now();
    while (!(events & PCF8563Full.SOURCE_TIMER) && Date.now() - start < 5000) await sleep(100);
    console.log(`timer expired after ${Date.now() - start} ms`);
    await rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER);  // Disable sources, (source) → None
    await rtc.disableTimer();                                                      // Stop timer, () → None
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    // --- 1 Hz on CLKOUT, then off ---
    // Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
    await rtc.setClockOutput(1);                                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → None
    console.log('CLKOUT 1 Hz for 5 s');
    await sleep(5000);
    await rtc.setClockOutput(null);                                                // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → None
    console.log('CLKOUT off');

    await connection.close();
})();
