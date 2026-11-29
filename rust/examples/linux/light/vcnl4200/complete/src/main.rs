// Complete example: exercise every method of Vcnl4200Full — proximity, lux,
// raw ALS / white channels, ALS and PS configuration, thresholds,
// cancellation, active force, logic output, ID, status and interrupts.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::light::{
    vcnl4200_als_max_range, vcnl4200_als_sensitivity, Vcnl4200Full, VCNL4200_I2C_ADDRESS, VCNL4200_SOURCE_ALS_HIGH,
    VCNL4200_SOURCE_ALS_LOW, VCNL4200_SOURCE_PS_AWAY, VCNL4200_SOURCE_PS_CLOSE,
};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Vcnl4200Full::new(dev, Delay, VCNL4200_I2C_ADDRESS);   // Create VCNL4200 Full driver, (i2c, delay, addr=0x51)
    sensor.init().expect("init");                                           // Run initialization sequence, () → ()
    // checks ID 0x1058, ALS 50 ms on, PS 16 bit / duty 1/160 / 50 mA on

    println!("id 0x{:04X}", sensor.device_id().unwrap());                   // Read the ID register, () → u16
    // 0x1058 for the VCNL4200 (bits 11:8 = version code)
    println!("proximity {}", sensor.read_proximity().unwrap());             // Read proximity, () → u16 counts
    // PS_DATA; larger = closer
    println!("{:.2} lx", sensor.read_lux().unwrap());                       // Read ambient light, () → f32 lux
    // ALS_DATA × sensitivity of the current integration time
    println!("als {}", sensor.read_als().unwrap());                         // Read raw ALS, () → u16 counts
    // ALS_DATA, 0–65535
    println!("white {}", sensor.read_white().unwrap());                     // Read raw white channel, () → u16 counts
    // WHITE_DATA, 0–65535
    println!("{:?} {:?}", vcnl4200_als_sensitivity(400), vcnl4200_als_max_range(400));  // ALS resolution / range, (milliseconds) → Option<f32>
    // 0.003 lx/count and 197 lx at 400 ms; None for an invalid time

    sensor.set_als_integration_time(100).unwrap();                          // ALS integration time, (milliseconds 50/100/200/400) → ()
    // 100 ms = 0.012 lx/count, 786 lx range
    println!("als it {} ms", sensor.get_als_integration_time().unwrap());   // ALS integration time, () → u16 ms
    // read back from ALS_CONF
    sensor.set_als_persistence(2).unwrap();                                 // ALS persistence, (count 1/2/4/8) → ()
    // consecutive results outside the window
    sensor.set_als_interrupt_channel(false).unwrap();                     // ALS interrupt channel, (white) → ()
    // false = ALS channel, true = white channel
    sensor.set_als_thresholds(1000, 20000).unwrap();                        // ALS window, (low, high counts) → ()
    // counts = lux / sensitivity
    println!("als window {:?}", sensor.get_als_thresholds().unwrap());      // ALS window, () → (u16, u16)
    // ALS_THDL, ALS_THDH
    sensor.als_disable().unwrap();                                          // ALS off, () → ()
    // ALS_SD = 1
    sensor.als_enable().unwrap();                                           // ALS on, () → ()
    // ALS_SD = 0; next result after one integration

    sensor.set_ps_resolution(16).unwrap();                                  // PS resolution, (bits 12/16) → ()
    // set before the thresholds
    sensor.set_ps_duty(160).unwrap();                                       // IRED duty, (ratio 160/320/640/1280) → ()
    // on/off ratio 1/160
    sensor.set_ps_integration_time(2.0).unwrap();                           // PS integration time, (t 1/1.5/2/4/8/9) → ()
    // in units of T
    sensor.set_ps_persistence(2).unwrap();                                  // PS persistence, (count 1–4) → ()
    // consecutive hits for an interrupt
    sensor.set_ps_multi_pulse(2).unwrap();                                  // Multi-pulse, (count 1/2/4/8) → ()
    // IRED pulses per measurement
    sensor.set_led_current(100).unwrap();                                   // IRED current, (milliamperes 50–200) → ()
    // 50, 75, 100, 120, 140, 160, 180 or 200 mA
    sensor.set_ps_thresholds(1000, 3000).unwrap();                          // PS window, (low away, high close) → ()
    // InvalidArgument above 4095 at 12 bit
    println!("ps window {:?}", sensor.get_ps_thresholds().unwrap());        // PS window, () → (u16, u16)
    // PS_THDL, PS_THDH
    sensor.set_ps_cancellation(0).unwrap();                                 // Cancellation, (level 0–65535) → ()
    // subtracted from every PS result
    sensor.set_ps_sunlight(true, false, false, false).unwrap();             // Sunlight, (cancel, double_immunity, capability_1_5x, output_ff) → ()
    // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
    sensor.set_ps_smart_persistence(true).unwrap();                         // Smart persistence, (on) → ()
    // faster response with persistence > 1
    sensor.ps_disable().unwrap();                                           // PS off, () → ()
    // PS_SD = 1
    sensor.ps_enable().unwrap();                                            // PS on, () → ()
    // PS_SD = 0

    sensor.set_ps_active_force(true).unwrap();                              // Active-force mode, (on) → ()
    // PS measures only on trigger
    println!("triggered {}", sensor.trigger_ps().unwrap());                 // One PS measurement, () → u16 counts
    // writes PS_TRIG, waits 20 ms, reads PS_DATA
    sensor.set_ps_active_force(false).unwrap();
    sensor.set_ps_logic_output(true).unwrap();                              // Logic-output mode, (on) → ()
    // INT low while close, high once away
    sleep(Duration::from_secs(1));
    sensor.set_ps_logic_output(false).unwrap();

    println!("status 0x{:02X}", sensor.status().unwrap());                  // Interrupt flags, () → u8
    // INT_FLAG high byte; reading clears it
    sensor.enable_interrupt(VCNL4200_SOURCE_ALS_HIGH | VCNL4200_SOURCE_PS_CLOSE).unwrap();  // Enable sources, (source) → ()
    // ALS_INT_EN covers both ALS sources; LogicOutputMode error for ALS in logic-output mode
    for _ in 0..100 {
        let flags = sensor.poll_interrupt().unwrap();                       // Pending flags, () → u8
        // reads and clears INT_FLAG; call it on an INT edge or from a timer
        if flags != 0 {
            println!("interrupt 0x{:02X}", flags);
        }
        sleep(Duration::from_millis(100));
    }
    sensor.disable_interrupt(VCNL4200_SOURCE_ALS_HIGH | VCNL4200_SOURCE_ALS_LOW
        | VCNL4200_SOURCE_PS_CLOSE | VCNL4200_SOURCE_PS_AWAY).unwrap();     // Disable sources, (source) → ()
    // clears ALS_INT_EN and PS_INT
}
