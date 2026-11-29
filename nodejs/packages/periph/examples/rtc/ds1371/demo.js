'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { DS1371Full } = require('periph/src/chips/rtc/ds1371');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function iso(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)}T${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)}Z`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, DS1371Full.I2C_ADDRESS);
    const rtc = new DS1371Full(connection);                                        // Create DS1371 Full driver, (connection)
    await rtc.init();                                                              // Confirm device presence, () → None

    // --- A stopped oscillator means the counter is meaningless ---
    // OSF is set at first power-up and after any oscillator stop. The counter
    // has no epoch of its own, so seed it with the host's Unix time.
    if (await rtc.oscillatorStopped()) {                                           // Read OSF, () → boolean
        await rtc.setSeconds(Math.floor(Date.now() / 1000));                       // Write counter, (seconds) → None
        console.log('oscillator was stopped - counter set from host time');
    }

    // --- Elapsed-time clock: the counter is plain Unix time ---
    for (let i = 0; i < 10; i++) {
        console.log(await rtc.getSeconds(), iso(await rtc.getDatetime()));         // Read counter, () → number; read UTC date/time, () → object
        await sleep(1000);
    }

    // --- 1 Hz square wave on SQW/INT (restarted by every counter write) ---
    await rtc.setSquareWave(1);                                                    // Square wave, (frequencyHz) → None
    console.log(`1 Hz square wave on SQW/INT, CONTROL=0x${(await rtc.getControl()).toString(16)}`);  // Read CONTROL, () → number
    await sleep(3000);

    // --- Periodic alarm: AF every 5 s, SQW/INT low until cleared ---
    let fired = false;
    await rtc.onInterrupt(() => { fired = true; });                                // Subscribe, (callback) → None
    await rtc.setAlarm(5, true);                                                   // Periodic alarm, (seconds, enableInterrupt) → None
    await rtc.enableInterrupt(DS1371Full.SOURCE_ALARM);                            // Alarm mode + INTCN/AIE/WACE, (source) → None
    const deadline = Date.now() + 7000;
    while (!fired && Date.now() < deadline) await sleep(50);
    console.log(fired ? 'alarm fired' : 'alarm did not fire');
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None
    if ((await rtc.pollInterrupt()) & DS1371Full.STATUS_ALARM) console.log('AF was still set - cleared');  // Read STATUS and clear AF, () → number
    if (await rtc.alarmFlag()) await rtc.clearAlarmFlag();                         // Read AF, () → boolean; clear AF, () → None
    await rtc.disableInterrupt(DS1371Full.SOURCE_ALARM);                           // Clear AIE/WACE/INTCN, (source) → None

    // --- Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire ---
    await rtc.setWatchdog(2048);                                                   // Arm watchdog, (ticks) → None
    for (let i = 0; i < 3; i++) {
        await sleep(200);
        await rtc.feedWatchdog();                                                  // Reload watchdog, () → None
        console.log('fed watchdog, AF =', await rtc.alarmFlag());
    }
    console.log('watchdog seed', await rtc.getWatchdog(), 'ticks');               // Read counter seed (also feeds), () → number
    await sleep(600);
    console.log('watchdog expired, AF =', await rtc.alarmFlag());                  // AF stays set during the 250 ms pulse
    await sleep(300);
    console.log('after the 250 ms pulse, AF =', await rtc.alarmFlag());           // AF clears itself in watchdog mode
    await rtc.disableInterrupt(DS1371Full.SOURCE_WATCHDOG);                        // Clear AIE/WACE/INTCN, (source) → None

    // --- With the counter disabled its three bytes are RAM ---
    await rtc.disableAlarm();                                                      // WACE = AIE = 0, () → None
    await rtc.writeRam([0xCA, 0xFE, 0x42]);                                        // Write RAM, (data: 3 bytes) → None
    console.log('RAM', await rtc.readRam());                                       // Read RAM, () → Buffer

    // --- Stopping the oscillator halts the counter and sets OSF ---
    await rtc.stopOscillator();                                                    // EOSC = 1, () → None
    await sleep(1000);
    console.log('OSF after stop:', await rtc.oscillatorStopped());
    await rtc.startOscillator();                                                   // EOSC = 0, () → None
    await rtc.clearOscillatorFlag();                                               // Clear OSF, () → None
    console.log('OSF after restart and clear:', await rtc.oscillatorStopped());

    // --- setDatetime takes calendar fields instead of seconds ---
    const now = new Date();
    await rtc.setDatetime(now.getUTCFullYear(), now.getUTCMonth() + 1, now.getUTCDate(),  // Write UTC date/time, (year, month, day, weekday, hour, minute, second) → None
        ((now.getUTCDay() + 6) % 7) + 1, now.getUTCHours(), now.getUTCMinutes(), now.getUTCSeconds());
    console.log('counter reset to host time', iso(await rtc.getDatetime()));

    await connection.close();
})();
