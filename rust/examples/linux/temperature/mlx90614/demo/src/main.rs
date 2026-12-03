use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, I2cdev};
use periph::chips::temperature::{Mlx90614Full, MLX90614_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

// Non-contact thermometer: prints the ID and flags, reads object and ambient
// temperature once per second for 30 s (aim at a hot cup, a hand and a wall),
// writes the emissivity 1.0 → 0.95 and back (effective after a power cycle),
// prints the filter configuration, then sleeps and wakes the chip. An
// open-drain GPIO (line 4) is wired to SDA for wake.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let chip_path = std::env::var("GPIO_CHIP").unwrap_or_else(|_| "/dev/gpiochip0".into());
    let wake_line: u32 = std::env::var("WAKE_LINE").ok().and_then(|v| v.parse().ok()).unwrap_or(4);
    let mut chip = Chip::new(&chip_path).expect("open gpio chip");
    let handle = chip.get_line(wake_line).expect("get wake line")
        .request(LineRequestFlags::OUTPUT | LineRequestFlags::OPEN_DRAIN, 1, "mlx90614_wake").expect("request line");
    let mut wake_pin = CdevPin::new(handle).expect("wake pin");                // open-drain GPIO wired to SDA
    let mut delay = Delay;

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut sensor = Mlx90614Full::new(dev, MLX90614_I2C_ADDRESS);          // Create MLX90614 Full driver, (i2c, addr=0x5A)

    // --- Identify the sensor ---
    println!("ID 0x{:016X}", sensor.read_id().expect("id"));               // Read device ID, () → u64
    println!("flags 0x{:04X}", sensor.read_flags().expect("flags"));       // Read flags, () → u16
    println!("address 0x{:02X}", sensor.get_address().expect("address"));  // Read slave address, () → u8
    let (to_min, to_max) = sensor.get_range().expect("range");             // Read PWM range, () → (f32, f32) °C
    println!("range {:.2}..{:.2} °C", to_min, to_max);

    // --- Thermometer: aim at a hot cup, a hand and a wall ---
    for _ in 0..30 {
        let obj = sensor.read_object_temperature().expect("object");       // Read object temperature, () → f32 °C
        let amb = sensor.read_ambient_temperature().expect("ambient");     // Read ambient temperature, () → f32 °C
        let raw = sensor.read_raw_ir(1).expect("raw IR");                  // Read raw IR, (channel 1–2) → i32
        println!("obj {:.2} °C / amb {:.2} °C  raw IR1 {}", obj, amb, raw);
        sleep(Duration::from_secs(1));
    }
    match sensor.read_object2_temperature() {                              // Read object 2 temperature, () → f32 °C
        Ok(t) => println!("object 2 {:.2} °C", t),
        Err(_) => println!("single-zone part: no object 2"),
    }
    println!("TA word 0x{:04X}", sensor.read_ram(0x06).expect("RAM"));     // Read RAM word, (address 0x00–0x1F) → u16

    // --- Emissivity 1.0 → 0.95 and back (effective after a power cycle) ---
    let original = sensor.get_emissivity().expect("emissivity");           // Read emissivity, () → f32
    println!("emissivity {:.3}", original);
    sensor.set_emissivity(&mut delay, 0.95).expect("set_emissivity");      // Write emissivity, (delay, epsilon 0.1–1.0) → ()
    println!("emissivity now {:.3} (EEPROM 0x{:04X})", sensor.get_emissivity().expect("emissivity"),
             sensor.read_eeprom(0x04).expect("EEPROM"));                   // Read EEPROM word, (address 0x00–0x1F) → u16
    sensor.set_emissivity(&mut delay, original).expect("set_emissivity");  // Write emissivity, (delay, epsilon 0.1–1.0) → ()
    println!("emissivity restored {:.3}", sensor.get_emissivity().expect("emissivity"));

    // --- Filter configuration (rewritten with the current values) ---
    let config = sensor.get_config().expect("config");                     // Read CONFIG1, () → u16
    let fir_code = (config >> 8) & 7;
    println!("CONFIG1 0x{:04X}: IIR code {}, FIR code {}, gain code {}", config, config & 7, fir_code, (config >> 11) & 7);
    let fir = if fir_code >= 4 { 128 << (fir_code - 4) } else { 1024 };
    sensor.set_filters(&mut delay, fir, (config & 7) as u8).expect("set_filters"); // Set filters, (delay, fir 128–1024, iir 0–7) → ()
    sensor.set_gain(&mut delay, ((config >> 11) & 7) as u8).expect("set_gain"); // Set gain, (delay, code 0–7) → ()

    // --- Sleep and wake ---
    sensor.sleep().expect("sleep");                                        // Enter sleep, () → ()
    println!("sleeping ...");
    sleep(Duration::from_secs(3));
    sensor.wake(&mut wake_pin, &mut delay).expect("wake");                 // Wake, (wake_pin, delay) → ()
    println!("awake: obj {:.2} °C", sensor.read_object_temperature().expect("object")); // Read object temperature, () → f32 °C
}
