#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

/* Light meter with alarm: auto-ranged lux every 2 s for 30 s, then a ±50 % channel-0
   window with persistence 2 reported while the sensor is covered. */
I2CConnection connection(Wire, Tsl2591Full::I2C_ADDRESS);
Tsl2591Full sensor(connection);                     // Create TSL2591 Full driver, (connection)

static volatile uint8_t g_interrupt = 0;

static void onTsl2591Interrupt(uint8_t status) {
    g_interrupt = status;
}

static const char* gainName(uint8_t gain) {
    switch (gain) {
        case Tsl2591Minimal::GAIN_LOW: return "low";
        case Tsl2591Minimal::GAIN_MEDIUM: return "medium";
        case Tsl2591Minimal::GAIN_HIGH: return "high";
        default: return "max";
    }
}

void setup() {
    Wire.begin();
    Serial.begin(115200);
    sensor.init();                                      // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    Serial.print("ID 0x"); Serial.println(sensor.deviceId(), HEX);                // Read the ID register, () → int

    // --- Light meter at the default medium gain ---
    // Medium gain and 100 ms suit indoor light; both channels are read in one
    // block so the pair always belongs to the same integration.
    uint16_t ch0 = 0, ch1 = 0;
    for (int i = 0; i < 15; i++) {
        sensor.readRaw(ch0, ch1);                       // Read both channels, (ch0&, ch1&) → bool
        float lx = sensor.read();                       // Read illuminance, () → float lux
        Serial.print("ch0 "); Serial.print((unsigned)ch0); Serial.print(" ch1 "); Serial.print((unsigned)ch1); Serial.print(" "); Serial.print((double)lx, 2); Serial.println(" lx");
        delay(1000);
    }

    // --- Auto-gain: cover and uncover the sensor ---
    // The gain steps up in darkness and down in bright light until channel 0
    // lies between 100 and 30 000 counts.
    for (int i = 0; i < 10; i++) {
        int gain = sensor.autoGain();                   // Auto-gain, (minCount=100, maxCount=30000) → int
        Serial.print("gain "); Serial.print(gainName((uint8_t)gain)); Serial.print(" "); Serial.print((double)sensor.integrationTime(), 1); Serial.print(" s "); Serial.print((double)sensor.readLux(), 2); Serial.println(" lx");  // Integration time, () → float s
        delay(1000);
    }

    // --- Compare the lux estimate across settings on a constant light ---
    // Every gain/integration pair should give about the same lux; saturated
    // settings are reported instead of a meaningless value.
    const uint8_t atimes[3] = { Tsl2591Minimal::ATIME_100MS, Tsl2591Minimal::ATIME_200MS, Tsl2591Minimal::ATIME_400MS };
    const uint8_t gains[4] = { Tsl2591Minimal::GAIN_LOW, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::GAIN_HIGH, Tsl2591Minimal::GAIN_MAX };
    for (int a = 0; a < 3; a++) {
        sensor.setIntegrationTime(atimes[a]);           // Set integration time, (atime 0–5) → bool
        for (int g = 0; g < 4; g++) {
            sensor.setGain(gains[g]);                   // Set ADC gain, (gain) → bool
            sensor.readRaw(ch0, ch1);                   // Read both channels, (ch0&, ch1&) → bool
            float lx = sensor.readLux();                // Read illuminance, () → float lux
            if (sensor.lastError() == Tsl2591Minimal::ERR_SATURATED) {
                Serial.print((sensor.getIntegrationTime() + 1) * 100); Serial.print(" ms "); Serial.print(gainName(sensor.getGain())); Serial.println(" saturated");  // Current settings, () → uint8_t
            } else {
                float calc = sensor.luxFromRaw(ch0, ch1, gains[g], atimes[a]);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
                Serial.print((atimes[a] + 1) * 100); Serial.print(" ms "); Serial.print(gainName(gains[g])); Serial.print(" "); Serial.print((double)lx, 2); Serial.print(" lx (formula "); Serial.print((double)calc, 2); Serial.println(")");
            }
        }
    }
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);
    sensor.setGain(Tsl2591Minimal::GAIN_MEDIUM);

    // --- Alarm: report the lux whenever the window is left ---
    // A window of ±50 % around the current channel-0 count with persistence 3
    // ignores short flickers; cover the sensor to trigger it.
    sensor.readRaw(ch0, ch1);
    uint16_t low = (uint16_t)(ch0 / 2);
    uint16_t high = (uint16_t)(ch0 * 3UL / 2 > 65535UL ? 65535UL : ch0 * 3UL / 2);
    sensor.setThresholds(low, high);                    // Set persist window, (low, high, noPersist=false) → bool
    sensor.setPersistence(3);                           // Persist filter, (cycles 0–60) → bool
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_ALS); // Enable interrupt source, (source) → bool
    sensor.onInterrupt(onTsl2591Interrupt);             // Subscribe, (callback(status), intPin=nullptr) → void
    Serial.println("cover the sensor now");
    for (int i = 0; i < 100; i++) {
        sensor.service();                               // Poll and deliver, () → void
        if (g_interrupt) {
            g_interrupt = 0;
            Serial.print("left window: "); Serial.print((double)sensor.readLux(), 2); Serial.println(" lx");
        }
        delay(100);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    for (int i = 0; i < 5; i++) {
        Serial.print("pending 0x"); Serial.println(sensor.pollInterrupt(), HEX);  // Pending sources, () → uint8_t
        delay(1000);
    }
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_ALS);  // Disable interrupt source, (source) → bool

    // --- No-persist interrupt ---
    // The no-persist window fires after a single integration outside it.
    sensor.setThresholds(low, high, true);              // Set no-persist window, (low, high, noPersist=true) → bool
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_NO_PERSIST);  // Enable interrupt source, (source) → bool
    Serial.println("cover the sensor briefly");
    for (int i = 0; i < 5; i++) {
        Serial.print("no-persist pending "); Serial.println((int)sensor.status().npintr);  // Decoded status, () → Status
        delay(1000);
    }
    sensor.clearInterrupt(true);                        // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_NO_PERSIST);  // Disable interrupt source, (source) → bool

    // --- Forced interrupt and sleep-after-interrupt ---
    // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
    // down after an interrupt cycle until the interrupt is cleared.
    sensor.forceInterrupt();                            // Force an interrupt, () → bool
    Tsl2591Full::Status st = sensor.status();           // Decoded status, () → Status
    Serial.print("forced aint "); Serial.print((int)st.aint); Serial.print(" npintr "); Serial.println((int)st.npintr);
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    sensor.setSleepAfterInterrupt(true);                // Sleep after interrupt, (enabled) → bool
    sensor.setSleepAfterInterrupt(false);               // Sleep after interrupt, (enabled) → bool

    // --- Power control and reset ---
    // disable() powers the chip down; enable() restarts conversion and the first
    // reading waits one integration. reset() restores the Minimal defaults.
    sensor.disable();                                   // Power down, () → bool
    Serial.print("valid after disable "); Serial.println((int)sensor.dataValid());  // Integration complete, () → bool
    sensor.enable();                                    // Power up, () → bool
    Serial.print((double)sensor.read(), 2); Serial.println(" lx");              // Read illuminance, () → float lux
    sensor.reset();                                     // Reset the chip, () → bool
    Serial.print("after reset gain "); Serial.print(gainName(sensor.getGain())); Serial.print(" atime "); Serial.println(sensor.getIntegrationTime());  // Current settings, () → uint8_t
}

void loop() {
}
