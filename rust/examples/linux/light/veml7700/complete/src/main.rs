// Complete example: exercise every method of Veml7700Full — lux, raw and
// WHITE counts, gain, integration time, persistence, threshold window and
// flags, power saving, shutdown/wake, device ID and auto-ranging.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{Veml7700Full, VEML7700_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Veml7700Full::new(dev, Delay, VEML7700_I2C_ADDRESS);   // Create VEML7700 Full driver, (i2c, delay, addr=0x10)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()
    // checks ID, gain ×1, 100 ms, powered on

    println!("id 0x{:04X}", sensor.read_id().unwrap());                     // Read the ID register, () → u16
    // 0xC481 for the 0x10 part
    println!("{:.2} lx", sensor.read_lux().unwrap());                       // Read illuminance, () → f32 lx
    // raw × resolution, linear
    println!("raw {}", sensor.read_raw().unwrap());                         // Read ALS count, () → u16
    // 0–65535
    println!("white {}", sensor.read_white().unwrap());                     // Read WHITE count, () → u16
    // 0–65535, no lux conversion
    println!("resolution {}", sensor.resolution());                         // Resolution, () → f32 lx per count
    // 0.0672 at gain ×1, 100 ms

    sensor.set_gain(2.0).unwrap();                                          // Gain, (gain 0.125/0.25/1/2) → ()
    // waits two integration times
    println!("gain {}", sensor.get_gain());                                 // Gain, () → f32
    // current ALS_GAIN
    sensor.set_integration_time(200).unwrap();                              // Integration time, (ms 25/50/100/200/400/800) → ()
    // waits two integration times
    println!("integration {} ms", sensor.get_integration_time());           // Integration time, () → u16 ms
    // current ALS_IT
    sensor.set_gain(1.0).unwrap();                                          // Gain, (gain) → ()
    // back to the default
    sensor.set_integration_time(100).unwrap();                              // Integration time, (ms) → ()
    // back to the default

    sensor.set_persistence(4).unwrap();                                     // Persistence, (count 1/2/4/8) → ()
    // crossings needed before a flag is set
    sensor.set_thresholds(100, 20000).unwrap();                             // Threshold window, (low, high) → ()
    // raw counts, ALS_WL / ALS_WH
    println!("window {:?}", sensor.get_thresholds().unwrap());              // Threshold window, () → (u16, u16)
    // (low, high) raw counts
    sensor.enable_threshold_flags(true).unwrap();                           // Threshold flags, (enable) → ()
    // ALS_INT_EN; no interrupt pin
    sleep(Duration::from_millis(500));
    println!("flags 0x{:04X}", sensor.read_interrupt_flags().unwrap());     // Threshold flags, () → u16
    // 0x8000 low, 0x4000 high
    sensor.enable_threshold_flags(false).unwrap();                          // Threshold flags, (enable) → ()
    // flags off again

    sensor.set_power_saving(2, true).unwrap();                              // Power saving, (mode 1–4, enable) → ()
    // refresh 1100 ms at 100 ms integration
    sensor.set_power_saving(2, false).unwrap();                             // Power saving, (mode, enable) → ()
    // back to continuous measurement

    sensor.shutdown().unwrap();                                             // Shut down, () → ()
    // ALS_SD = 1, 0.5 µA, last data kept
    sensor.wake().unwrap();                                                 // Wake, () → ()
    // ALS_SD = 0, waits one integration time

    println!("auto {:.2} lx", sensor.auto_range().unwrap());                // Auto range, () → f32 lx
    // keeps the count within 1000–30000
}
