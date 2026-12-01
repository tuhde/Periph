//! Complete example for the SGP30 — every Full-driver method once.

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

    // Create SGP30 driver, (i2c, delay, addr=0x58) → Sgp30Full
    let mut chip = Sgp30Full::new(bus, delay, addr);
    // The sensor has the fixed address 0x58 and is a 1.8 V device (level-shift on 3.3 V hosts).
    // Read serial ID, Init_air_quality, () → Result<()>
    chip.init().expect("init");
    // The serial ID read is the presence check; Init_air_quality starts the 15 s initialisation phase.

    // Serial ID, () → Result<u64> (48 bit)
    println!("serial {:012x}", chip.serial_id().unwrap_or(0));
    // Command 0x3682, three CRC-checked words.
    // Feature set, () → Result<u16>
    println!("feature set 0x{:04x}", chip.feature_set().unwrap_or(0));
    // Command 0x202F, e.g. 0x0020.
    // Self-test, () → Result<bool>
    println!("self-test passed: {:?}", chip.self_test());
    // Command 0x2032, 220 ms; a production test that disturbs the algorithm, so re-init afterwards.
    // Init_air_quality, () → Result<()>
    chip.init_air_quality().ok();
    // Command 0x2003; the next 15 s return 400 ppm / 0 ppb.
    // Measure air quality, () → Result<Measurement {co2eq_ppm, tvoc_ppb}>
    println!("{:?}", chip.read());
    // Command 0x2008, waits 12 ms; call once per second.
    // CO₂eq, () → Result<u16> ppm
    println!("CO2eq {:?} ppm", chip.read_co2eq());
    // One air-quality measurement, CO₂eq word only.
    // TVOC, () → Result<u16> ppb
    println!("TVOC {:?} ppb", chip.read_tvoc());
    // One air-quality measurement, TVOC word only.
    // Raw signals, () → Result<(h2, ethanol)>
    println!("raw {:?}", chip.read_raw());
    // Command 0x2050, 25 ms; ln(c/c_ref) = (s_ref - s_out) / 512.
    // Baseline, () → Result<(co2eq, tvoc)>
    let (co2eq_base, tvoc_base) = chip.get_baseline().unwrap_or((0, 0));
    // Command 0x2015; store it in non-volatile memory.
    // Restore baseline, (co2eq, tvoc) → Result<()>
    chip.set_baseline(co2eq_base, tvoc_base).ok();
    // Command 0x201E; the driver sends TVOC first, only valid after Init_air_quality.
    // Absolute humidity, (absolute_humidity_g_m3) → Result<()>
    chip.set_humidity(11.57).ok();
    // Command 0x2061, 8.8 fixed point; 0 turns the compensation off.
    // Humidity from RH and T, (humidity_rh, temperature_c) → Result<f32> g/m³
    println!("absolute humidity {:?} g/m3", chip.set_humidity_from_rh(50.0, 25.0));
    // About 11.5 g/m³ at 50 %RH and 25 °C.
    // Raw read, (command) → Result<u16>
    println!("raw read {:?}", chip.read_word(0x202F));
    // Writes the command, waits 10 ms, reads one CRC-checked word.
    // Raw write, (command, data) → Result<()>
    chip.write_command(0x2061, &[0x0B, 0x92]).ok();
    // The driver appends a CRC to every parameter word.
    // General-call soft reset, () → Result<()>
    // chip.soft_reset().ok();
    // Writes 0x06 to address 0x00: resets every general-call device on the bus, then re-runs Init_air_quality.
}
