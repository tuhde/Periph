//! Demo example for the AK8975 — digital compass with self-test, hard-iron calibration, heading and status flags.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Ak8975Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0C);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }


    // Create AK8975 driver, (i2c, delay, addr=0x0C) → Ak8975Full
    let mut chip = Ak8975Full::new(bus, delay, addr);
    // Check WIA, read the fuse-ROM sensitivity, () → Result<()>
    chip.init().expect("init");

    // --- Identity ---
    // Device ID, () → Result<u8> / AKM device information, () → Result<u8>
    println!("WIA 0x{:02x}, INFO 0x{:02x}", chip.who_am_i().unwrap_or(0), chip.info().unwrap_or(0));
    // Fuse-ROM sensitivity values, () → (asax, asay, asaz)
    println!("sensitivity ASAX/Y/Z {:?}", chip.read_sensitivity());

    // --- Self-test ---
    // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
    // Self-test, () → Result<(passed, (x, y, z))>
    match chip.self_test() {
        Ok((passed, counts)) => println!("self-test {} {:?}", if passed { "PASSED" } else { "FAILED" }, counts),
        Err(e) => println!("self-test error: {:?}", e),
    }

    // --- Hard-iron calibration ---
    // Rotate the board slowly in all directions for 10 s.
    println!("rotate the board for 10 s ...");
    // Min/max calibration, (seconds) → Result<(x, y, z)> µT
    println!("offset {:?}", chip.calibrate(10.0));

    // --- Digital compass: 5 Hz for 20 s ---
    for i in 0..100 {
        // Measure magnetic field, () → Result<(x, y, z)> µT
        if let Ok((x, y, z)) = chip.read_field() {
            // Compass heading, (declination_deg) → Result<f32> degrees
            let heading = chip.heading(0.0).unwrap_or(0.0);
            if i % 5 == 0 {
                println!("{:6.1} uT  heading {:5.1} deg", (x * x + y * y + z * z).sqrt(), heading);
            }
        }
        sleep_ms!(200);
    }

    // --- Status flags: DRDY clears when ST2 is read ---
    let _ = chip.read_field();
    // Status flags, () → Result<(drdy, hofl, derr)>
    println!("status flags {:?}", chip.read_status());
    println!("after reading ST2: {:?}", chip.read_status());

    // --- DRDY polling ---
    // DRDY flag, () → Result<bool>
    println!("poll_interrupt {:?}", chip.poll_interrupt());
    // Hard-iron offset, (x, y, z µT) → ()
    chip.set_offset(0.0, 0.0, 0.0);
    // Hard-iron offset, () → (x, y, z) µT
    println!("offset {:?}", chip.get_offset());
    // Power-down mode, () → Result<()>
    chip.power_down().expect("power_down");
}
