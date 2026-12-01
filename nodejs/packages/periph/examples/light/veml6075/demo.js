'use strict';

// Demo: UV-index monitor. Prints the device ID and settings, reads UVA, UVB,
// the compensation channels and the UV index every second for 20 s with a
// risk band, steps through the integration times 50–800 ms, toggles the
// high-dynamic setting, shows shutdown and wake-up, takes on-demand
// measurements in active-force mode, prints the UVA/UVB irradiance in W/m²
// and overrides the UV-index coefficients.

const { I2CConnection } = require('periph/src/connection/i2c');
const { VEML6075Full } = require('periph/src/chips/light/veml6075');

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

function riskBand(uvIndex) {
    if (uvIndex < 3) return 'low';
    if (uvIndex < 6) return 'moderate';
    if (uvIndex < 8) return 'high';
    if (uvIndex < 11) return 'very high';
    return 'extreme';
}

(async () => {
    const bus = parseInt(process.env.I2C_BUS || '1', 10);
    const connection = new I2CConnection(bus, VEML6075Full.I2C_ADDRESS);
    const sensor = new VEML6075Full(connection);                            // Create VEML6075 Full driver, (connection)
    await sensor.init();                                                    // Run initialization sequence, () → void

    console.log(`ID 0x${(await sensor.deviceId()).toString(16).padStart(4, '0')}`);  // Read the ID register, () → int
    console.log(`integration ${await sensor.getIntegrationTime()} ms`);    // Integration time, () → int ms

    // --- UV-index monitor ---
    // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise
    // with the UV light, the compensation channels follow visible and
    // infrared light and are subtracted before the UV index is computed.
    for (let i = 0; i < 20; i++) {
        const { uva, uvb, uvIndex } = await sensor.read();                  // Read UV, () → {uva, uvb, uvIndex}
        const { uvcomp1, uvcomp2 } = await sensor.readComp();               // Read compensation, () → {uvcomp1, uvcomp2}
        console.log(`UVA ${uva}  UVB ${uvb}  comp ${uvcomp1} ${uvcomp2}  UV index ${uvIndex.toFixed(2)} (${riskBand(uvIndex)})`);
        await sleep(1000);
    }

    // --- Integration times ---
    // The counts scale with the integration time; the UV index stays the
    // same because the driver scales the responses with it.
    for (const ms of [50, 100, 200, 400, 800]) {
        await sensor.setIntegrationTime(ms);                                // Integration time, (milliseconds) → void
        await sleep(ms * 1.2);
        const all = await sensor.readAll();                                 // Read all channels, () → {uva, uvb, uvcomp1, uvcomp2}
        const uvIndex = await sensor.readUvIndex();                         // Read UV index, () → float
        console.log(`${ms} ms: UVA ${all.uva}  UVB ${all.uvb}  UV index ${uvIndex.toFixed(2)}`);
    }
    await sensor.setIntegrationTime(100);

    // --- Dynamic setting ---
    // The high dynamic setting extends the range for bright sunlight.
    for (const hd of [true, false]) {
        await sensor.setHighDynamic(hd);                                    // Dynamic setting, (on) → void
        await sleep(150);
        console.log(`HD ${hd}: UVA ${await sensor.readUva()}  UVB ${await sensor.readUvb()}`);  // Read raw UVA / UVB, () → int counts
    }

    // --- Shutdown and wake-up ---
    // In shutdown the sensor draws 0.8 µA and keeps the last results.
    await sensor.shutdown();                                                // Shut down, () → void
    console.log(`shut down, last UVA ${await sensor.readUva()}`);
    await sleep(1000);
    await sensor.powerOn();                                                 // Power on, () → void
    await sleep(150);
    console.log(`awake, UVA ${await sensor.readUva()}`);

    // --- Active force ---
    // In active-force mode the sensor measures only when triggered, which
    // saves power between readings.
    await sensor.setActiveForce(true);                                      // Active-force mode, (on) → void
    for (let i = 0; i < 3; i++) {
        console.log('triggered', await sensor.trigger());                   // Trigger, () → {uva, uvb, uvcomp1, uvcomp2}
        await sleep(1000);
    }
    await sensor.setActiveForce(false);                                     // Active-force mode, (on) → void
    await sleep(150);

    // --- Irradiance ---
    const uvaW = await sensor.readUvaIrradiance();                          // Read UVA irradiance, () → float W/m²
    const uvbW = await sensor.readUvbIrradiance();                          // Read UVB irradiance, () → float W/m²
    console.log(`UVA ${uvaW.toFixed(4)} W/m²  UVB ${uvbW.toFixed(4)} W/m²`);

    // --- Coefficients ---
    // A cover glass changes the coefficients; calibrate against a reference
    // meter and set your own.
    console.log(`default UV index ${(await sensor.readUvIndex()).toFixed(2)}`);
    sensor.setCompensationCoefficients(2.0, 1.2, 2.7, 1.6, 0.0016, 0.0028); // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
    console.log(`custom UV index ${(await sensor.readUvIndex()).toFixed(2)}`);

    await connection.close();
})();
