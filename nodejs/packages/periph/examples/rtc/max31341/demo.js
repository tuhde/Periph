'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MAX31341Full } = require('periph/src/chips/rtc/max31341');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function fmt(dt) {
    const p = (v) => String(v).padStart(2, '0');
    return `${dt.year}-${p(dt.month)}-${p(dt.day)} ${p(dt.hour)}:${p(dt.minute)}:${p(dt.second)}`;
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MAX31341Full.I2C_ADDRESS);
    const rtc = new MAX31341Full(connection);                                        // Create MAX31341 Full driver, (connection)
    await rtc.init();                                                              // Check revision, start oscillator if needed, () → None
    console.log('MAX31341 revision', await rtc.revision());                        // Read REVID, () → number

    // --- A stopped oscillator means the time is not valid ---
    // OSF is set after the first power-up; the chip comes out of reset with the
    // oscillator off, which init() fixes. Set the clock from the host once.
    if (await rtc.oscillatorStopped()) {                                           // Read and consume OSF, () → boolean
        const now = new Date();
        await rtc.setDatetime(now.getFullYear(), now.getMonth() + 1, now.getDate(),  // Write date/time, (year, month, day, weekday, hour, minute, second) → None
            ((now.getDay() + 6) % 7) + 1, now.getHours(), now.getMinutes(), now.getSeconds());
        console.log('oscillator had stopped - clock set from host time');
    }
    await rtc.clearFlags();                                                        // Drop stale flags, () → number
    await rtc.setTimeout(true);                                                    // Keep the I²C bus timeout, (enabled) → None

    // --- The running clock ---
    for (let i = 0; i < 10; i++) {
        console.log(fmt(await rtc.getDatetime()));                                 // Read date/time, () → object
        await sleep(1000);
    }

    // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
    const now = await rtc.getDatetime();
    const total = now.hour * 3600 + now.minute * 60 + now.second + 5;
    await rtc.setAlarm(1, {                                                        // Program alarm, (index, {second, minute, hour}) → None
        second: total % 60, minute: Math.floor(total / 60) % 60, hour: Math.floor(total / 3600) % 24,
    });
    console.log('alarm 1 set:', await rtc.getAlarm(1));                            // Decode alarm, (index) → object
    let fired = false;
    await rtc.onInterrupt((status) => {                                            // Subscribe, (callback) → None
        if (status & MAX31341Full.SOURCE_ALARM1) fired = true;
    });
    await rtc.enableInterrupt(MAX31341Full.SOURCE_ALARM1);                         // A1IE + INTCN = 1, (source) → None
    for (let i = 0; i < 16 && !fired; i++) {
        const status = await rtc.pollInterrupt();                                  // Read and clear flags, () → number
        console.log('flags 0x' + status.toString(16));
        if (status & MAX31341Full.SOURCE_ALARM1) fired = true;
        await sleep(500);
    }
    console.log(fired ? 'alarm 1 fired' : 'alarm 1 did not fire');
    await rtc.offInterrupt();                                                      // Unsubscribe, () → None
    await rtc.disableInterrupt(MAX31341Full.SOURCE_ALARM1);                        // Clear A1IE, (source) → None
    await rtc.disableAlarm(1);                                                     // A1IE = 0, (index) → None
    console.log('alarm 1 flag now', await rtc.alarmFlag(1));                       // Read and consume A1F, (index) → boolean

    // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
    await rtc.setTimer(32, 16, true);                                              // Countdown, (count, frequencyHz, repeat) → None
    for (let i = 0; i < 3; i++) {
        await sleep(2100);
        const flags = await rtc.clearFlags();
        console.log('timer flag', (flags & MAX31341Full.SOURCE_TIMER) !== 0, 'count', await rtc.readTimer());  // Read Timer_Count, () → number
    }
    await rtc.pauseTimer();                                                        // TPAUSE = 1, () → None
    const held = await rtc.readTimer();
    await sleep(1000);
    console.log('paused at', held, '-> still', await rtc.readTimer());
    await rtc.resumeTimer();                                                       // TPAUSE = 0, () → None
    await rtc.stopTimer();                                                         // TE = 0, () → None

    // --- 1 Hz square wave on INTB/CLKOUT ---
    await rtc.setExternalClock(null);                                              // Internal oscillator, (frequency) → None
    await rtc.setSquareWave(1);                                                    // Square wave, (frequencyHz) → None
    console.log('1 Hz square wave on INTB/CLKOUT');
    await sleep(3000);

    // --- 64 bytes of RAM ---
    await rtc.writeRam(0, Buffer.from('hello MAX31341'));                          // Write RAM, (address, data) → None
    console.log('RAM:', (await rtc.readRam(0, 14)).toString());                    // Read RAM, (address, length) → Buffer

    // --- Backup supply on AIN ---
    // Only with a super-capacitor or rechargeable cell on AIN: power management
    // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
    const supercapAttached = false;
    if (supercapAttached) {
        await rtc.setPowerManagement(null);                                        // D_MODE = 01, automatic, (manualBackup) → None
        await rtc.setTrickleCharger(3);                                            // 3 kΩ + Schottky, (resistorKohm, diode) → None
    } else {
        await rtc.setTrickleCharger(null);                                         // Charger off
        console.log('trickle charger skipped (no super-capacitor)');
    }

    // --- Analog comparator and digital input ---
    // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
    await rtc.setComparator(1.7, false);                                           // D_MODE = 00, BREF, AIP, (thresholdV, rising) → None
    await rtc.setDigitalInterruptPolarity(false);                                  // D1 falling edge, (rising) → None
    await rtc.clearFlags();
    await sleep(3000);
    const flags = await rtc.clearFlags();
    console.log('analog flag', (flags & MAX31341Full.SOURCE_ANALOG) !== 0,
        'digital flag', (flags & MAX31341Full.SOURCE_DIGITAL) !== 0);

    // --- Data retention: 5 nA, the clock stops ---
    const before = await rtc.getDatetime();
    await rtc.enterDataRetention();                                                // DATA_RETEN, then OSCONZ, () → None
    await sleep(2000);
    await rtc.exitDataRetention();                                                 // back to normal operation, () → None
    console.log('before', fmt(before), 'after', fmt(await rtc.getDatetime()));

    // --- Stopping the oscillator sets OSF ---
    await rtc.stopOscillator();                                                    // OSCONZ = 1, () → None
    await sleep(1000);
    await rtc.startOscillator();                                                   // OSCONZ = 0, () → None
    console.log('OSF after stop/start:', await rtc.oscillatorStopped());
    await rtc.softReset();                                                         // SWRSTN 0 → 1, () → None

    await connection.close();
})();
