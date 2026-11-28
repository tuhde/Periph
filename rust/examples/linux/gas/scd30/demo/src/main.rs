//! Demo for the SCD30 — a room air-quality monitor with self-heating, altitude and pressure
//! compensation, ASC, stop/start, interval change, forced recalibration (skipped) and reset.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Scd30Full;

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
        .unwrap_or(0x61);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SCD30 driver, (i2c, delay, addr=0x61) → Scd30Full
    let mut chip = Scd30Full::new(bus, delay, addr);
    // Read firmware/interval, start measuring, () → Result<()>
    chip.init().expect("init");

    /* --- Identity and settings ---
     * All settings live in the module's non-volatile memory; the driver does not
     * rewrite them on start-up, so this shows what earlier sessions left behind. */
    // Firmware version, () → Result<(major, minor)>
    let (major, minor) = chip.firmware_version().unwrap_or((0, 0));
    // Measurement interval / ASC / FRC reference / Temperature offset / Altitude, () → Result<…>
    println!("firmware {}.{}, interval {:?} s, ASC {:?}, FRC {:?} ppm, offset {:?} K, altitude {:?} m",
             major, minor, chip.get_interval(), chip.get_auto_calibration(), chip.get_forced_calibration(),
             chip.get_temperature_offset(), chip.get_altitude());

    /* --- Room air-quality monitor ---
     * Outdoor air is about 420 ppm; above 1000 ppm a room feels stuffy, above
     * 1500 ppm it should be ventilated. A sample arrives every 2 s. */
    let end = std::time::Instant::now() + std::time::Duration::from_secs(30);
    while std::time::Instant::now() < end {
        // Next sample, () → Result<Measurement>
        if let Ok(m) = chip.read() {
            println!("CO2 {:4.0} ppm ({})  {:.2} C  {:.1} %RH", m.co2_ppm, classify(m.co2_ppm), m.temperature_c, m.humidity_rh);
        }
    }

    /* --- Self-heating compensation ---
     * The module warms itself by a few kelvin. The offset is subtracted from the
     * temperature, and the humidity is recomputed for the corrected temperature. */
    // Next sample, () → Result<Measurement>
    let before = chip.read().unwrap_or_default();
    // Temperature offset, () → Result<f32 K>
    let old_offset = chip.get_temperature_offset().unwrap_or(0.0);
    // Temperature offset, (kelvin) → Result<()>
    chip.set_temperature_offset(old_offset + 2.0).ok();
    sleep_ms!(4000);
    // Temperature of a fresh sample, () → Result<f32 °C> / Humidity of a fresh sample, () → Result<f32 %RH>
    let (t, h) = (chip.read_temperature().unwrap_or(f32::NAN), chip.read_humidity().unwrap_or(f32::NAN));
    println!("offset +2 K: {:.2} C -> {:.2} C, {:.1} %RH -> {:.1} %RH", before.temperature_c, t, before.humidity_rh, h);
    // Temperature offset, (kelvin) → Result<()>
    chip.set_temperature_offset(old_offset).ok();

    /* --- Altitude and pressure compensation ---
     * CO₂ absorption depends on the air density. Give the altitude once, or the
     * current ambient pressure (in pascals) with every start. */
    // Altitude compensation, () → Result<u16 m>
    let old_altitude = chip.get_altitude().unwrap_or(0);
    // Altitude compensation, (metres) → Result<()>
    chip.set_altitude(500).ok();
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("altitude 500 m: CO2 {:.0} ppm", chip.read_co2().unwrap_or(f32::NAN));
    // Start measuring, (pressure_pa) → Result<()>
    chip.start(95_000).ok();
    // CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("pressure 95000 Pa: CO2 {:.0} ppm", chip.read_co2().unwrap_or(f32::NAN));
    // Start measuring, (pressure_pa=0) → Result<()>
    chip.start(0).ok();
    // Altitude compensation, (metres) → Result<()>
    chip.set_altitude(old_altitude).ok();

    /* --- Automatic self-calibration ---
     * ASC learns the 400 ppm baseline from the lowest readings of the past days;
     * the sensor must see fresh air at least once a week. */
    // ASC, () → Result<bool>
    let asc = chip.get_auto_calibration().unwrap_or(false);
    // ASC, (enabled) → Result<()>
    chip.set_auto_calibration(true).ok();
    // ASC, () → Result<bool>
    println!("ASC on: {:?}", chip.get_auto_calibration());
    // ASC, (enabled) → Result<()>
    chip.set_auto_calibration(asc).ok();

    /* --- Data-ready, stop and start --- */
    // New sample available, () → Result<bool>
    println!("data ready: {:?}", chip.data_ready());
    // Stop measuring, () → Result<()>
    chip.stop().ok();
    sleep_ms!(3000);
    // New sample available, () → Result<bool>
    println!("stopped, data ready: {:?}", chip.data_ready());
    // Start measuring, (pressure_pa=0) → Result<()>
    chip.start(0).ok();
    // New sample available, () → Result<bool>
    for _ in 0..40 {
        if chip.data_ready().unwrap_or(true) {
            break;
        }
        sleep_ms!(100);
    }
    // Current sample without waiting, () → Result<Measurement>
    println!("restarted: {:?}", chip.read_measurement());

    /* --- Slower interval ---
     * A longer interval saves power; read() waits up to the interval plus 1 s. */
    // Measurement interval, (seconds) → Result<()>
    chip.set_interval(5).ok();
    // Measurement interval, () → Result<u16 s> / CO₂ of a fresh sample, () → Result<f32 ppm>
    println!("interval {:?} s: CO2 {:?} ppm", chip.get_interval(), chip.read_co2());
    // Measurement interval, (seconds) → Result<()>
    chip.set_interval(2).ok();

    /* --- Forced recalibration ---
     * FRC sets the current reading to a known reference concentration. Only do
     * this with the sensor in reference gas (or fresh outdoor air) for at least
     * 2 minutes; it is skipped here. */
    let reference_gas = false;
    if reference_gas {
        // Forced recalibration, (ppm 400–2000) → Result<()>
        chip.set_forced_calibration(420).ok();
    }
    // FRC reference, () → Result<u16 ppm>
    println!("FRC reference {:?} ppm (skipped)", chip.get_forced_calibration());

    /* --- Raw commands and reset --- */
    // Raw read, (command) → Result<u16>
    let raw = chip.read_word(0x4600);
    println!("raw interval word: {:?}", raw);
    if let Ok(v) = raw {
        // Raw write, (command, value) → Result<()>
        chip.write_word(0x4600, v).ok();
    }
    // Soft reset, () → Result<()>
    chip.soft_reset().ok();
    // Next sample, () → Result<Measurement>
    println!("after reset: {:?}", chip.read());
}
