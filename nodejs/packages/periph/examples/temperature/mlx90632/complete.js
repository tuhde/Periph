'use strict';

const { I2CConnection } = require('periph/src/connection/i2c');
const { MLX90632Full } = require('periph/src/chips/temperature/mlx90632');

const WRITE_EEPROM = false;    // set true to rewrite the refresh rate (limited EEPROM write cycles)
const EXTENDED_RANGE = false;  // set true on a medical-version part to try the extended range

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90632Full.I2C_ADDRESS, null, null, 2);  // Create I²C connection, (bus, addr=0x3A, intPin, enPin, regBytes=2)
    const sensor = new MLX90632Full(connection);                                   // Create MLX90632 Full driver, (connection)
    await sensor.init();                                                           // Read calibration, () → Promise<void>
                                                                                   // waits for eeprom_busy = 0, sets brown_out

    const hex = (v) => '0x' + v.toString(16).toUpperCase().padStart(4, '0');
    console.log('product code', hex(await sensor.productCode()));                 // Read product code, () → number
                                                                                   // EE_PRODUCT_CODE 0x2409: version and FOV
    console.log('chip ID', (await sensor.chipId()).map(hex).join(' '));            // Read chip ID, () → [id0, id1, id2]
                                                                                   // 0x2405–0x2407

    let { objectC, ambientC } = await sensor.read();                               // Read temperatures, () → {objectC, ambientC} °C
                                                                                   // waits for new_data, clears it afterwards
    console.log(`object ${objectC.toFixed(2)} °C  ambient ${ambientC.toFixed(2)} °C`);
    console.log('object', (await sensor.readObject()).toFixed(2));                 // Read object temperature, () → number °C
                                                                                   // still reads the full RAM set
    console.log('ambient', (await sensor.readAmbient()).toFixed(2));               // Read ambient temperature, () → number °C
                                                                                   // sensor package temperature
    console.log('raw', await sensor.readRaw());                                    // Read raw RAM words, () → number[]
                                                                                   // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
    console.log('new data', await sensor.newData());                               // Read new_data flag, () → boolean
                                                                                   // REG_STATUS bit 0
    await sensor.clearNewData();                                                   // Clear new_data, () → Promise<void>
                                                                                   // read-modify-write of REG_STATUS
    console.log('cycle position', await sensor.cyclePosition());                   // Read cycle position, () → number
                                                                                   // REG_STATUS[6:2], 1 or 2

    sensor.setEmissivity(0.95);                                                    // Set emissivity, (epsilon) → void
                                                                                   // 0.1–1.0, driver-side only
    console.log('emissivity', sensor.getEmissivity());                             // Read emissivity, () → number
    console.log('object at 0.95', (await sensor.readObject()).toFixed(2));         // Read object temperature, () → number °C
    sensor.setEmissivity(1.0);                                                     // Set emissivity, (epsilon) → void

    await sensor.setMode('step');                                                  // Set mode, (mode) → Promise<void>
                                                                                   // 'halt', 'sleep_step', 'step', 'continuous'
    ({ objectC, ambientC } = await sensor.measureOnce());                          // Step measurement, () → {objectC, ambientC} °C
                                                                                   // two soc triggers so both table halves are fresh
    console.log(`step: object ${objectC.toFixed(2)} °C  ambient ${ambientC.toFixed(2)} °C`);
    await sensor.setMode('continuous');                                            // Set mode, (mode) → Promise<void>

    console.log('refresh rate', await sensor.getRefreshRate(), 'Hz');             // Read refresh rate, () → number Hz
                                                                                   // EE_MEAS_1 bits 10:8
    if (WRITE_EEPROM) {
        await sensor.setRefreshRate(2, true);                                      // Write refresh rate, (hertz, allowEepromWrite) → Promise<void>
                                                                                   // 0.5–64 Hz, EEPROM erase + write in halt mode
    }
    if (EXTENDED_RANGE) {
        await sensor.setMeasurementType(true);                                     // Select measurement type, (extended) → Promise<void>
                                                                                   // reset, halt, meas_select 0x11, mode restored
        console.log('extended', await sensor.read());                              // Read temperatures, () → {objectC, ambientC} °C
        await sensor.setMeasurementType(false);                                    // Select measurement type, (extended) → Promise<void>
    }

    const control = await sensor.readRegister(0x3001);                             // Read register, (address) → number
                                                                                   // raw 16-bit word, here REG_CONTROL
    console.log('REG_CONTROL', hex(control));
    await sensor.writeRegister(0x3001, control);                                   // Write register, (address, value) → Promise<void>
                                                                                   // EEPROM region 0x2400–0x24FF refused

    await sensor.softReset();                                                      // Soft reset, () → Promise<void>
                                                                                   // 0x3005 ← 0x0006, then re-initialise
    console.log('after reset', (await sensor.readObject()).toFixed(2));            // Read object temperature, () → number °C

    await connection.close();
})();
