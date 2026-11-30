//! Demo for the SCD41 — a room air-quality monitor with self-heating, altitude and pressure
//! compensation, data-ready, low-power mode, ASC, persistence and FRC (skipped), self test and reinit.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd41Full;

fn classify(co2: f32) -> &'static str {
    if co2 < 1000.0 {
        "good"
    } else if co2 <= 1500.0 {
        "moderate"
    } else {
        "poor"
    }
}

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
    // Stop, read serial, start periodic, () → Result<()>
    chip.init().expect("init");

    /* --- Identity and settings ---
     * Settings live in RAM until persist_settings(); after power-up they are the
     * EEPROM values (factory: offset 4 K, altitude 0 m, ASC on). */
    // Serial number, () → Result<u64>
    println!("serial {:012x}", chip.serial_number().unwrap_or(0));
    // Temperature offset, () → Result<f32 K> / Altitude, () → Result<u16 m> / ASC, () → Result<bool>
    println!(
        "offset {:.2} K, altitude {} m, ASC {}",
        chip.get_temperature_offset().unwrap_or(f32::NAN),
        chip.get_altitude().unwrap_or(0),
        chip.get_auto_calibration().unwrap_or(false)
    );

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 5 s. */
    let end = std::time::Instant::now() + std::time::Duration::from_secs(30);
    while std::time::Instant::now() < end {
        // Next sample, () → Result<Measurement {co2_ppm, temperature_c, humidity_rh}>
        if let Ok(m) = chip.read() {
            println!(
                "CO2 {:4.0} ppm ({})  {:.2} C  {:.1} %RH",
                m.co2_ppm, classify(m.co2_ppm), m.temperature_c, m.humidity_rh
            );
        }
    }

    /* --- Self-heating compensation ---
     * The offset is subtracted from the temperature and the humidity is
     * recomputed; CO2 is not affected. Every setting change costs one sample
     * because the sensor has to be stopped (500 ms) and restarted. */
    // Next sample, () → Result<Measurement>
    let before = chip.read().unwrap_or_default();
    // Temperature offset, () → Result<f32 K>
    let old_offset = chip.get_temperature_offset().unwrap_or(4.0);
    // Temperature offset, (kelvin) → Result<()>
    chip.set_temperature_offset(old_offset + 4.0).ok();
    // Temperature of a fresh sample, () → Result<f32 °C>
    let t = chip.read_temperature().unwrap_or(f32::NAN);
    // Humidity of a fresh sample, () → Result<f32 %RH>
    let rh = chip.read_humidity().unwrap_or(f32::NAN);
    println!(
        "offset +4 K: {:.2} C -> {:.2} C, {:.1} %RH -> {:.1} %RH",
        before.temperature_c, t, before.humidity_rh, rh
    );
    // Temperature offset, (kelvin) → Result<()>
    chip.set_temperature_offset(old_offset).ok();

    /* --- Altitude and pressure compensation ---
     * CO2 absorption depends on the air density. Give the altitude once (idle
     * only), or feed the current ambient pressure in pascals at any time. */
    // Altitude, () → Result<u16 m>
    let old_altitude = chip.get_altitude().unwrap_or(0);
    // Altitude, (metres) → Result<()>
    chip.set_altitude(500).ok();
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("altitude 500 m: CO2 {:.0} ppm", chip.read_co2().unwrap_or(f32::NAN));
    // Ambient pressure, (pressure_pa) → Result<()>
    chip.set_ambient_pressure(95_000).ok();
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("pressure 95000 Pa: CO2 {:.0} ppm", chip.read_co2().unwrap_or(f32::NAN));
    // Altitude, (metres) → Result<()>
    chip.set_altitude(old_altitude).ok();

    /* --- Data-ready --- */
    // New sample available, () → Result<bool>
    println!("data ready: {:?}", chip.data_ready());
    // New sample available, () → Result<bool>
    while !chip.data_ready().unwrap_or(true) {
        sleep_ms!(100);
    }
    // Sample without waiting, () → Result<Measurement>
    println!("sample: {:?}", chip.read_measurement());

    /* --- Low-power periodic mode ---
     * About one sample every 30 s at 3.2 mA instead of 15 mA average. */
    // Stop measuring, () → Result<()>
    chip.stop_periodic().ok();
    // Low-power periodic mode, () → Result<()>
    chip.start_low_power_periodic().ok();
    // Next sample, () → Result<Measurement>
    println!("low power: {:?}", chip.read());
    // Standard periodic mode, () → Result<()>
    chip.start_periodic().ok();

    /* --- Single-shot mode ---
     * The SCD41 can also measure on demand: the sensor idles between shots,
     * which is how battery devices reach 0.45 mA average with one shot every
     * 5 minutes. A CO2 shot takes 5 s, a temperature/humidity-only shot
     * 50 ms. The first two readings after power-up are discarded. */
    // Next sample, () → Result<Measurement>
    let periodic = chip.read();
    // Stop measuring, () → Result<()>
    chip.stop_periodic().ok();
    for _ in 0..2 {
        // Single-shot measurement, () → Result<Measurement>
        chip.measure_single_shot().ok();
    }
    // Single-shot measurement, () → Result<Measurement>
    println!("single shot: {:?}", chip.measure_single_shot());
    println!("periodic:    {:?}", periodic);
    // Single-shot T/RH only, () → Result<(f32 °C, f32 %RH)>
    if let Ok((t, rh)) = chip.measure_single_shot_rht_only() {
        println!("RHT-only shot: {:.2} C, {:.1} %RH", t, rh);
    }
    // Standard periodic mode, () → Result<()>
    chip.start_periodic().ok();

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past
     * week; in rooms that never see fresh air, disable it and use FRC. */
    // ASC, () → Result<bool>
    let asc = chip.get_auto_calibration().unwrap_or(true);
    // ASC, (enabled) → Result<()>
    chip.set_auto_calibration(false).ok();
    // ASC, () → Result<bool>
    println!("ASC off: {}", !chip.get_auto_calibration().unwrap_or(true));
    // ASC, (enabled) → Result<()>
    chip.set_auto_calibration(asc).ok();

    /* --- Persisting settings ---
     * Settings are lost at power-off unless stored; the EEPROM endures at least
     * 2000 writes, so this is skipped by default. */
    const PERSIST: bool = false;
    if PERSIST {
        // Store settings in the EEPROM, () → Result<()>
        chip.persist_settings().ok();
    }
    println!("persist_settings skipped");

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this after > 3 minutes in reference gas (or fresh outdoor air); skipped. */
    const REFERENCE_GAS: bool = false;
    if REFERENCE_GAS {
        // Forced recalibration, (ppm) → Result<i32 ppm>
        println!("FRC correction {:?} ppm", chip.force_recalibration(420));
    }
    println!("forced recalibration skipped");
    const FACTORY_RESET: bool = false;
    if FACTORY_RESET {
        // Factory reset, () → Result<()>
        chip.factory_reset().ok();
    }

    /* --- Self test, raw access and reinit --- */
    // Self test (10 s), () → Result<bool>
    println!("self test ok: {:?}", chip.self_test());
    // Raw read, (command) → Result<u16>
    println!("raw data-ready word: {:?}", chip.read_word(0xE4B8));
    // Raw write, (command, value) → Result<()>
    chip.write_word(0xE000, 1013).ok();
    // Reload settings from the EEPROM, () → Result<()>
    chip.reinit().ok();
    // Next sample, () → Result<Measurement>
    println!("after reinit: {:?}", chip.read());
}
