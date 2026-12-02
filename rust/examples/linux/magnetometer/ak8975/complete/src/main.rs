//! Complete example for the AK8975 — every Full-driver method once.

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
    // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
    // Check WIA, read the fuse-ROM sensitivity, () → Result<()>
    chip.init().expect("init");
    // The chip stays in power-down; every read starts a single measurement.

    // Device ID, () → Result<u8>
    println!("WIA 0x{:02x}", chip.who_am_i().expect("who_am_i"));
    // AKM device information, () → Result<u8>
    println!("INFO 0x{:02x}", chip.info().expect("info"));
    // Fuse-ROM sensitivity values, () → (asax, asay, asaz)
    println!("ASA {:?}", chip.read_sensitivity());
    // Measure magnetic field, () → Result<(x, y, z)> µT
    println!("{:?}", chip.read_field().expect("read_field"));
    // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); fails on HOFL / DERR / timeout.
    // Raw counts, () → Result<(x, y, z)>
    println!("raw {:?}", chip.read_raw().expect("read_raw"));
    // Signed counts without the sensitivity adjustment.
    // Status flags, () → Result<(drdy, hofl, derr)>
    println!("status {:?}", chip.read_status().expect("read_status"));
    // Reading ST2 clears DRDY.
    // Compass heading, (declination_deg) → Result<f32> degrees 0–360
    println!("heading {:.1}", chip.heading(2.5).expect("heading"));
    // Board flat: atan2(y, x) plus the declination.
    // Self-test, () → Result<(passed, (x, y, z))>
    println!("self-test {:?}", chip.self_test().expect("self_test"));
    // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
    // Hard-iron offset, (x, y, z µT) → ()
    chip.set_offset(1.0, -2.0, 0.5);
    // Hard-iron offset, () → (x, y, z) µT
    println!("offset {:?}", chip.get_offset());
    chip.set_offset(0.0, 0.0, 0.0);
    // Min/max calibration, (seconds) → Result<(x, y, z)> µT
    println!("calibrated {:?}", chip.calibrate(5.0).expect("calibrate"));
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    // DRDY flag, () → Result<bool>
    println!("DRDY {}", chip.poll_interrupt().expect("poll_interrupt"));
    // Power-down mode, () → Result<()>
    chip.power_down().expect("power_down");
    // Disable I²C until power cycle, (confirm) → Result<()>
    // chip.disable_i2c(true).expect("disable_i2c");
    // Irreversible without a power cycle.
}
