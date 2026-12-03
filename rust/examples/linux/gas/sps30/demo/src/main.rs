//! Demo example for the SPS30 — dust monitor with PM2.5 band, particle counts, fan cleaning and idle mode.

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::gas::Sps30Full;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x69);

    let bus = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    #[allow(unused_mut)]
    let mut delay = Delay;
    #[allow(unused_macros)]
    macro_rules! sleep_ms { ($n:expr) => { std::thread::sleep(std::time::Duration::from_millis($n)) }; }

    // Create SPS30 driver, (i2c, delay, addr=0x69) → Sps30Full
    let mut chip = Sps30Full::new(bus, delay, addr);

    let band = |pm25: f32| {
        if pm25 < 12.0 {
            "good"
        } else if pm25 < 35.0 {
            "moderate"
        } else if pm25 < 55.0 {
            "unhealthy for sensitive groups"
        } else {
            "unhealthy"
        }
    };

    // --- Identity and configuration ---
    // The article code doubles as the presence check; the cleaning interval is
    // stored in the module (default 7 days).
    chip.init().expect("init"); // Read article code, start measurement, () → Result<()>
    println!("article code  {}", chip.article_code().expect("article").as_str()); // Article code, () → Result<DeviceString>
    println!("serial number {}", chip.serial_number().expect("serial").as_str()); // Serial number, () → Result<DeviceString>
    println!("cleaning every {} s", chip.get_cleaning_interval().expect("interval")); // Auto-cleaning interval, () → Result<u32> s

    // --- Dust monitor: 30 s of samples ---
    // init() started the measurement; the fan needs < 8 s before the values are
    // valid. One sample per second, printed every 2 s.
    chip.start().expect("start"); // Start measurement, () → Result<()>
    let t0 = std::time::Instant::now();
    while t0.elapsed().as_secs() < 30 {
        let v = chip.read_all().expect("read_all"); // All ten values, () → Result<Measurement>
        println!(
            "PM1.0 {:5.1}  PM2.5 {:5.1}  PM4.0 {:5.1}  PM10 {:5.1} ug/m3  size {:.2} um  -> {}",
            v.mass.pm1_0, v.mass.pm2_5, v.mass.pm4_0, v.mass.pm10, v.typical_size_um, band(v.mass.pm2_5)
        );
        sleep_ms!(1000);
        println!("mass only: {:?}", chip.read().expect("read")); // Mass concentrations, () → Result<Mass> µg/m³
    }

    // --- Particle counts ---
    // The number-concentration bins are cumulative: nc2_5 counts every particle
    // from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
    let n = chip.read_number_concentration().expect("number"); // Number concentrations, () → Result<NumberConcentration> 1/cm³
    println!(
        "per cm3: <0.5 {:.1}  <1.0 {:.1}  <2.5 {:.1}  <4.0 {:.1}  <10 {:.1}",
        n.nc0_5, n.nc1_0, n.nc2_5, n.nc4_0, n.nc10
    );

    // --- Manual fan cleaning ---
    // The fan runs at full speed for 10 s and the values are not updated; the
    // call blocks for that time, so no output is printed meanwhile.
    println!("fan cleaning (10 s) ...");
    chip.start_fan_cleaning().expect("cleaning"); // Manual fan cleaning, () → Result<()>
    while !chip.data_ready().expect("ready") { // Data-ready flag, () → Result<bool>
        sleep_ms!(200);
    }
    println!("after cleaning: {:?}", chip.read().expect("read")); // Mass concentrations, () → Result<Mass> µg/m³

    // --- Auto-cleaning interval ---
    // PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
    // to 4 days and restored right away. A read returns the old value until the
    // next start or reset.
    let old = chip.get_cleaning_interval().expect("interval"); // Auto-cleaning interval, () → Result<u32> s
    chip.set_cleaning_interval(4 * 24 * 3600).expect("interval"); // Set auto-cleaning interval, (seconds) → Result<()>
    chip.set_cleaning_interval(old).expect("interval"); // Set auto-cleaning interval, (seconds) → Result<()>
    println!("cleaning interval restored to {} s", old);

    // --- Raw pointer access ---
    // read_word / write_command handle the CRCs; here the data-ready flag and a
    // Stop Measurement command.
    println!("raw data-ready word: {:02X?}", chip.read_word(0x0202).expect("raw read")); // Raw read, (pointer) → Result<[u8; 2]>
    chip.write_command(0x0104, &[]).expect("raw write"); // Raw write, (pointer, data) → Result<()>

    // --- Idle mode and reset ---
    // Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
    // stays clear. reset() returns to the power-on state (Idle mode).
    chip.stop().expect("stop"); // Stop measurement, () → Result<()>
    sleep_ms!(2000);
    println!("data ready while idle: {}", chip.data_ready().expect("ready")); // Data-ready flag, () → Result<bool>
    chip.reset().expect("reset"); // Software reset, () → Result<()>
    println!("reset done, module idle");
}
