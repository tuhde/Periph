//! Complete example for the MAG3110 — calls every public method of the Full driver once.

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
    // The FXMS3110CD variant answers at 0x0F; the same driver works there.
    let mut chip = Mag3110Full::new(bus, delay, addr);
    // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → Result<()>
    // Defaults: CTRL_REG1 = 0x01 (ACTIVE, 80 Hz, OSR 16), CTRL_REG2 = 0x80 (AUTO_MRST_EN).
    chip.init().expect("init");

    // Device ID, () → Result<u8> (0xC4)
    println!("WHO_AM_I {:#04x}", chip.who_am_i().unwrap());
    // Read magnetic field, () → Result<(x, y, z)> µT
    // Waits for ZYXDR, then burst-reads OUT_X_MSB … OUT_Z_LSB; 0.10 µT/LSB.
    println!("{:?}", chip.read_field());
    // Raw counts, () → Result<(x, y, z)> i16
    // Signed 16-bit counts; ±10000 counts = ±1000 µT.
    println!("{:?}", chip.read_raw());
    // Compass heading, () → Result<f32> degrees 0–360
    // atan2(y, x); the board must be level (no tilt compensation).
    println!("{:?}", chip.heading());
    // Die temperature, () → Result<f32> °C
    // 1 °C/LSB with an untrimmed offset.
    println!("{:?}", chip.read_temperature());
    // DR_STATUS, () → Result<u8>
    println!("{:?}", chip.read_status());
    // ZYXDR flag, () → Result<bool>
    // Wire INT1 into an ISR or poll this flag; then read the data with read_field().
    println!("{:?}", chip.poll_interrupt());
    // Data rate, (odr_hz, oversampling: 16/32/64/128) → Result<()>
    // Nearest ODR = 80 / 2^(DR + OS) Hz; the chip passes through STANDBY.
    chip.set_rate(10.0, 32).unwrap();
    // Data rate, () → Result<(odr_hz, oversampling)>
    println!("{:?}", chip.get_rate());
    chip.set_rate(80.0, 16).unwrap();
    // Fast read, (on: bool) → Result<()>
    // Only the MSB registers are read: 256 counts (25.6 µT) resolution.
    chip.set_fast_read(true).unwrap();
    println!("{:?}", chip.read_raw());
    chip.set_fast_read(false).unwrap();
    // User offsets, (x, y, z counts ±10000) → Result<()>
    chip.set_offsets(100, -200, 50).unwrap();
    // User offsets, () → Result<(x, y, z)> counts
    println!("{:?}", chip.get_offsets());
    chip.set_offsets(0, 0, 0).unwrap();
    // Raw mode, (raw: bool) → Result<()>
    // RAW = 1 ignores the user offsets (the factory calibration stays applied).
    chip.set_raw_mode(true).unwrap();
    chip.set_raw_mode(false).unwrap();
    // Hard-iron calibration, (samples) → Result<(x, y, z)> counts
    // Rotate the board while it samples; (max + min) / 2 is stored in the offset registers.
    println!("{:?}", chip.calibrate_offsets(200));
    // STANDBY, () → Result<()>
    chip.standby().unwrap();
    // Triggered measurement, () → Result<(x, y, z)> µT
    // One measurement from STANDBY (TM = 1); the chip returns to STANDBY.
    println!("{:?}", chip.trigger());
    // ACTIVE, () → Result<()>
    chip.active().unwrap();
    // Magnetic sensor reset, () → Result<()>
    // Mag_RST: restores the sensor after a field above full scale; waits until it self-clears.
    chip.sensor_reset().unwrap();
    sleep_ms!(10);
}
