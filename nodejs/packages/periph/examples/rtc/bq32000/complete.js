'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { BQ32000Full } = require('periph/src/chips/rtc/bq32000');

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, 0x68);
    const rtc = new BQ32000Full(connection);                                       // Create BQ32000 Full driver, (connection)
    await rtc.init();                                                              // Confirm presence, () → None
                                                                                   // reads the clock registers once, no writes

    await rtc.setDatetime(2026, 11, 28, 6, 14, 30, 0);                             // Set the calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → None
                                                                                   // one 7-byte write; STOP = 0, OF = 0, century off
    const dt = await rtc.getDatetime();                                            // Read the calendar clock, () → {year, month, day, weekday, hour, minute, second}
                                                                                   // decodes the seven BCD registers 0x00–0x06
    const failed = await rtc.oscillatorFailed();                                   // Query oscillator-fail flag, () → bool
                                                                                   // true after the first power-up or a crystal dropout
    await rtc.clearOscillatorFail();                                               // Clear oscillator-fail flag, () → None
                                                                                   // read-modify-write of MINUTES bit 7
    await rtc.stopOscillator();                                                    // Stop the oscillator, () → None
                                                                                   // STOP = 1, the clock no longer advances
    await rtc.startOscillator();                                                   // Start the oscillator, () → None
                                                                                   // STOP = 0; 1 then 0 force-starts a fresh chip

    await rtc.setCentury(true, 0);                                                 // Write century bits, (enable, century=0) → None
                                                                                   // CENT toggles when the year rolls 99 → 00
    const century = await rtc.getCentury();                                        // Read century bits, () → {enabled, century}

    await rtc.setCalibration(12.2);                                                // Set calibration, (ppm −126.5…+63.5) → None
                                                                                   // nearest step: CAL = 6, S = 0 → +12.21 ppm (slows the RTC)
    const ppm = await rtc.getCalibration();                                        // Read calibration, () → ppm

    await rtc.setCalibrationOutput(1);                                             // Output test signal on IRQ, (hz 512|1|null) → None
                                                                                   // 1 Hz includes the ppm adjustment (SF key sequence for FTF)
    await rtc.setCalibrationOutput(null);                                          // Turn the test signal off, (null) → None
    await rtc.setIrq(true);                                                        // Drive IRQ as a level, (level) → None
                                                                                   // FT = 0, OUT = 1: open drain released (pull-up to VCC)

    await rtc.enableTrickleCharge(false);                                          // Enable trickle charger, (fetBypass=false) → None
                                                                                   // supercap only — never with a primary coin cell
    await rtc.disableTrickleCharge();                                              // Disable trickle charger, () → None
                                                                                   // TCHE = 0xA, TCH2 = 0, TCFE = 0

    const cfg1 = await rtc.readRegister(0x07);                                     // Read raw register, (reg 0x00–0x09) → int
    await rtc.writeRegister(0x07, cfg1);                                           // Write raw register, (reg 0x00–0x09, value) → None
                                                                                   // reserved bits of 0x08/0x09 are preserved

    console.log(dt, `oscillatorFailed=${failed}`);
    console.log('century', century, `calibration ${ppm.toFixed(2)} ppm`, `CAL_CFG1=0x${cfg1.toString(16).padStart(2, '0')}`);

    await connection.close();
})();
