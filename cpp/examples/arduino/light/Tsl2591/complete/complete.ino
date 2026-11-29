#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Tsl2591Minimal::I2C_ADDRESS);
Tsl2591Full sensor(connection);                     // Create TSL2591 Full driver, (connection)

static void onTsl2591Interrupt(uint8_t status) {
    Serial.print("interrupt 0x"); Serial.println(status, HEX);
}

void setup() {
    Wire.begin();
    Serial.begin(115200);
    bool ok = sensor.init();                            // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    // ERR_ID if ID ≠ 0x50, ERR_TIMEOUT if AVALID does not come up
    int id = sensor.deviceId();                         // Read the ID register, () → int
    // 0x50 for the TSL2591 / TSL25911; -1 on a bus error
    Serial.print("init "); Serial.print((int)ok); Serial.print(" id 0x"); Serial.println(id, HEX);
    float lx = sensor.read();                           // Read illuminance, () → float lux
    // NAN with lastError() = ERR_SATURATED on a saturated channel
    Serial.print("lux "); Serial.print((double)lx, 2); Serial.print(" error "); Serial.println(sensor.lastError());  // Error of the last operation, () → int
    lx = sensor.readLux();                              // Read illuminance, () → float lux
    // same as read()
    uint16_t ch0 = 0, ch1 = 0;
    sensor.readRaw(ch0, ch1);                           // Read both channels, (ch0&, ch1&) → bool
    // one block read at 0xB4: ch0 visible+IR, ch1 IR
    Serial.print("ch0 "); Serial.print((unsigned)ch0); Serial.print(" ch1 "); Serial.println((unsigned)ch1);
    float calc = sensor.luxFromRaw(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // pure computation of the ams formula, no bus access
    float calc2 = Tsl2591Minimal::calculateLux(ch0, ch1, Tsl2591Minimal::GAIN_MEDIUM, Tsl2591Minimal::ATIME_100MS);  // Lux from counts, (ch0, ch1, gain, atime) → float lux
    // static form of luxFromRaw()
    Serial.print("calculated "); Serial.print((double)calc, 2); Serial.print(" "); Serial.print((double)calc2, 2); Serial.println(" lx");
    Serial.print("full scale "); Serial.println((unsigned)Tsl2591Minimal::saturationCount(Tsl2591Minimal::ATIME_100MS));  // Full-scale count, (atime) → uint16_t
    // 36863 at 100 ms, 65535 at 200 ms and longer

    sensor.setGain(Tsl2591Minimal::GAIN_HIGH);          // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → bool
    // ≈ 428×; restarts the integration
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_300MS);  // Set integration time, (atime 0–5) → bool
    // 300 ms; restarts the integration
    Serial.print("gain 0x"); Serial.print(sensor.getGain(), HEX); Serial.print(" atime "); Serial.println(sensor.getIntegrationTime());  // Current settings, () → uint8_t
    // GAIN_LOW 0x00 … GAIN_MAX 0x30; ATIME_100MS 0 … ATIME_600MS 5
    Serial.print("integration "); Serial.print((double)sensor.integrationTime(), 1); Serial.println(" s");  // Integration time, () → float s
    // (ATIME + 1) × 0.1
    int gain = sensor.autoGain();                       // Auto-gain, (minCount=100, maxCount=30000) → int
    // steps the gain until ch0 lies within the limits; -1 on a bus error
    Serial.print("auto gain 0x"); Serial.println(gain, HEX);
    sensor.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);

    bool valid = sensor.dataValid();                    // Integration complete, () → bool
    // STATUS.AVALID
    Tsl2591Full::Status st = sensor.status();           // Decoded status, () → Status
    // avalid, aint, npintr
    Serial.print("valid "); Serial.print((int)valid); Serial.print(" avalid "); Serial.print((int)st.avalid); Serial.print(" aint "); Serial.print((int)st.aint); Serial.print(" npintr "); Serial.println((int)st.npintr);

    sensor.setThresholds(100, 20000);                   // Set persist window, (low, high counts, noPersist=false) → bool
    // AILT/AIHT, compared with channel 0
    sensor.setThresholds(50, 30000, true);              // Set no-persist window, (low, high, noPersist=true) → bool
    // NPAILT/NPAIHT, bypasses the persist filter
    sensor.setPersistence(3);                           // Persist filter, (cycles 0–60) → bool
    // 3 consecutive out-of-range cycles raise AINT
    sensor.setSleepAfterInterrupt(false);               // Sleep after interrupt, (enabled) → bool
    // ENABLE.SAI: power down after an interrupt cycle
    sensor.enableInterrupt(Tsl2591Minimal::SOURCE_ALS); // Enable interrupt source, (source) → bool
    // ENABLE.AIEN drives INT on AINT
    sensor.forceInterrupt();                            // Force an interrupt, () → bool
    // special function 0xE4 sets AINT and NPINTR
    uint8_t pending = sensor.pollInterrupt();           // Pending sources, () → uint8_t
    // reads STATUS and clears what it reports
    Serial.print("pending 0x"); Serial.println(pending, HEX);
    sensor.clearInterrupt(false, true);                 // Clear interrupts, (noPersist=false, both=false) → bool
    // 0xE6 ALS, 0xEA no-persist, 0xE7 both
    sensor.onInterrupt(onTsl2591Interrupt);             // Subscribe, (callback(status), intPin=nullptr) → void
    // falling edge on INT; without a pin call service()
    for (int i = 0; i < 20; i++) {
        sensor.service();                               // Poll and deliver, () → void
        // calls the callback when pollInterrupt() reports a source
        delay(500);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    sensor.disableInterrupt(Tsl2591Minimal::SOURCE_ALS | Tsl2591Minimal::SOURCE_NO_PERSIST);  // Disable interrupt sources, (source) → bool
    // clears ENABLE.AIEN / NPIEN

    sensor.disable();                                   // Power down, () → bool
    // ENABLE.PON = AEN = 0
    sensor.enable();                                    // Power up, () → bool
    // ENABLE.PON | AEN; first data after one integration
    sensor.setGain(Tsl2591Minimal::GAIN_LOW);
    sensor.reset();                                     // Reset the chip, () → bool
    // CONFIG.SRESET, then the Minimal defaults again
    Serial.print("after reset "); Serial.print((double)sensor.read(), 2); Serial.println(" lx");
}

void loop() {
}
