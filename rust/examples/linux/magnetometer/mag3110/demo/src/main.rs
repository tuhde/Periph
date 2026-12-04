//! Demo for the MAG3110 — compass with hard-iron calibration: ID and die temperature,
//! offset calibration while the board is rotated, field magnitude and heading every 200 ms for
//! 20 s, then a triggered measurement from STANDBY and a magnetic sensor reset.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::magnetometer::Mag3110Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x0E);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create MAG3110 driver, (i2c, delay, addr=0x0E) → Mag3110Full
    let mut chip = Mag3110Full::new(bus, delay, addr);
    // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → Result<()>
    chip.init().expect("init");

    // --- Identity and die temperature ---
    // Device ID, () → Result<u8> (0xC4)
    let id = chip.who_am_i().unwrap();
    // Die temperature, () → Result<f32> °C
    let temp = chip.read_temperature().unwrap();
    println!("WHO_AM_I {:#04x}  die temperature {:.0} C", id, temp);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    println!("rotate the board for 10 s ...");
    // Hard-iron calibration, (samples) → Result<(x, y, z)> counts
    let (ox, oy, oz) = chip.calibrate_offsets(800).unwrap();
    println!("stored offsets {} {} {} counts", ox, oy, oz);

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    for _ in 0..100 {
        // Read magnetic field, () → Result<(x, y, z)> µT
        if let Ok((x, y, z)) = chip.read_field() {
            // Compass heading, () → Result<f32> degrees 0–360
            let heading = chip.heading().unwrap_or(0.0);
            println!("{:6.1} uT  heading {:5.1} deg", (x * x + y * y + z * z).sqrt(), heading);
        }
        sleep_ms!(200);
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    // STANDBY, () → Result<()>
    chip.standby().unwrap();
    // Triggered measurement, () → Result<(x, y, z)> µT
    println!("triggered {:?}", chip.trigger());
    // ACTIVE, () → Result<()>
    chip.active().unwrap();

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    // Magnetic sensor reset, () → Result<()>
    chip.sensor_reset().unwrap();
    println!("after reset {:?}", chip.read_field());
}
