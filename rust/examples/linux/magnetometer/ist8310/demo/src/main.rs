//! Demo for the IST8310 — digital compass with hard-iron calibration.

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
    let sleep_ms = |ms: u64| std::thread::sleep(std::time::Duration::from_millis(ms));

    // Create IST8310 driver, (i2c, delay, addr=0x0E) → Ist8310Full
    let mut chip = Ist8310Full::new(bus, delay, addr);
    // Check WAI, set 16× averaging and normal pulse duration, () → Result<()>
    chip.init().expect("init");

    // --- Identity ---
    // Device ID, () → Result<u8> (0x10)
    println!("WAI 0x{:02x}", chip.who_am_i().unwrap_or(0));

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations for 10 s.
    println!("rotate the board for 10 s ...");
    // Min/max calibration, (seconds) → Result<(x, y, z)> µT
    println!("offset {:?}", chip.calibrate(10.0));
    // Hard-iron offset, () → (x, y, z) µT
    println!("stored offset {:?}", chip.get_offset());

    // --- Digital compass: 5 Hz for 20 s ---
    for i in 0..100 {
        // Measure magnetic field, () → Result<(x, y, z)> µT
        if let Ok((x, y, z)) = chip.read_field() {
            // Compass heading, (declination_deg) → Result<f32> degrees
            if let Ok(h) = chip.heading(0.0) {
                if i % 5 == 0 {
                    println!("{:6.1} uT  heading {:5.1} deg", (x * x + y * y + z * z).sqrt(), h);
                }
            }
        }
        sleep_ms(200);
    }

    // --- Averaging and noise at rest ---
    // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
    for n in [1u8, 4, 16] {
        // Averaging, (xz_samples, y_samples: 1/2/4/8/16) → Result<()>
        chip.set_averaging(n, n).expect("set_averaging");
        let (mut lo, mut hi) = (i16::MAX, i16::MIN);
        for _ in 0..20 {
            // Raw counts, () → Result<(x, y, z)>
            if let Ok((x, _, _)) = chip.read_raw() {
                lo = lo.min(x);
                hi = hi.max(x);
            }
        }
        println!("{:2}x averaging: X spread {} counts", n, hi as i32 - lo as i32);
    }

    // --- Status flags ---
    // DRDY flag, () → Result<bool> / Data-overrun flag, () → Result<bool>
    println!("data ready {:?} overrun {:?}", chip.data_ready(), chip.data_overrun());

    // --- Soft reset restores the defaults (16x averaging) ---
    // Software reset, () → Result<()>
    chip.soft_reset().expect("soft_reset");
    // Hard-iron offset, (x, y, z µT) → ()
    chip.set_offset(0.0, 0.0, 0.0);
    println!("after reset {:?}", chip.read_field());
    // reset_pin(&mut pin) pulses RSTN instead; it needs an OutputPin wired to RSTN.
}
