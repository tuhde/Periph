//! Contactless thermometer: prints the product code and chip ID, reads the
//! object and ambient temperature once per second for 20 s, changes the
//! emissivity to 0.95 and shows the effect, takes one step-mode measurement,
//! prints the raw RAM words and the cycle position and finally resets the
//! chip. Switching to the extended range and writing the refresh rate are
//! skipped (they alter the EEPROM / the measurement table).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90632Full, Mlx90632Mode, MLX90632_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90632Full::new(dev, MLX90632_I2C_ADDRESS); // Create MLX90632 Full driver, (i2c, addr=0x3A)
    sensor.init(&mut delay).expect("init");                         // Read calibration, (delay) → Result<()>

    // --- Identify the sensor ---
    println!("product code 0x{:04X}", sensor.product_code().expect("product_code")); // Read product code, () → Result<u16>
    let id = sensor.chip_id().expect("chip_id");                    // Read chip ID, () → Result<[u16; 3]>
    println!("chip ID {:04X} {:04X} {:04X}", id[0], id[1], id[2]);
    println!("refresh rate {} Hz", sensor.get_refresh_rate().expect("rate")); // Read refresh rate, () → Result<f32 Hz>

    // --- Thermometer: 20 s, one reading per second ---
    for _ in 0..20 {
        let (obj, amb) = sensor.read(&mut delay).expect("read");    // Read temperatures, (delay) → Result<(object °C, ambient °C)>
        println!("object {:.2} °C  ambient {:.2} °C", obj, amb);
        sleep(Duration::from_secs(1));
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed object temperature ---
    let before = sensor.read_object(&mut delay).expect("object");   // Read object temperature, (delay) → Result<f32 °C>
    sensor.set_emissivity(0.95).expect("emissivity");               // Set emissivity, (epsilon) → Result<()>
    let after = sensor.read_object(&mut delay).expect("object");    // Read object temperature, (delay) → Result<f32 °C>
    println!("emissivity {}: {:.2} °C → {:.2} °C", sensor.get_emissivity(), before, after); // Read emissivity, () → f32
    sensor.set_emissivity(1.0).expect("emissivity");                // Set emissivity, (epsilon) → Result<()>

    // --- Step mode: one measurement on demand ---
    sensor.set_mode(Mlx90632Mode::Step).expect("mode");             // Set mode, (mode) → Result<()>
    let (obj, amb) = sensor.measure_once(&mut delay).expect("measure_once"); // Step measurement, (delay) → Result<(object °C, ambient °C)>
    println!("step: object {:.2} °C  ambient {:.2} °C", obj, amb);
    sensor.set_mode(Mlx90632Mode::Continuous).expect("mode");       // Set mode, (mode) → Result<()>

    // --- Raw data ---
    println!("ambient only {:.2} °C", sensor.read_ambient(&mut delay).expect("ambient")); // Read ambient temperature, (delay) → Result<f32 °C>
    println!("new data {}", sensor.new_data().expect("new_data"));  // Read new_data flag, () → Result<bool>
    sensor.clear_new_data().expect("clear_new_data");              // Clear new_data, () → Result<()>
    println!("raw {:?}", sensor.read_raw().expect("raw"));          // Read raw RAM words, () → Result<Vec<i16, 9>>
    println!("cycle position {}", sensor.cycle_position().expect("cycle_position")); // Read cycle position, () → Result<u8>
    let status = sensor.read_register(0x3FFF).expect("read_register"); // Read register, (address) → Result<u16>
    println!("REG_STATUS 0x{:04X}", status);
    sensor.write_register(0x3FFF, status & !1).expect("write_register"); // Write register, (address, value) → Result<()>

    // --- Skipped: they alter the EEPROM / the measurement table ---
    // sensor.set_measurement_type(&mut delay, true)               // Select measurement type, (delay, extended) → Result<()> (medical version only)
    // sensor.set_refresh_rate(&mut delay, 4.0, true)              // Write refresh rate, (delay, hertz, allow_eeprom_write) → Result<()>

    sensor.soft_reset(&mut delay).expect("soft_reset");             // Soft reset, (delay) → Result<()>
    println!("after reset: object {:.2} °C", sensor.read_object(&mut delay).expect("object")); // Read object temperature, (delay) → Result<f32 °C>
}
