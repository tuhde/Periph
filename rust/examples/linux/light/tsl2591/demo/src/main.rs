// Demo: a wide-range light meter.
// Prints the ID, reads raw counts and lux once a second for 15 s at medium
// gain, auto-gains while you cover and uncover the sensor, compares the lux
// estimate across all gains and three integration times, sets a threshold
// window with persistence 3 and reports the lux whenever it is left, shows the
// no-persist interrupt, forced interrupts, sleep-after-interrupt, power
// control and reset.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{
    Tsl2591Full, TSL2591_ATIME_100MS, TSL2591_ATIME_200MS, TSL2591_ATIME_400MS, TSL2591_AUTO_GAIN_MAX_COUNT,
    TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_GAIN_HIGH, TSL2591_GAIN_LOW, TSL2591_GAIN_MAX, TSL2591_GAIN_MEDIUM,
    TSL2591_I2C_ADDRESS, TSL2591_SOURCE_ALS, TSL2591_SOURCE_NO_PERSIST,
};
use std::thread::sleep;
use std::time::Duration;

fn gain_name(gain: u8) -> &'static str {
    match gain {
        TSL2591_GAIN_LOW => "low",
        TSL2591_GAIN_MEDIUM => "medium",
        TSL2591_GAIN_HIGH => "high",
        _ => "max",
    }
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Tsl2591Full::new(dev, Delay, TSL2591_I2C_ADDRESS);     // Create TSL2591 Full driver, (i2c, delay, addr=0x29)
    sensor.init().expect("init");                                          // Run initialization sequence, () → ()
    println!("ID 0x{:02X}", sensor.device_id().expect("id"));              // Read the ID register, () → u8

    // --- Light meter at the default medium gain ---
    // Medium gain and 100 ms suit indoor light; both channels are read in one
    // block so the pair always belongs to the same integration.
    for _ in 0..15 {
        let (ch0, ch1) = sensor.read_raw().expect("raw");                  // Read both channels, () → (u16, u16)
        let lux = sensor.read();                                           // Read illuminance, () → f32 lux
        println!("ch0 {:5}  ch1 {:5}  {:?} lx", ch0, ch1, lux);
        sleep(Duration::from_secs(1));
    }

    // --- Auto-gain: cover and uncover the sensor ---
    // The gain steps up in darkness and down in bright light until channel 0
    // lies between 100 and 30 000 counts.
    for _ in 0..10 {
        let gain = sensor.auto_gain(TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_AUTO_GAIN_MAX_COUNT).expect("auto");  // Auto-gain, (min_count=100, max_count=30000) → u8
        let lux = sensor.read_lux();                                       // Read illuminance, () → f32 lux
        println!("gain {:6}  {:.1} s  {:?} lx", gain_name(gain), sensor.integration_time(), lux);  // Integration time, () → f32 s
        sleep(Duration::from_secs(1));
    }

    // --- Compare the lux estimate across settings on a constant light ---
    // Every gain/integration pair should give about the same lux; saturated
    // settings are reported instead of a meaningless value.
    for atime in [TSL2591_ATIME_100MS, TSL2591_ATIME_200MS, TSL2591_ATIME_400MS] {
        sensor.set_integration_time(atime).expect("atime");                // Set integration time, (atime 0–5) → ()
        for gain in [TSL2591_GAIN_LOW, TSL2591_GAIN_MEDIUM, TSL2591_GAIN_HIGH, TSL2591_GAIN_MAX] {
            sensor.set_gain(gain).expect("gain");                          // Set ADC gain, (gain) → ()
            let (ch0, ch1) = sensor.read_raw().expect("raw");              // Read both channels, () → (u16, u16)
            let ms = (sensor.get_integration_time() as u32 + 1) * 100;     // Current integration setting, () → u8
            match sensor.read_lux() {                                      // Read illuminance, () → f32 lux
                Ok(lux) => {
                    let calc = sensor.lux_from_raw(ch0, ch1, gain, atime);  // Lux from counts, (ch0, ch1, gain, atime) → Option<f32> lux
                    println!("{} ms  {:6}  {:.2} lx  (formula {:?})", ms, gain_name(sensor.get_gain()), lux, calc);  // Current gain, () → u8
                }
                Err(_) => println!("{} ms  {:6}  saturated", ms, gain_name(gain)),
            }
        }
    }
    sensor.set_integration_time(TSL2591_ATIME_100MS).expect("atime");
    sensor.set_gain(TSL2591_GAIN_MEDIUM).expect("gain");

    // --- Alarm: report the lux whenever the window is left ---
    // A window of ±50 % around the current channel-0 count with persistence 3
    // ignores short flickers; cover the sensor to trigger it. Without an INT
    // pin the application polls once per integration time.
    let (ch0, _) = sensor.read_raw().expect("raw");
    let low = ch0 / 2;
    let high = ((ch0 as u32) * 3 / 2).min(65535) as u16;
    sensor.set_thresholds(low, high, false).expect("thr");                 // Set persist window, (low, high, no_persist=false) → ()
    sensor.set_persistence(3).expect("persist");                           // Persist filter, (cycles 0–60) → ()
    sensor.clear_interrupt(false, true).expect("clear");                   // Clear interrupts, (no_persist=false, both=false) → ()
    sensor.enable_interrupt(TSL2591_SOURCE_ALS).expect("int");             // Enable interrupt source, (source) → ()
    println!("cover the sensor now");
    for _ in 0..100 {
        if sensor.poll_interrupt().expect("poll") != 0 {                   // Pending sources, () → u8
            println!("left window: {:?} lx", sensor.read_lux());
        }
        sleep(Duration::from_millis(100));
    }
    sensor.disable_interrupt(TSL2591_SOURCE_ALS).expect("int");            // Disable interrupt source, (source) → ()

    // --- No-persist interrupt ---
    // The no-persist window fires after a single integration outside it.
    sensor.set_thresholds(low, high, true).expect("thr");                  // Set no-persist window, (low, high, no_persist=true) → ()
    sensor.enable_interrupt(TSL2591_SOURCE_NO_PERSIST).expect("int");      // Enable interrupt source, (source) → ()
    println!("cover the sensor briefly");
    for _ in 0..5 {
        println!("no-persist pending {}", sensor.status().expect("status").npintr);  // Decoded status, () → Tsl2591Status
        sleep(Duration::from_secs(1));
    }
    sensor.clear_interrupt(true, false).expect("clear");                   // Clear interrupts, (no_persist=false, both=false) → ()
    sensor.disable_interrupt(TSL2591_SOURCE_NO_PERSIST).expect("int");     // Disable interrupt source, (source) → ()

    // --- Forced interrupt and sleep-after-interrupt ---
    // 0xE4 sets both interrupt flags by software; with SAI set the chip powers
    // down after an interrupt cycle until the interrupt is cleared.
    sensor.force_interrupt().expect("force");                              // Force an interrupt, () → ()
    println!("forced {:?}", sensor.status().expect("status"));             // Decoded status, () → Tsl2591Status
    sensor.clear_interrupt(false, true).expect("clear");                   // Clear interrupts, (no_persist=false, both=false) → ()
    sensor.set_sleep_after_interrupt(true).expect("sai");                  // Sleep after interrupt, (enabled) → ()
    sensor.set_sleep_after_interrupt(false).expect("sai");                 // Sleep after interrupt, (enabled) → ()

    // --- Power control and reset ---
    // disable() powers the chip down; enable() restarts conversion and the first
    // reading waits one integration. reset() restores the Minimal defaults.
    sensor.disable().expect("disable");                                    // Power down, () → ()
    println!("valid after disable {}", sensor.data_valid().expect("valid"));  // Integration complete, () → bool
    sensor.enable().expect("enable");                                      // Power up, () → ()
    println!("{:?} lx", sensor.read());                                    // Read illuminance, () → f32 lux
    sensor.reset().expect("reset");                                        // Reset the chip, () → ()
    println!("after reset gain {} atime {}", gain_name(sensor.get_gain()), sensor.get_integration_time());  // Current settings, () → u8
}
