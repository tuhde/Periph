#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml6075.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    sleep_ms(ms);
}
static void showText(const char* label, const char* value) {
    printf("%s %s\n", label, value);
}
static const char* riskBand(float uvIndex) {
    if (uvIndex < 3.0f) return "low";
    if (uvIndex < 6.0f) return "moderate";
    if (uvIndex < 8.0f) return "high";
    if (uvIndex < 11.0f) return "very high";
    return "extreme";
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Veml6075Minimal::I2C_ADDRESS);
    Veml6075Full sensor(connection);                    // Create VEML6075 Full driver, (connection)
    sensor.init();                                      // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms

    // --- UV-index monitor ---
    // Take the sensor outside or hold it under a UV lamp: UVA and UVB rise
    // with the UV light, the compensation channels follow visible and
    // infrared light and are subtracted before the UV index is computed.
    Veml6075Reading reading;
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    for (int i = 0; i < 20; i++) {
        sensor.read(reading);                           // Read UV, (out) → bool {uva, uvb, uvIndex}
        sensor.readComp(uvcomp1, uvcomp2);              // Read compensation, (uvcomp1, uvcomp2) → bool
        show("uva", reading.uva);
        show("uvb", reading.uvb);
        show("uvcomp1", uvcomp1);
        show("uvcomp2", uvcomp2);
        showf("uv_index", reading.uvIndex);
        showText("risk", riskBand(reading.uvIndex));
        waitMs(1000);
    }

    // --- Integration times ---
    // The counts scale with the integration time; the UV index stays the
    // same because the driver scales the responses with it.
    static const uint16_t times[5] = { 50, 100, 200, 400, 800 };
    Veml6075Channels channels;
    for (int i = 0; i < 5; i++) {
        sensor.setIntegrationTime(times[i]);            // Integration time, (milliseconds) → bool
        waitMs(times[i] + times[i] / 5);
        sensor.readAll(channels);                       // Read all channels, (out) → bool
        show("integration_ms", times[i]);
        show("uva", channels.uva);
        show("uvb", channels.uvb);
        showf("uv_index", sensor.readUvIndex());        // Read UV index, () → float
    }
    sensor.setIntegrationTime(100);

    // --- Dynamic setting ---
    // The high dynamic setting extends the range for bright sunlight.
    sensor.setHighDynamic(true);                        // Dynamic setting, (on) → bool
    waitMs(150);
    show("hd_uva", sensor.readUva());                   // Read raw UVA, () → uint16_t counts
    show("hd_uvb", sensor.readUvb());                   // Read raw UVB, () → uint16_t counts
    sensor.setHighDynamic(false);
    waitMs(150);
    show("normal_uva", sensor.readUva());
    show("normal_uvb", sensor.readUvb());

    // --- Shutdown and wake-up ---
    // In shutdown the sensor draws 0.8 µA and keeps the last results.
    sensor.shutdown();                                  // Shut down, () → bool
    show("shutdown_last_uva", sensor.readUva());
    waitMs(1000);
    sensor.powerOn();                                   // Power on, () → bool
    waitMs(150);
    show("awake_uva", sensor.readUva());

    // --- Active force ---
    // In active-force mode the sensor measures only when triggered, which
    // saves power between readings.
    sensor.setActiveForce(true);                        // Active-force mode, (on) → bool
    for (int i = 0; i < 3; i++) {
        sensor.trigger(channels);                       // Trigger, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
        show("triggered_uva", channels.uva);
        show("triggered_uvb", channels.uvb);
        waitMs(1000);
    }
    sensor.setActiveForce(false);                       // Active-force mode, (on) → bool
    waitMs(150);

    // --- Irradiance ---
    showf("uva_w_m2", sensor.readUvaIrradiance());      // Read UVA irradiance, () → float W/m²
    showf("uvb_w_m2", sensor.readUvbIrradiance());      // Read UVB irradiance, () → float W/m²

    // --- Coefficients ---
    // A cover glass changes the coefficients; calibrate against a reference
    // meter and set your own.
    showf("default_uv_index", sensor.readUvIndex());
    sensor.setCompensationCoefficients(2.0f, 1.2f, 2.7f, 1.6f, 0.0016f, 0.0028f);  // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
    showf("custom_uv_index", sensor.readUvIndex());
    return 0;
}
