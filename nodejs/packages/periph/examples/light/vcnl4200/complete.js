'use strict';

// Complete example: exercise every method of VCNL4200Full — proximity, lux,
// raw ALS / white channels, ALS and PS configuration, thresholds,
// cancellation, active force, logic output, ID, status and interrupts.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VCNL4200Full, alsSensitivity, alsMaxRange } = require('periph/src/chips/light/vcnl4200');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VCNL4200Full.I2C_ADDRESS);
    const sensor = new VCNL4200Full(connection);                            // Create VCNL4200 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
    // checks ID 0x1058, ALS 50 ms on, PS 16 bit / duty 1/160 / 50 mA on

    console.log((await sensor.deviceId()).toString(16));                    // Read the ID register, () → int
    // 0x1058 for the VCNL4200 (bits 11:8 = version code)
    console.log(await sensor.readProximity());                              // Read proximity, () → int counts
    // PS_DATA; larger = closer
    console.log(await sensor.readLux());                                    // Read ambient light, () → float lux
    // ALS_DATA × sensitivity of the current integration time
    console.log(await sensor.readAls());                                    // Read raw ALS, () → int counts
    // ALS_DATA, 0–65535
    console.log(await sensor.readWhite());                                  // Read raw white channel, () → int counts
    // WHITE_DATA, 0–65535
    console.log(alsSensitivity(400), alsMaxRange(400));                     // ALS resolution / range, (milliseconds) → float
    // 0.003 lx/count and 197 lx at 400 ms

    await sensor.setAlsIntegrationTime(100);                                // ALS integration time, (milliseconds 50/100/200/400) → void
    // 100 ms = 0.012 lx/count, 786 lx range
    console.log(await sensor.getAlsIntegrationTime());                      // ALS integration time, () → int ms
    // read back from ALS_CONF
    await sensor.setAlsPersistence(2);                                      // ALS persistence, (count 1/2/4/8) → void
    // consecutive results outside the window
    await sensor.setAlsInterruptChannel(false);                             // ALS interrupt channel, (white) → void
    // false = ALS channel, true = white channel
    await sensor.setAlsThresholds(1000, 20000);                             // ALS window, (low, high counts 0–65535) → void
    // counts = lux / sensitivity
    console.log(await sensor.getAlsThresholds());                           // ALS window, () → {low, high}
    // ALS_THDL, ALS_THDH
    await sensor.alsDisable();                                              // ALS off, () → void
    // ALS_SD = 1
    await sensor.alsEnable();                                               // ALS on, () → void
    // ALS_SD = 0; next result after one integration

    await sensor.setPsResolution(16);                                       // PS resolution, (bits 12/16) → void
    // set before the thresholds
    await sensor.setPsDuty(160);                                            // IRED duty, (ratio 160/320/640/1280) → void
    // on/off ratio 1/160
    await sensor.setPsIntegrationTime(2);                                   // PS integration time, (t 1/1.5/2/4/8/9) → void
    // in units of T
    await sensor.setPsPersistence(2);                                       // PS persistence, (count 1–4) → void
    // consecutive hits for an interrupt
    await sensor.setPsMultiPulse(2);                                        // Multi-pulse, (count 1/2/4/8) → void
    // IRED pulses per measurement
    await sensor.setLedCurrent(100);                                        // IRED current, (milliamperes 50–200) → void
    // 50, 75, 100, 120, 140, 160, 180 or 200 mA
    await sensor.setPsThresholds(1000, 3000);                               // PS window, (low away, high close) → void
    // 0–4095 at 12 bit
    console.log(await sensor.getPsThresholds());                            // PS window, () → {low, high}
    // PS_THDL, PS_THDH
    await sensor.setPsCancellation(0);                                      // Cancellation, (level 0–65535) → void
    // subtracted from every PS result
    await sensor.setPsSunlight(true);                                       // Sunlight, (cancel, doubleImmunity=false, capability1_5x=false, outputFF=false) → void
    // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
    await sensor.setPsSmartPersistence(true);                               // Smart persistence, (on) → void
    // faster response with persistence > 1
    await sensor.psDisable();                                               // PS off, () → void
    // PS_SD = 1
    await sensor.psEnable();                                                // PS on, () → void
    // PS_SD = 0

    await sensor.setPsActiveForce(true);                                    // Active-force mode, (on) → void
    // PS measures only on trigger
    console.log(await sensor.triggerPs());                                  // One PS measurement, () → int counts
    // writes PS_TRIG, waits, reads PS_DATA
    await sensor.setPsActiveForce(false);
    await sensor.setPsLogicOutput(true);                                    // Logic-output mode, (on) → void
    // INT low while close, high once away
    await sleep(1000);
    await sensor.setPsLogicOutput(false);

    console.log(await sensor.status());                                     // Interrupt flags, () → int
    // INT_FLAG high byte; reading clears it
    await sensor.enableInterrupt(VCNL4200Full.SOURCE_ALS_HIGH | VCNL4200Full.SOURCE_PS_CLOSE);  // Enable sources, (source) → void
    // ALS_INT_EN covers both ALS sources
    console.log(await sensor.pollInterrupt());                              // Pending flags, () → int
    // reads and clears INT_FLAG
    await sensor.onInterrupt((f) => console.log('interrupt', f.toString(16)));  // Subscribe, (callback(flags), {intPin}) → void
    // falling edge on INT, or poll every 100 ms
    await sleep(10000);
    await sensor.offInterrupt();                                            // Unsubscribe, () → void
    await sensor.disableInterrupt(VCNL4200Full.SOURCE_ALS_HIGH | VCNL4200Full.SOURCE_ALS_LOW
        | VCNL4200Full.SOURCE_PS_CLOSE | VCNL4200Full.SOURCE_PS_AWAY);      // Disable sources, (source) → void
    // clears ALS_INT_EN and PS_INT

    await connection.close();
})();
