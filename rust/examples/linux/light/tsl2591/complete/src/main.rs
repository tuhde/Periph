// Complete example: exercise every method in the public API.
// Reads lux and the raw channel counts, changes gain and integration time,
// auto-gains, computes lux from raw counts, reads the status, programs both
// threshold windows, persistence and sleep-after-interrupt, uses the
// special-function interrupt commands and interrupt polling, then powers
// down, up and resets the chip.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{
    tsl2591_calculate_lux, tsl2591_saturation_count, Tsl2591Full, TSL2591_ATIME_100MS, TSL2591_ATIME_300MS,
    TSL2591_AUTO_GAIN_MAX_COUNT, TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_GAIN_HIGH, TSL2591_GAIN_LOW, TSL2591_GAIN_MEDIUM,
    TSL2591_I2C_ADDRESS, TSL2591_SOURCE_ALS, TSL2591_SOURCE_NO_PERSIST,
};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Tsl2591Full::new(dev, Delay, TSL2591_I2C_ADDRESS);     // Create TSL2591 Full driver, (i2c, delay, addr=0x29)
    sensor.init().expect("init");                                          // Run initialization sequence, () → ()
    // checks ID 0x50, CONFIG ← 0x10 (medium, 100 ms), ENABLE ← 0x03, waits for AVALID

    println!("ID 0x{:02X}", sensor.device_id().expect("id"));              // Read the ID register, () → u8
    // 0x50 for the TSL2591 / TSL25911
    println!("{:?}", sensor.read());                                       // Read illuminance, () → f32 lux
    // Err(Saturated { ch0, ch1 }) on a saturated channel
    println!("{:?}", sensor.read_lux());                                   // Read illuminance, () → f32 lux
    // same as read()
    let (ch0, ch1) = sensor.read_raw().expect("raw");                      // Read both channels, () → (u16, u16)
    // one block read at 0xB4: ch0 visible+IR, ch1 IR
    println!("ch0 {} ch1 {}", ch0, ch1);
    println!("{:?}", sensor.lux_from_raw(ch0, ch1, TSL2591_GAIN_MEDIUM, TSL2591_ATIME_100MS));  // Lux from counts, (ch0, ch1, gain, atime) → Option<f32> lux
    // pure computation of the ams formula, no bus access
    println!("{:?}", tsl2591_calculate_lux(ch0, ch1, TSL2591_GAIN_MEDIUM, TSL2591_ATIME_100MS));  // Lux from counts, (ch0, ch1, gain, atime) → Option<f32> lux
    // free-function form of lux_from_raw()
    println!("full scale {}", tsl2591_saturation_count(TSL2591_ATIME_100MS));  // Full-scale count, (atime) → u16
    // 36863 at 100 ms, 65535 at 200 ms and longer

    sensor.set_gain(TSL2591_GAIN_HIGH).expect("gain");                     // Set ADC gain, (gain GAIN_LOW…GAIN_MAX) → ()
    // ≈ 428×; restarts the integration
    println!("gain 0x{:02X}", sensor.get_gain());                          // Current gain, () → u8
    // GAIN_LOW 0x00 … GAIN_MAX 0x30
    sensor.set_integration_time(TSL2591_ATIME_300MS).expect("atime");      // Set integration time, (atime 0–5) → ()
    // 300 ms; restarts the integration
    println!("atime {}", sensor.get_integration_time());                   // Current integration setting, () → u8
    // ATIME_100MS 0 … ATIME_600MS 5
    println!("{:.1} s", sensor.integration_time());                        // Integration time, () → f32 s
    // (ATIME + 1) × 0.1
    let gain = sensor.auto_gain(TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_AUTO_GAIN_MAX_COUNT).expect("auto");  // Auto-gain, (min_count=100, max_count=30000) → u8
    // steps the gain until ch0 lies within the limits
    println!("auto gain 0x{:02X}", gain);
    sensor.set_integration_time(TSL2591_ATIME_100MS).expect("atime");

    println!("valid {}", sensor.data_valid().expect("valid"));             // Integration complete, () → bool
    // STATUS.AVALID
    println!("{:?}", sensor.status().expect("status"));                    // Decoded status, () → Tsl2591Status
    // avalid, aint, npintr

    sensor.set_thresholds(100, 20000, false).expect("thr");                // Set persist window, (low, high counts, no_persist=false) → ()
    // AILT/AIHT, compared with channel 0
    sensor.set_thresholds(50, 30000, true).expect("thr");                  // Set no-persist window, (low, high, no_persist=true) → ()
    // NPAILT/NPAIHT, bypasses the persist filter
    sensor.set_persistence(3).expect("persist");                           // Persist filter, (cycles 0–60) → ()
    // 3 consecutive out-of-range cycles raise AINT
    sensor.set_sleep_after_interrupt(false).expect("sai");                 // Sleep after interrupt, (enabled) → ()
    // ENABLE.SAI: power down after an interrupt cycle
    sensor.enable_interrupt(TSL2591_SOURCE_ALS).expect("int");             // Enable interrupt source, (source) → ()
    // ENABLE.AIEN drives INT on AINT
    sensor.force_interrupt().expect("force");                              // Force an interrupt, () → ()
    // special function 0xE4 sets AINT and NPINTR
    println!("pending 0x{:02X}", sensor.poll_interrupt().expect("poll"));  // Pending sources, () → u8
    // reads STATUS and clears what it reports
    sensor.clear_interrupt(false, true).expect("clear");                   // Clear interrupts, (no_persist=false, both=false) → ()
    // 0xE6 ALS, 0xEA no-persist, 0xE7 both
    for _ in 0..20 {
        let pending = sensor.poll_interrupt().expect("poll");              // Pending sources, () → u8
        // poll once per integration; the application wires an INT edge if it has one
        if pending != 0 {
            println!("interrupt 0x{:02X}", pending);
        }
        sleep(Duration::from_millis(500));
    }
    sensor.disable_interrupt(TSL2591_SOURCE_ALS | TSL2591_SOURCE_NO_PERSIST).expect("int");  // Disable interrupt sources, (source) → ()
    // clears ENABLE.AIEN / NPIEN

    sensor.disable().expect("disable");                                    // Power down, () → ()
    // ENABLE.PON = AEN = 0
    sensor.enable().expect("enable");                                      // Power up, () → ()
    // ENABLE.PON | AEN; first data after one integration
    sensor.set_gain(TSL2591_GAIN_LOW).expect("gain");
    sensor.reset().expect("reset");                                        // Reset the chip, () → ()
    // CONFIG.SRESET, then the Minimal defaults again
    println!("after reset {:?}", sensor.read());
}
