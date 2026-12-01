'use strict';

// Exercises every method of the PCF8563 Full driver: calendar clock,
// voltage-low flag, STOP bit, alarm, countdown timer, CLKOUT, century bit,
// flags and the interrupt API.

const { I2CConnection } = require('periph/src/connection/i2c');
const { PCF8563Full } = require('periph/src/chips/rtc/pcf8563');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x51);
    const rtc = new PCF8563Full(connection);                                       // Create PCF8563 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None
                                                                                   // reads Control_status_1/2; writes nothing

    await rtc.setDatetime(2026, 9, 23, 3, 14, 30, 0);                              // Set the calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → None
                                                                                   // one burst 0x02–0x08; clears VL, C = 0
    const dt = await rtc.getDatetime();                                            // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
                                                                                   // one burst read; the counters are frozen during the access
    const valid = await rtc.clockValid();                                          // Query clock integrity, () → bool
                                                                                   // false after power-up or a brown-out (VL = 1)
    await rtc.clearVl();                                                           // Clear voltage-low flag, () → None
                                                                                   // rewrites the seconds value unchanged
    await rtc.stop();                                                              // Stop the clock, () → None
                                                                                   // STOP = 1; CLKOUT at 32.768 kHz keeps running
    await rtc.start();                                                             // Release the clock, () → None

    await rtc.setAlarm({ minute: 0, hour: 9 });                                    // Configure alarm, ({minute, hour, day, weekday} each null = ignored) → None
                                                                                   // fires daily at 09:00
    const alarm = await rtc.getAlarm();                                            // Read alarm, () → {minute, hour, day, weekday}
                                                                                   // disabled fields decode as null
    const af = await rtc.alarmFlag();                                              // Read alarm flag, () → bool
    await rtc.clearAlarmFlag();                                                    // Clear alarm flag, () → None
                                                                                   // writes AF = 0 and TF = 1 (unchanged)
    await rtc.disableAlarm();                                                      // Disable alarm, () → None
                                                                                   // all AE_x = 1 and AIE = 0

    await rtc.configureTimer(10, '1hz', false);                                    // Start countdown timer, (value 1–255, source '4096hz'|'64hz'|'1hz'|'1_60hz', pulsed=false) → None
                                                                                   // 10 / 1 Hz = 10 s period, then TF is set
    const remaining = await rtc.readTimer();                                       // Read timer counter, () → number
                                                                                   // live value, read twice until consistent
    const tf = await rtc.timerFlag();                                              // Read timer flag, () → bool
    await rtc.clearTimerFlag();                                                    // Clear timer flag, () → None
    await rtc.disableTimer();                                                      // Stop timer, () → None
                                                                                   // TE = 0, TD = 11 (1/60 Hz) for power saving

    await rtc.setClockOutput(1);                                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → None
                                                                                   // 1 Hz square wave on the open-drain CLKOUT pin
    await rtc.setClockOutput(null);                                                // Drive CLKOUT, (frequencyHz 32768|1024|32|1|null) → None
                                                                                   // null = high impedance, saves power
    await rtc.setCentury(0);                                                       // Write century bit, (value 0|1) → None
                                                                                   // toggled by the chip at the 99 → 00 rollover

    await rtc.onInterrupt((flags) => console.log(`interrupt flags=0x${flags.toString(16)}`));  // Subscribe to interrupts, (callback, intPin=null) → None
                                                                                   // falls back to 1 s polling when no INT pin is wired
    await rtc.enableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER);  // Enable sources, (source) → None
                                                                                   // sets AIE and TIE
    const flags = await rtc.pollInterrupt();                                       // Poll & clear flags, () → number
                                                                                   // returns AF/TF and clears the ones that were set
    await rtc.disableInterrupt(PCF8563Full.SOURCE_ALARM | PCF8563Full.SOURCE_TIMER);  // Disable sources, (source) → None
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None

    console.log(dt, `valid=${valid}`);
    console.log('alarm', alarm, 'af', af, 'timer', remaining, 'tf', tf, `flags=0x${flags.toString(16)}`);

    await connection.close();
})();
