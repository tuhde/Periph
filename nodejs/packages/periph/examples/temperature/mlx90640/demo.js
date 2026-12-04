'use strict';

/*
 * Demo for the MLX90640 — thermal camera.
 *
 * Sets 4 Hz per subpage and prints a complete frame once per second for 20 s
 * as an ASCII image (eight temperature bands) with the minimum, maximum,
 * hotspot position and ambient temperature. Reports the failed pixels, shows
 * the effect of emissivity 0.95, reads the centre pixel, switches to 16-bit
 * resolution and to subpage 0 only, then restores the defaults. Programming a
 * new I²C address is documented but skipped (it writes the EEPROM).
 */

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90640Full } = require('periph/src/chips/temperature/mlx90640');

const BANDS = ' .:-=+*#';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function show(frame) {
    const valid = frame.filter((t) => !Number.isNaN(t));
    const lo = Math.min(...valid);
    const hi = Math.max(...valid);
    const span = hi - lo || 1;
    for (let r = 0; r < 24; r++) {
        let line = '';
        for (let c = 0; c < 32; c++) {
            const t = frame[r * 32 + c];
            line += Number.isNaN(t) ? '?' : BANDS[Math.min(7, Math.floor(((t - lo) / span) * 8))];
        }
        console.log(line);
    }
    const hot = frame.indexOf(hi);
    console.log(`min ${lo.toFixed(1)} °C  max ${hi.toFixed(1)} °C  hotspot row ${Math.floor(hot / 32)} column ${hot % 32}`);
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90640Full.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x33, intPin, enPin, regBytes=2)
    const sensor = new MLX90640Full(connection);                                   // Create MLX90640 Full driver, (connection)
    await sensor.init();                                                           // Read the EEPROM calibration, () → Promise<void>

    // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
    await sensor.setRefreshRate(4);                                                // Set refresh rate, (hertz) → Promise<void>
    console.log(`refresh ${await sensor.getRefreshRate()} Hz, ${await sensor.getResolution()} bit`);  // Read refresh rate, () → number Hz; Read ADC resolution, () → number bits
    console.log('failed/outlier pixels:', sensor.badPixels());                     // List bad pixels, () → number[]
    sensor.correctBadPixels(true);                                                 // Enable bad-pixel correction, (on) → void

    // --- Thermal camera: one frame per second for 20 s ---
    for (let i = 0; i < 20; i++) {
        const start = Date.now();
        show(await sensor.readFrame());                                            // Read frame, () → number[768] °C
        console.log('ambient', (await sensor.readAmbient()).toFixed(1), '°C');     // Read ambient, () → number °C
        await sleep(Math.max(0, 1000 - (Date.now() - start)));
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
    const centre = await sensor.readPixel(12, 16);                                 // Read pixel, (row, column) → number °C
    sensor.setEmissivity(0.95);                                                    // Set emissivity, (epsilon) → void
    sensor.setReflectedTemperature(null);                                          // Set reflected temperature, (celsius) → void (null = Ta − 8 °C)
    await sensor.readFrame();                                                      // Read frame, () → number[768] °C
    console.log(`centre: ε=1.0 ${centre.toFixed(2)} °C, ε=${sensor.getEmissivity()} `
        + `${(await sensor.readPixel(12, 16)).toFixed(2)} °C`);                     // Read emissivity, () → number; Read pixel, (row, column) → number °C
    sensor.setEmissivity(1.0);                                                     // Set emissivity, (epsilon) → void

    // --- 16-bit resolution and subpage 0 only ---
    await sensor.setResolution(16);                                                // Set ADC resolution, (bits) → Promise<void>
    await sensor.setSubpageMode('subpage0');                                       // Set subpage mode, (mode) → Promise<void>
    await sensor.clearDataReady();                                                 // Clear new_data, () → Promise<void>
    while (!(await sensor.dataReady())) await sleep(10);                           // Read new_data, () → boolean
    const { subpage, values } = await sensor.readSubpage();                        // Read subpage, () → {subpage, values}
    console.log(`subpage ${subpage} at 16 bit: centre ${values[12 * 32 + 16].toFixed(1)} °C`);
    const raw = await sensor.readRaw();                                            // Read raw RAM, () → number[832]
    console.log('raw Ta_PTAT', raw[800], 'VDDpix', raw[810]);

    // --- Step mode trigger and raw register access ---
    await sensor.stepMeasurement();                                                // Start step measurement, () → Promise<void>
    console.log('status 0x' + (await sensor.readRegister(0x8000)).toString(16));   // Read register, (address) → number

    // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
    await sensor.setChessMode(true);                                               // Set reading pattern, (chess) → Promise<void>
    await sensor.setSubpageMode('alternate');                                      // Set subpage mode, (mode) → Promise<void>
    await sensor.setResolution(18);                                                // Set ADC resolution, (bits) → Promise<void>
    const control = await sensor.readRegister(0x800D);                             // Read register, (address) → number
    await sensor.writeRegister(0x800D, (control & ~0x0380) | (2 << 7));            // Write register, (address, value) → Promise<void>
    console.log('restored', await sensor.getRefreshRate(), 'Hz');                  // Read refresh rate, () → number Hz

    // --- Skipped: writes the EEPROM (about 10 write cycles) ---
    // await sensor.setI2cAddress(0x34, true);                                     // Program I²C address, (address, allowEepromWrite) → Promise<void>

    await connection.close();
})();
