//! Demo for the SGP30 — air-quality monitor with baseline persistence.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sgp30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x58);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    const DEDICATED_BUS: bool = false;
    fn label(tvoc: u16) -> &'static str {
        match tvoc {
            0..=219 => "good",
            220..=659 => "moderate",
            660..=2199 => "poor",
            _ => "unhealthy",
        }
    }

    // Create SGP30 driver, (i2c, delay, addr=0x58) → Sgp30Full
    let mut chip = Sgp30Full::new(bus, delay, addr);
    // Read serial ID, Init_air_quality, () → Result<()>
    chip.init().expect("init");

    // --- Identity and self-test ---
    // The serial ID and feature set identify the part. The self-test is a
    // production test that disturbs the air-quality algorithm, so the
    // algorithm is restarted right after it.
    // Serial ID, () → Result<u64> / Feature set, () → Result<u16>
    println!("serial {:012x}, feature set 0x{:04x}", chip.serial_id().unwrap_or(0), chip.feature_set().unwrap_or(0));
    // Self-test (220 ms), () → Result<bool>
    println!("self-test passed: {}", chip.self_test().unwrap_or(false));
    // Init_air_quality, () → Result<()>
    chip.init_air_quality().expect("init_air_quality");

    // --- Humidity compensation ---
    // The SGP30 wants absolute humidity (g/m³). Without a humidity sensor
    // this demo uses a fixed 50 %RH at 25 °C; with one, feed its values
    // every few seconds.
    // Humidity from RH and T, (humidity_rh, temperature_c) → Result<f32> g/m³
    let ah = chip.set_humidity_from_rh(50.0, 25.0).unwrap_or(11.57);
    println!("absolute humidity {:.2} g/m3", ah);
    // Absolute humidity, (absolute_humidity_g_m3) → Result<()>
    chip.set_humidity(ah).ok();

    // --- Air-quality monitor ---
    // The algorithm needs one measurement per second. The first 15 s are the
    // initialisation phase and return fixed 400 ppm / 0 ppb.
    let start = std::time::Instant::now();
    for second in 0..60u64 {
        // Measure air quality, () → Result<Measurement {co2eq_ppm, tvoc_ppb}>
        if let Ok(m) = chip.read() {
            if second % 10 == 0 {
                println!("{:2} s  CO2eq {:5} ppm  TVOC {:5} ppb ({})", second, m.co2eq_ppm, m.tvoc_ppb, label(m.tvoc_ppb));
            }
        }
        let next = std::time::Duration::from_secs(second + 1);
        if let Some(wait) = next.checked_sub(start.elapsed()) {
            std::thread::sleep(wait);
        }
    }
    // CO₂eq, () → Result<u16> ppm / TVOC, () → Result<u16> ppb
    println!("single values: CO2eq {:?} ppm, TVOC {:?} ppb", chip.read_co2eq(), chip.read_tvoc());

    // --- Baseline persistence ---
    // The baseline holds what the algorithm learned. Save it regularly (the
    // Sensirion driver integration guide recommends hourly once the sensor
    // has run for 12 h) and restore it after Init_air_quality on the next
    // start-up.
    // Baseline, () → Result<(co2eq, tvoc)>
    let (co2eq_base, tvoc_base) = chip.get_baseline().unwrap_or((0, 0));
    println!("baseline CO2eq 0x{:04x}, TVOC 0x{:04x}", co2eq_base, tvoc_base);
    // Restore baseline, (co2eq, tvoc) → Result<()>
    chip.set_baseline(co2eq_base, tvoc_base).ok();

    // --- Raw signals ---
    // H₂ and ethanol signals for verification: ln(c/c_ref) = (s_ref - s_out) / 512.
    // Raw signals, () → Result<(h2, ethanol)>
    let (h2, ethanol) = chip.read_raw().unwrap_or((0, 0));
    println!("raw H2 {}, ethanol {}", h2, ethanol);

    // --- Raw command access ---
    // Raw read, (command) → Result<u16>
    println!("feature set via read_word: 0x{:04x}", chip.read_word(0x202F).unwrap_or(0));
    // Raw write, (command, data) → Result<()>
    chip.write_command(0x2061, &[0x0B, 0x92]).ok();
    println!("humidity reset to the 11.57 g/m3 default");

    // --- Soft reset ---
    // The general-call reset reaches every device on the bus that supports
    // the general call, so it is skipped unless the SGP30 has its own bus.
    if DEDICATED_BUS {
        // General-call soft reset, () → Result<()>
        chip.soft_reset().expect("soft_reset");
        println!("soft reset done, algorithm restarted");
    } else {
        println!("soft reset skipped (shared bus)");
    }
}
