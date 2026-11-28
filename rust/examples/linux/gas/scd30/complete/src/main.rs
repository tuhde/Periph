//! Complete example for the SCD30 — every Scd30Full method once.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x61);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SCD30 driver, (i2c, delay, addr=0x61) → Scd30Full
    let mut chip = Scd30Full::new(bus, delay, addr);
    // No bus access yet; the bus must support clock stretching (≤ 100 kHz).
    // Read firmware/interval, start measuring, () → Result<()>
    chip.init().expect("init");
    // Starts the continuous measurement without pressure compensation; stored settings are kept.

    // Firmware version, () → Result<(major, minor)>
    println!("firmware {:?}", chip.firmware_version());
    // Command 0xD100.
    // Next sample, () → Result<Measurement {co2_ppm, temperature_c, humidity_rh}>
    println!("{:?}", chip.read());
    // Polls the data-ready status, then reads 18 bytes with six CRCs.
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("CO2 {:?}", chip.read_co2());
    // Each single-value call waits for its own sample (one interval).
    // Temperature of a fresh sample, () → Result<f32 °C>
    println!("T {:?}", chip.read_temperature());
    // The temperature offset has already been subtracted.
    // Humidity of a fresh sample, () → Result<f32 %RH>
    println!("RH {:?}", chip.read_humidity());
    // Compensated for the temperature offset.
    // New sample available, () → Result<bool>
    println!("data ready {:?}", chip.data_ready());
    // Command 0x0202; usually false right after a read.
    // Current sample without waiting, () → Result<Measurement>
    println!("{:?}", chip.read_measurement());
    // Call after data_ready(); otherwise the values may be stale.

    // Stop measuring, () → Result<()>
    chip.stop().ok();
    // Command 0x0104.
    // Start measuring, (pressure_pa 0 or 70000–140000) → Result<()>
    chip.start(101_325).ok();
    // Pressure compensation with 1013 mbar; overrides the altitude until the next start.
    // Start measuring, (pressure_pa) → Result<()>
    chip.start(0).ok();
    // 0 switches the pressure compensation off again.

    // Measurement interval, (seconds 2–1800) → Result<()>
    chip.set_interval(5).ok();
    // Stored in non-volatile memory; read() waits up to the interval plus 1 s.
    // Measurement interval, () → Result<u16 s>
    println!("interval {:?}", chip.get_interval());
    // 5.
    // Measurement interval, (seconds 2–1800) → Result<()>
    chip.set_interval(2).ok();
    // Back to the default.
    // Automatic self-calibration, (enabled) → Result<()>
    chip.set_auto_calibration(false).ok();
    // ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
    // Automatic self-calibration, () → Result<bool>
    println!("ASC {:?}", chip.get_auto_calibration());
    // false.
    // FRC reference, () → Result<u16 ppm>
    println!("FRC {:?}", chip.get_forced_calibration());
    // 400 unless a forced recalibration was applied.
    // Forced recalibration, (ppm 400–2000) → Result<()>
    // chip.set_forced_calibration(420).ok();
    // Only at a known reference concentration after ≥ 2 minutes of stable measurement.
    // Temperature offset, (kelvin 0–655.35) → Result<()>
    chip.set_temperature_offset(1.5).ok();
    // Compensates self-heating; sent in 0.01 K units.
    // Temperature offset, () → Result<f32 K>
    println!("offset {:?}", chip.get_temperature_offset());
    // 1.5.
    // Altitude compensation, (metres) → Result<()>
    chip.set_altitude(250).ok();
    // Used while no pressure is given to start().
    // Altitude compensation, () → Result<u16 m>
    println!("altitude {:?}", chip.get_altitude());
    // 250.

    // Raw read, (command) → Result<u16>
    println!("raw {:?}", chip.read_word(0x4600));
    // Writes the command, waits 3 ms, reads one word and checks its CRC.
    // Raw write, (command, value) → Result<()>
    chip.write_word(0x4600, 2).ok();
    // Appends the argument and its CRC.
    // Soft reset, () → Result<()>
    chip.soft_reset().ok();
    // Waits 2 s and restarts the measurement; stored settings survive.
    // Next sample, () → Result<Measurement>
    println!("{:?}", chip.read());
    // First sample after the reset.
}
