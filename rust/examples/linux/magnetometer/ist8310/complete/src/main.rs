//! Complete example for the IST8310 — every Full-driver method once.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Ist8310Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0E);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let delay = Delay;

    // Create IST8310 driver, (i2c, delay, addr=0x0E) → Ist8310Full
    let mut chip = Ist8310Full::new(bus, delay, addr);
    // Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
    // Check WAI, set 16× averaging and normal pulse duration, () → Result<()>
    chip.init().expect("init");

    // Device ID, () → Result<u8> (0x10)
    println!("WAI 0x{:02x}", chip.who_am_i().expect("who_am_i"));
    // Measure magnetic field, () → Result<(x, y, z)> µT
    println!("{:?}", chip.read_field().expect("read_field"));
    // Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); fails with Error::Timeout.
    // Raw counts, () → Result<(x, y, z)>
    println!("raw {:?}", chip.read_raw().expect("read_raw"));
    // Signed 16-bit counts, 3.3 LSB/µT.
    // Compass heading, (declination_deg) → Result<f32> degrees 0–360
    println!("heading {:.1}", chip.heading(2.5).expect("heading"));
    // Sensor plane level: atan2(y, x) plus the declination.
    // DRDY flag, () → Result<bool>
    println!("DRDY {}", chip.data_ready().expect("data_ready"));
    // Data-overrun flag, () → Result<bool>
    println!("DOR {}", chip.data_overrun().expect("data_overrun"));
    // Averaging, (xz_samples, y_samples: 1/2/4/8/16) → Result<()>
    chip.set_averaging(4, 4).expect("set_averaging");
    // More samples lower the noise at the cost of a longer measurement.
    // Hard-iron offset, (x, y, z µT) → ()
    chip.set_offset(1.0, -2.0, 0.5);
    // Hard-iron offset, () → (x, y, z) µT
    println!("offset {:?}", chip.get_offset());
    chip.set_offset(0.0, 0.0, 0.0);
    // Min/max calibration, (seconds) → Result<(x, y, z)> µT
    println!("calibrated {:?}", chip.calibrate(5.0).expect("calibrate"));
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    // Software reset, () → Result<()>
    chip.soft_reset().expect("soft_reset");
    // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
    // Pulse RSTN, (rst_pin: &mut impl OutputPin) → Result<()>
    // chip.reset_pin(&mut rst_pin).expect("reset_pin");
    // Needs an embedded-hal OutputPin wired to RSTN, e.g. a linux_embedded_hal::CdevPin.
}
