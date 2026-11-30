//! Complete example for the SCD41 — every Scd41Full method once.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd41Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x62);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SCD41 driver, (i2c, delay, addr=0x62) → Scd41Full
    let mut chip = Scd41Full::new(bus, delay, addr);
    // No bus access yet; fixed address 0x62, keep the bus at ≤ 100 kHz.
    // Stop, read serial, start periodic, () → Result<()>
    chip.init().expect("init");
    // Stops a measurement left running (500 ms), then starts the 5 s periodic mode.

    // Serial number, () → Result<u64>
    println!("serial {:012x}", chip.serial_number().unwrap_or(0));
    // Command 0x3682; idle only, so the driver stops and restarts the measurement.
    // Next sample, () → Result<Measurement {co2_ppm, temperature_c, humidity_rh}>
    println!("{:?}", chip.read());
    // Polls the data-ready status every 100 ms (up to 6 s), then reads 9 bytes with three CRCs.
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("{:?}", chip.read_co2());
    // Each single-value call waits for its own sample (5 s).
    // Temperature of a fresh sample, () → Result<f32 °C>
    println!("{:?}", chip.read_temperature());
    // The temperature offset has already been subtracted.
    // Humidity of a fresh sample, () → Result<f32 %RH>
    println!("{:?}", chip.read_humidity());
    // Compensated for the temperature offset.
    // New sample available, () → Result<bool>
    println!("data ready {:?}", chip.data_ready());
    // Command 0xE4B8; usually false right after a read.
    while !chip.data_ready().unwrap_or(true) {
        sleep_ms!(100);
    }
    // Sample without waiting, () → Result<Measurement>
    println!("{:?}", chip.read_measurement());
    // Call after data_ready(); each sample can be read only once.

    // Temperature offset, (kelvin 0–175) → Result<()>
    chip.set_temperature_offset(4.0).ok();
    // Idle only: stops (500 ms, the pending sample is lost), writes, restarts.
    // Temperature offset, () → Result<f32 K>
    println!("offset {:?}", chip.get_temperature_offset());
    // About 4.0 (65536/175 steps).
    // Sensor altitude, (metres) → Result<()>
    chip.set_altitude(250).ok();
    // Pressure compensation from the altitude.
    // Sensor altitude, () → Result<u16 m>
    println!("altitude {:?}", chip.get_altitude());
    // 250.
    // Ambient pressure, (pressure_pa) → Result<()>
    chip.set_ambient_pressure(101_325).ok();
    // Sent as 1013 hPa; allowed during measurement, overrides the altitude until reinit().
    // Automatic self-calibration, (enabled) → Result<()>
    chip.set_auto_calibration(true).ok();
    // ASC is on by default and needs fresh air (≈ 400 ppm) once a week.
    // Automatic self-calibration, () → Result<bool>
    println!("ASC {:?}", chip.get_auto_calibration());
    // true.
    // Forced recalibration, (ppm) → Result<i32 correction ppm>
    // chip.force_recalibration(420).ok();
    // Only after > 3 minutes in a known, homogeneous concentration.
    // Store settings in the EEPROM, () → Result<()>
    // chip.persist_settings().ok();
    // At least 2000 write cycles; use sparingly.
    // Factory reset, () → Result<()>
    // chip.factory_reset().ok();
    // Erases the stored settings and the calibration history.

    // Stop measuring, () → Result<()>
    chip.stop_periodic().ok();
    // Command 0x3F86, waits 500 ms.
    // Single-shot measurement, () → Result<Measurement>
    println!("{:?}", chip.measure_single_shot());
    // Command 0x219D in idle mode, waits 5 s; discard the first two after power-up.
    // Single-shot T/RH only, () → Result<(f32 °C, f32 %RH)>
    println!("{:?}", chip.measure_single_shot_rht_only());
    // Command 0x2196, waits 50 ms; CO₂ is not measured.
    // Low-power periodic mode, () → Result<()>
    chip.start_low_power_periodic().ok();
    // A sample about every 30 s; read() then waits up to 35 s.
    // Next sample, () → Result<Measurement>
    println!("{:?}", chip.read());
    // First low-power sample.
    // Standard periodic mode, () → Result<()>
    chip.start_periodic().ok();
    // Stops the low-power mode first, then a sample every 5 s.
    // Self test, () → Result<bool>
    println!("self test {:?}", chip.self_test());
    // Blocks 10 s; true means no malfunction.
    // Raw read, (command) → Result<u16>
    println!("raw {:?}", chip.read_word(0xE4B8));
    // Writes the command, waits 1 ms, reads one word and checks its CRC.
    // Raw write, (command, value) → Result<()>
    chip.write_word(0xE000, 1013).ok();
    // Appends the argument and its CRC; no idle handling.
    // Reload settings from the EEPROM, () → Result<()>
    chip.reinit().ok();
    // Unsaved settings (offset, altitude, pressure) are discarded.
    // Next sample, () → Result<Measurement>
    println!("{:?}", chip.read());
    // First sample after the reinit.
}
