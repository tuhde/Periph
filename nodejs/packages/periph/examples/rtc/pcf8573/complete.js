'use strict';

// Exercises every public method of the PCF8573 Full driver: clock, power-fail
// flag, flags byte, alarm register and NODA, the COMP flag, time adjust,
// prescaler reset, the days counter and the interrupt API.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8573Full } = require('periph/src/chips/rtc/pcf8573');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new PCF8573Full(connection);                                       // Create PCF8573 Full driver, (connection)
    await rtc.init();                                                              // Initialise, () → None
                                                                                   // no bus access; the chip needs no configuration

    await rtc.setTime(9, 23, 14, 30);                                              // Set the clock, (month 1–12, day 1–31, hour 0–23, minute 0–59) → None
                                                                                   // one execute-address write, then prescaler reset; clears POWF
    const now = await rtc.getTime();                                               // Read the clock, () → {month, day, hour, minute}
                                                                                   // no seconds, weekday or year on this chip
    const failed = await rtc.powerFailed();                                        // Read the power-fail flag, () → bool
                                                                                   // latched; the counters are undefined after a power failure
    await rtc.clearPowerFailed();                                                  // Clear the power-fail flag, () → None
                                                                                   // rewrites the time counter unchanged
    const flags = await rtc.readFlags();                                           // Read the flags byte, () → {noda, comp, powf, secLevel, minLevel}
                                                                                   // secLevel / minLevel are the SEC and MIN output levels

    await rtc.setAlarm(9, 24, 7, 0);                                               // Set the alarm, (month, day, hour, minute) → None
                                                                                   // compared with the time counter once per minute
    const alarm = await rtc.getAlarm();                                            // Read the alarm, () → {month, day, hour, minute}
    await rtc.setCompareDate(false);                                               // Select date compare, (compareDate) → None
                                                                                   // false sets NODA: hours and minutes only, every day
    const alarmSet = await rtc.alarmFlag();                                        // Read the alarm flag, () → bool
                                                                                   // COMP; the COMP output is high while it is set
    await rtc.clearAlarmFlag();                                                    // Clear the alarm flag, () → None
                                                                                   // control 0x60

    await rtc.adjustTime();                                                        // Round to the nearest minute, () → None
                                                                                   // seconds < 30: −seconds, ≥ 30: carry into the minutes
    await rtc.resetPrescaler();                                                    // Restart the seconds, () → None
                                                                                   // seconds count from 0, no minute carry
    await rtc.setDay(29);                                                          // Write the days counter, (day 1–31) → None
                                                                                   // inserts 29 February in a leap year

    await rtc.onInterrupt((f) => console.log(`alarm, flags=0x${f.toString(16)}`)); // Subscribe to alarms, (callback, intPin=null) → None
                                                                                   // COMP rising edge, or 1 s polling without a pin
    const fired = await rtc.pollInterrupt();                                       // Poll & clear COMP, () → bool
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    console.log('time', now, 'power failed', failed, 'flags', flags);
    console.log('alarm', alarm, 'comp', alarmSet, 'fired', fired);
    await connection.close();
})();
