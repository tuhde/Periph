// Demo: presence-activated display light. Prints the ID and settings, reads
// proximity and lux every 0.2 s for 10 s, calibrates the cancellation with
// nothing in front of the sensor, reports close/away and room-light events
// for 15 s, steps through the ALS integration times, the PS resolutions and
// IRED currents, shows active-force mode and the logic output, then powers
// both sensors down.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{
    vcnl4200_als_max_range, vcnl4200_als_sensitivity, Vcnl4200Full, VCNL4200_FLAG_PS_SATURATED, VCNL4200_FLAG_SUNLIGHT_PROTECT, VCNL4200_I2C_ADDRESS,
    VCNL4200_SOURCE_ALS_HIGH, VCNL4200_SOURCE_ALS_LOW, VCNL4200_SOURCE_PS_AWAY, VCNL4200_SOURCE_PS_CLOSE,
};
use std::thread::sleep;
use std::time::Duration;

const ALL: u8 = VCNL4200_SOURCE_PS_CLOSE | VCNL4200_SOURCE_PS_AWAY | VCNL4200_SOURCE_ALS_HIGH | VCNL4200_SOURCE_ALS_LOW;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Vcnl4200Full::new(dev, Delay, VCNL4200_I2C_ADDRESS);   // Create VCNL4200 Full driver, (i2c, delay, addr=0x51)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()
    println!("ID 0x{:04X}", sensor.device_id().unwrap());                   // Read the ID register, () → u16
    println!("ALS integration {} ms", sensor.get_als_integration_time().unwrap());  // ALS integration time, () → u16 ms

    /* Live readings: move a hand towards the sensor. The proximity count
       rises as more IRED light is reflected; the lux value follows the room. */
    for _ in 0..50 {
        let p = sensor.read_proximity().unwrap();                           // Read proximity, () → u16 counts
        let lx = sensor.read_lux().unwrap();                                // Read ambient light, () → f32 lux
        let w = sensor.read_white().unwrap();                               // Read raw white channel, () → u16 counts
        let a = sensor.read_als().unwrap();                                 // Read raw ALS, () → u16 counts
        println!("proximity {:5}  {:8.1} lx  white {:5}  als {:5}", p, lx, w, a);
        sleep(Duration::from_millis(200));
    }

    /* Calibrate the cancellation: with nothing in front of the sensor the
       count is cross talk from the cover glass; subtracting it makes
       "no target" read close to 0. */
    println!("remove any object in front of the sensor");
    sleep(Duration::from_secs(3));
    let mut sum: u32 = 0;
    for _ in 0..8 {
        sum += sensor.read_proximity().unwrap() as u32;
    }
    sensor.set_ps_cancellation((sum / 8) as u16).unwrap();                  // Cancellation, (level 0–65535) → ()
    println!("cancellation level {}", sum / 8);

    /* Close/away window: above the high threshold the PS reports "close",
       below the low threshold "away"; persistence 2 ignores single noisy
       samples and smart persistence keeps the response fast. The ALS window
       reports a change of the room light. */
    sensor.set_ps_thresholds(300, 1000).unwrap();                           // PS window, (low away, high close) → ()
    println!("PS window {:?}", sensor.get_ps_thresholds().unwrap());        // PS window, () → (u16, u16)
    sensor.set_ps_persistence(2).unwrap();                                  // PS persistence, (count 1–4) → ()
    sensor.set_ps_smart_persistence(true).unwrap();                         // Smart persistence, (on) → ()
    sensor.set_ps_sunlight(true, true, false, false).unwrap();              // Sunlight, (cancel, double_immunity, capability_1_5x, output_ff) → ()
    let als = sensor.read_als().unwrap();
    sensor.set_als_thresholds(als / 2, als.saturating_mul(2)).unwrap();     // ALS window, (low, high counts) → ()
    println!("ALS window {:?}", sensor.get_als_thresholds().unwrap());      // ALS window, () → (u16, u16)
    sensor.set_als_persistence(4).unwrap();                                 // ALS persistence, (count 1/2/4/8) → ()
    sensor.set_als_interrupt_channel(false).unwrap();                     // ALS interrupt channel, (white) → ()
    sensor.status().unwrap();                                               // Interrupt flags, () → u8 (clears stale flags)
    sensor.enable_interrupt(ALL).unwrap();                                  // Enable sources, (source) → ()
    println!("wave a hand in front of the sensor for 15 s");
    for _ in 0..150 {
        let flags = sensor.poll_interrupt().unwrap();                       // Pending flags, () → u8
        if flags & VCNL4200_SOURCE_PS_CLOSE != 0 { println!("close: wake the display"); }
        if flags & VCNL4200_SOURCE_PS_AWAY != 0 { println!("away: dim the display"); }
        if flags & (VCNL4200_SOURCE_ALS_HIGH | VCNL4200_SOURCE_ALS_LOW) != 0 {
            println!("room light changed: {:.1} lx", sensor.read_lux().unwrap());
        }
        if flags & VCNL4200_FLAG_SUNLIGHT_PROTECT != 0 { println!("PS sunlight protection"); }
        if flags & VCNL4200_FLAG_PS_SATURATED != 0 { println!("PS saturated"); }
        sleep(Duration::from_millis(100));
    }
    sensor.disable_interrupt(ALL).unwrap();                                 // Disable sources, (source) → ()

    /* ALS integration times: longer integration gives finer resolution but a
       smaller range. */
    for ms in [50u16, 100, 200, 400] {
        sensor.set_als_integration_time(ms).unwrap();                       // ALS integration time, (milliseconds) → ()
        sleep(Duration::from_millis(ms as u64 * 2));
        println!("{:3} ms  {:.4} lx/count  range {:7.1} lx  {:8.2} lx", ms,
                 vcnl4200_als_sensitivity(ms).unwrap(), vcnl4200_als_max_range(ms).unwrap(), sensor.read_lux().unwrap());
    }
    sensor.set_als_integration_time(50).unwrap();

    /* PS resolution and IRED current: 12-bit output saturates at 4095; a
       higher IRED current reaches further but costs current (average = pulse
       current × duty ratio). */
    for bits in [12u8, 16] {
        sensor.set_ps_resolution(bits).unwrap();                            // PS resolution, (bits 12/16) → ()
        for ma in [50u8, 75, 100, 120, 140, 160, 180, 200] {
            sensor.set_led_current(ma).unwrap();                            // IRED current, (milliamperes) → ()
            sleep(Duration::from_millis(50));
            println!("{} bit  {:3} mA  proximity {:5}", bits, ma, sensor.read_proximity().unwrap());
        }
    }
    sensor.set_led_current(50).unwrap();
    sensor.set_ps_duty(320).unwrap();                                       // IRED duty, (ratio 160/320/640/1280) → ()
    sensor.set_ps_integration_time(1.5).unwrap();                           // PS integration time, (t) → ()
    sensor.set_ps_multi_pulse(2).unwrap();                                  // Multi-pulse, (count 1/2/4/8) → ()

    /* Active force: the PS stays in standby and measures only when
       triggered, the lowest-power way to sample proximity. */
    sensor.set_ps_active_force(true).unwrap();                              // Active-force mode, (on) → ()
    for _ in 0..5 {
        println!("triggered proximity {}", sensor.trigger_ps().unwrap());   // One PS measurement, () → u16 counts
        sleep(Duration::from_millis(500));
    }
    sensor.set_ps_active_force(false).unwrap();

    /* Logic output: INT follows the close/away state directly, e.g. to gate
       a backlight without the host. */
    sensor.set_ps_logic_output(true).unwrap();                              // Logic-output mode, (on) → ()
    println!("INT is now a close/away output for 5 s");
    sleep(Duration::from_secs(5));
    sensor.set_ps_logic_output(false).unwrap();

    /* Shut down: both sensors stop measuring; the IRED is off. */
    sensor.ps_disable().unwrap();                                           // PS off, () → ()
    sensor.als_disable().unwrap();                                          // ALS off, () → ()
    sensor.ps_enable().unwrap();                                            // PS on, () → ()
    sensor.als_enable().unwrap();                                           // ALS on, () → ()
    sensor.ps_disable().unwrap();
    sensor.als_disable().unwrap();
    println!("both sensors shut down");
}
