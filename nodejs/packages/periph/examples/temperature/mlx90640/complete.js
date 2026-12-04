'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90640Full } = require('periph/src/chips/temperature/mlx90640');

const WRITE_EEPROM = false;    // set true to program a new I²C address (limited EEPROM write cycles)

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90640Full.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x33, intPin, enPin, regBytes=2)
    const sensor = new MLX90640Full(connection);                                   // Create MLX90640 Full driver, (connection)
    await sensor.init();                                                           // Read the EEPROM calibration, () → Promise<void>
                                                                                   // waits 80 ms + one refresh period, 832 EEPROM words

    const frame = await sensor.readFrame();                                        // Read frame, () → number[768] °C
                                                                                   // two subpages, NaN for failed pixels
    const valid = frame.filter((t) => !Number.isNaN(t));
    console.log(`frame min ${Math.min(...valid).toFixed(1)} max ${Math.max(...valid).toFixed(1)} °C`);
    console.log('ambient', (await sensor.readAmbient()).toFixed(2));               // Read ambient, () → number °C
                                                                                   // Ta from a new subpage
    const { subpage, values } = await sensor.readSubpage();                        // Read subpage, () → {subpage, values}
                                                                                   // only that subpage's chess pixels are valid
    console.log('subpage', subpage, 'pixel (0,0)', values[0]);
    console.log('pixel (12,16)', (await sensor.readPixel(12, 16)).toFixed(2));     // Read pixel, (row, column) → number °C
                                                                                   // from the latest frame
    const raw = await sensor.readRaw();                                            // Read raw RAM, () → number[832]
                                                                                   // 0x0400–0x073F, signed
    console.log('raw VDDpix', raw[810], 'PTAT', raw[800]);
    console.log('data ready', await sensor.dataReady());                           // Read new_data, () → boolean
                                                                                   // status register bit 3
    await sensor.clearDataReady();                                                 // Clear new_data, () → Promise<void>

    await sensor.setRefreshRate(4);                                                // Set refresh rate, (hertz) → Promise<void>
                                                                                   // 0.5–64 Hz per subpage
    console.log('refresh rate', await sensor.getRefreshRate(), 'Hz');              // Read refresh rate, () → number Hz
    await sensor.setResolution(19);                                                // Set ADC resolution, (bits) → Promise<void>
                                                                                   // 16–19, corrected in the calculation
    console.log('resolution', await sensor.getResolution(), 'bit');                // Read ADC resolution, () → number bits
    await sensor.setResolution(18);                                                // Set ADC resolution, (bits) → Promise<void>
    await sensor.setChessMode(false);                                              // Set reading pattern, (chess) → Promise<void>
                                                                                   // interleaved: offset correction, lower accuracy
    await sensor.setChessMode(true);                                               // Set reading pattern, (chess) → Promise<void>
    await sensor.setSubpageMode('subpage0');                                       // Set subpage mode, (mode) → Promise<void>
                                                                                   // 'alternate', 'subpage0', 'subpage1'
    await sensor.setSubpageMode('alternate');                                      // Set subpage mode, (mode) → Promise<void>

    sensor.setEmissivity(0.95);                                                    // Set emissivity, (epsilon) → void
                                                                                   // 0.1–1.0, driver-side only
    console.log('emissivity', sensor.getEmissivity());                             // Read emissivity, () → number
    sensor.setReflectedTemperature(20);                                            // Set reflected temperature, (celsius) → void
                                                                                   // null = Ta − 8 °C
    sensor.setReflectedTemperature(null);                                          // Set reflected temperature, (celsius) → void
    sensor.setEmissivity(1.0);                                                     // Set emissivity, (epsilon) → void

    console.log('bad pixels', sensor.badPixels());                                 // List bad pixels, () → number[]
                                                                                   // frame indices: failed (0x0000) or outlier
    sensor.correctBadPixels(true);                                                 // Enable bad-pixel correction, (on) → void
                                                                                   // mean of the valid neighbours in readFrame
    await sensor.readFrame();                                                      // Read frame, () → number[768] °C
    sensor.correctBadPixels(false);                                                // Enable bad-pixel correction, (on) → void

    await sensor.stepMeasurement();                                                // Start step measurement, () → Promise<void>
                                                                                   // sets start_of_measurement in 0x8000

    const control = await sensor.readRegister(0x800D);                             // Read register, (address) → number
                                                                                   // control register 1
    console.log('control register 1', '0x' + control.toString(16));
    await sensor.writeRegister(0x800D, control);                                   // Write register, (address, value) → Promise<void>
                                                                                   // EEPROM region 0x2400–0x273F refused
    if (WRITE_EEPROM) {
        await sensor.setI2cAddress(0x34, true);                                    // Program I²C address, (address, allowEepromWrite) → Promise<void>
                                                                                   // erase + write 0x240F, active after power cycle
    }

    await connection.close();
})();
