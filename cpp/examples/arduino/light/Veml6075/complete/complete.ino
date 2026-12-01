#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Veml6075Minimal::I2C_ADDRESS);
Veml6075Full sensor(connection);                        // Create VEML6075 Full driver, (connection)

static void show(const char* label, long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showf(const char* label, float value) {
    Serial.print(label); Serial.print(' '); Serial.println((double)value, 4);
}
static void waitMs(unsigned ms) {
    delay(ms);
}

void setup() {
    Wire.begin();
    Serial.begin(115200);
    bool ok = sensor.init();                            // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    // ERR_ID if the ID is not 0x0026, ERR_BUS on a NACK; lastError() tells which
    show("init", ok);
    show("error", sensor.lastError());                  // Error of the last operation, () → int
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    // low byte 0x26 for the VEML6075; 0 on a bus error
    Veml6075Reading reading;
    sensor.read(reading);                               // Read UV, (out) → bool {uva, uvb, uvIndex}
    // raw counts and the compensated UV index
    show("uva", reading.uva);
    show("uvb", reading.uvb);
    showf("uv_index", reading.uvIndex);
    show("uva_raw", sensor.readUva());                  // Read raw UVA, () → uint16_t counts
    // UVA_DATA, 0–65535
    show("uvb_raw", sensor.readUvb());                  // Read raw UVB, () → uint16_t counts
    // UVB_DATA, 0–65535
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    sensor.readComp(uvcomp1, uvcomp2);                  // Read compensation, (uvcomp1, uvcomp2) → bool
    // visible and infrared response
    show("uvcomp1", uvcomp1);
    show("uvcomp2", uvcomp2);
    Veml6075Channels channels;
    sensor.readAll(channels);                           // Read all channels, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
    // the four raw counts
    show("all_uva", channels.uva);
    showf("uv_index", sensor.readUvIndex());            // Read UV index, () → float
    // visible/IR contribution subtracted
    showf("uva_w_m2", sensor.readUvaIrradiance());      // Read UVA irradiance, () → float W/m²
    // 0.93 counts per µW/cm² at 50 ms, uncompensated
    showf("uvb_w_m2", sensor.readUvbIrradiance());      // Read UVB irradiance, () → float W/m²
    // 2.1 counts per µW/cm² at 50 ms, uncompensated

    sensor.setIntegrationTime(200);                     // Integration time, (milliseconds 50/100/200/400/800) → bool
    // longer = more counts per µW/cm²; ERR_ARG for other values
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
    // read back from UV_CONF
    sensor.setHighDynamic(true);                        // Dynamic setting, (on) → bool
    // HD = 1 extends the range
    sensor.setHighDynamic(false);                       // Dynamic setting, (on) → bool
    // back to the normal dynamic setting
    waitMs(250);

    sensor.shutdown();                                  // Shut down, () → bool
    // SD = 1, 0.8 µA, last results kept
    sensor.powerOn();                                   // Power on, () → bool
    // SD = 0; wait one integration time
    waitMs(250);

    sensor.setActiveForce(true);                        // Active-force mode, (on) → bool
    // measure only on trigger
    sensor.trigger(channels);                           // Trigger, (out) → bool {uva, uvb, uvcomp1, uvcomp2}
    // one measurement, waits one integration time
    show("triggered_uva", channels.uva);
    sensor.setActiveForce(false);                       // Active-force mode, (on) → bool
    // back to continuous measurement

    sensor.setCompensationCoefficients(2.22f, 1.33f, 2.95f, 1.74f, 0.001461f, 0.002591f);
    // UV-index coefficients, (a, b, c, d, uvaResponse, uvbResponse) → void
    // defaults for the open-air sensor at 100 ms
}

void loop() {
}
