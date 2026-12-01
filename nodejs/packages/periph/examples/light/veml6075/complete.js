'use strict';

// Complete example: exercise every method of the VEML6075 Full driver — UV
// index and raw channels, compensation channels, irradiance, integration
// time, dynamic setting, shutdown, active force, coefficients and device ID.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML6075Full } = require('periph/src/chips/light/veml6075');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML6075Full.I2C_ADDRESS);
    const sensor = new VEML6075Full(connection);                            // Create VEML6075 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void
                                                                            // checks ID 0x0026, 100 ms, continuous, powered on

    console.log((await sensor.deviceId()).toString(16));                    // Read the ID register, () → int
                                                                            // low byte 0x26 for the VEML6075
    console.log(await sensor.read());                                       // Read UV, () → {uva, uvb, uvIndex}
                                                                            // raw counts and the compensated UV index
    console.log(await sensor.readUva());                                    // Read raw UVA, () → int counts
                                                                            // UVA_DATA, 0–65535
    console.log(await sensor.readUvb());                                    // Read raw UVB, () → int counts
                                                                            // UVB_DATA, 0–65535
    console.log(await sensor.readComp());                                   // Read compensation, () → {uvcomp1, uvcomp2}
                                                                            // visible and infrared response
    console.log(await sensor.readAll());                                    // Read all channels, () → {uva, uvb, uvcomp1, uvcomp2}
                                                                            // the four raw counts
    console.log(await sensor.readUvIndex());                                // Read UV index, () → float
                                                                            // visible/IR contribution subtracted
    console.log(await sensor.readUvaIrradiance());                          // Read UVA irradiance, () → float W/m²
                                                                            // 0.93 counts per µW/cm² at 50 ms, uncompensated
    console.log(await sensor.readUvbIrradiance());                          // Read UVB irradiance, () → float W/m²
                                                                            // 2.1 counts per µW/cm² at 50 ms, uncompensated

    await sensor.setIntegrationTime(200);                                   // Integration time, (milliseconds 50/100/200/400/800) → void
                                                                            // longer = more counts per µW/cm²
    console.log(await sensor.getIntegrationTime());                         // Integration time, () → int ms
                                                                            // read back from UV_CONF
    await sensor.setHighDynamic(true);                                      // Dynamic setting, (on) → void
                                                                            // HD = 1 extends the range
    await sensor.setHighDynamic(false);                                     // Dynamic setting, (on) → void
                                                                            // back to the normal dynamic setting
    await sleep(250);

    await sensor.shutdown();                                                // Shut down, () → void
                                                                            // SD = 1, 0.8 µA, last results kept
    await sensor.powerOn();                                                 // Power on, () → void
                                                                            // SD = 0; wait one integration time
    await sleep(250);

    await sensor.setActiveForce(true);                                      // Active-force mode, (on) → void
                                                                            // measure only on trigger
    console.log(await sensor.trigger());                                    // Trigger, () → {uva, uvb, uvcomp1, uvcomp2}
                                                                            // one measurement, waits one integration time
    await sensor.setActiveForce(false);                                     // Active-force mode, (on) → void
                                                                            // back to continuous measurement

    sensor.setCompensationCoefficients(2.22, 1.33, 2.95, 1.74, 0.001461, 0.002591);
                                                                            // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
                                                                            // defaults for the open-air sensor at 100 ms

    await connection.close();
})();
