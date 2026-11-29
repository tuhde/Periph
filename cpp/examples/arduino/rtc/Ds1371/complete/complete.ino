#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Ds1371Minimal::I2C_ADDRESS);
Ds1371Full rtc(connection);                          // Create DS1371 Full driver, (connection)

static void show(const char* label, unsigned long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    char buf[48];
    snprintf(buf, sizeof(buf), "%04u-%02u-%02uT%02u:%02u:%02uZ weekday %u", dt.year, dt.month, dt.day,
             dt.hour, dt.minute, dt.second, dt.weekday);
    Serial.print(label); Serial.print(' '); Serial.println(buf);
}
static void onAlarm(uint8_t status) {
    Serial.print("alarm status 0x"); Serial.println(status, HEX);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();

    rtc.setSeconds(1798761600UL);                        // Write 32-bit counter, (seconds) → void
                                                          // one 4-byte write; resets the divider chain and clears OSF
    show("seconds", rtc.getSeconds());                   // Read 32-bit counter, () → uint32_t s
    Ds1371Minimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write UTC date/time, (DateTime) → bool
                                                          // converted to Unix seconds; weekday is only range-checked
    rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
    showDt("utc", dt);

    show("osf", rtc.oscillatorStopped());                // Read oscillator stop flag, () → bool
    rtc.clearOscillatorFlag();                           // Clear OSF, () → void
    rtc.stopOscillator();                                // Stop oscillator (EOSC = 1), () → void
                                                          // low-power standby; the counter halts and OSF is set
    rtc.startOscillator();                               // Start oscillator (EOSC = 0), () → void
    show("control", rtc.getControl());                   // Read CONTROL, () → uint8_t

    rtc.setSquareWave(1);                                // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768, 0 off) → bool
                                                          // INTCN = 0; 0 selects interrupt mode with AIE = 0 (pin idle)

    rtc.disableAlarm();                                  // Disable counter (WACE = AIE = 0), () → void
    const uint8_t ram[3] = {0x12, 0x34, 0x56};
    rtc.writeRam(ram);                                   // Write the 3 counter bytes as RAM, (data[3]) → void
    uint8_t back[3];
    rtc.readRam(back);                                   // Read the 3 counter bytes as RAM, (data[3]) → void
    show("ram0", back[0]);

    rtc.setAlarm(5, true);                               // Periodic alarm, (seconds: 1..16777215, enableInterrupt) → bool
                                                          // AF is set every 5 s; SQW/INT low until AF is cleared
    show("af", rtc.alarmFlag());                         // Read AF, () → bool
    rtc.clearAlarmFlag();                                // Clear AF, () → void

    rtc.setWatchdog(2048);                               // Arm watchdog, (ticks: 1..16777215) → bool
                                                          // timeout = ticks / 4096 s = 0.5 s; WDS must be low
    rtc.feedWatchdog();                                  // Reload watchdog, () → void
    show("watchdog", rtc.getWatchdog());                 // Read counter seed, () → uint32_t
                                                          // reading the counter also reloads the watchdog

    rtc.onInterrupt(onAlarm);                            // Subscribe to interrupts, (callback, intPin = nullptr) → void
                                                          // callback gets the pre-clear STATUS byte when AF was set
    rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);       // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → bool
    show("status", rtc.pollInterrupt());                 // Read STATUS and clear AF, () → uint8_t
    rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);      // Clear AIE, WACE and INTCN, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}

void loop() {
}
