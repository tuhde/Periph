'use strict';

const { Default } = require('opengpio');
const { I2CConnection } = require('periph/src/connection/i2c');
const { GpioOutputPin } = require('periph/src/connection/output_pin');
const { MLX90614Full } = require('periph/src/chips/temperature/mlx90614');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// Calls every MLX90614Full method once. EEPROM settings are rewritten with
// their current values. GPIO 4 is wired to SDA through 1 kΩ for wake().
// The MLX90614 is an SMBus part: run the I²C bus at 100 kHz or less.
(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, MLX90614Full.I2C_ADDRESS);
    const wakePin = new GpioOutputPin(Default.output({ chip: 0, line: 4 }));
    await wakePin.set(true);
    const sensor = new MLX90614Full(connection, MLX90614Full.I2C_ADDRESS, wakePin); // Create MLX90614 Full driver, (connection, address=0x5A, wakePin=null)
    await sensor.init();                                                           // Initialise, () → None
                                                                                   // no bus access

    console.log(`object ${(await sensor.readObjectTemperature()).toFixed(2)} °C`);   // Read object temperature, () → number °C
                                                                                   // TOBJ1, 0.02 K per LSB, PEC verified
    console.log(`ambient ${(await sensor.readAmbientTemperature()).toFixed(2)} °C`); // Read ambient temperature, () → number °C
                                                                                   // TA, die temperature
    try {
        console.log(`object 2 ${(await sensor.readObject2Temperature()).toFixed(2)} °C`); // Read object 2 temperature, () → number °C
                                                                                   // dual-zone parts only
    } catch (e) {
        console.log('object 2:', e.message);
    }
    console.log('raw IR1', await sensor.readRawIr(1));                             // Read raw IR, (channel) → number
                                                                                   // sign-magnitude decoded
    console.log('RAM 0x06', (await sensor.readRam(0x06)).toString(16));            // Read RAM word, (address) → number
                                                                                   // 0x00–0x1F, here TA
    console.log('EEPROM 0x05', (await sensor.readEeprom(0x05)).toString(16));      // Read EEPROM word, (address) → number
                                                                                   // 0x00–0x1F, here CONFIG1

    const eps = await sensor.getEmissivity();                                      // Read emissivity, () → number
                                                                                   // EEPROM 0x04 / 65535
    await sensor.setEmissivity(eps);                                               // Write emissivity, (epsilon) → None
                                                                                   // 0.1–1.0, erase + write + verify, effective after power cycle
    const config = await sensor.getConfig();                                       // Read CONFIG1, () → number
    console.log('config 0x' + config.toString(16));
    const firCode = (config >> 8) & 7;
    await sensor.setFilters(firCode >= 4 ? 128 << (firCode - 4) : 1024, config & 7); // Set filters, (fir, iir) → None
                                                                                   // FIR 128–1024, IIR code 0–7; bits 10:8, 2:0 only
    await sensor.setGain((config >> 11) & 7);                                      // Set gain, (code) → None
                                                                                   // code 0–7; bits 13:11 only
    const address = await sensor.getAddress();                                     // Read slave address, () → number
                                                                                   // EEPROM 0x0E bits 6:0
    await sensor.setAddress(address);                                              // Write slave address, (address) → None
                                                                                   // effective after power cycle
    const [toMin, toMax] = await sensor.getRange();                                // Read PWM range, () → [number, number] °C
    console.log(`range ${toMin.toFixed(2)}..${toMax.toFixed(2)} °C`);
    await sensor.setRange(toMin, toMax);                                           // Write PWM range, (toMinC, toMaxC) → None
                                                                                   // TOMIN/TOMAX = 100 × (T + 273.15)
    await sensor.writeEeprom(0x04, await sensor.readEeprom(0x04));                 // Write EEPROM word, (address, value) → None
                                                                                   // refuses 0x0F, 0x19 and the ID cells

    console.log('flags 0x' + (await sensor.readFlags()).toString(16));             // Read flags, () → number
                                                                                   // EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
    console.log('ID 0x' + (await sensor.readId()).toString(16));                   // Read device ID, () → bigint
                                                                                   // 64 bits from EEPROM 0x1C–0x1F

    await sensor.sleep();                                                          // Enter sleep, () → None
                                                                                   // command 0xFF + PEC, about 2.5 µA
    await sleep(1000);
    await sensor.wake();                                                           // Wake, () → None
                                                                                   // SDA low 40 ms via wakePin, then 250 ms until valid
    console.log(`object ${(await sensor.readObjectTemperature()).toFixed(2)} °C`);   // Read object temperature, () → number °C

    await connection.close();
})();
