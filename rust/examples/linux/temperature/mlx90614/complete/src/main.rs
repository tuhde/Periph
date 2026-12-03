use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, I2cdev};
use periph::chips::temperature::{Mlx90614Error, Mlx90614Full, MLX90614_I2C_ADDRESS};
use std::thread::sleep;
use std::time::Duration;

// Calls every Mlx90614Full method once. EEPROM settings are rewritten with
// their current values. An open-drain GPIO (line 4) is wired to SDA for wake.
// The MLX90614 is an SMBus part: run the I²C bus at 100 kHz or less.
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
                                                                            // no bus access

    println!("object {:.2} °C", sensor.read_object_temperature().expect("object"));   // Read object temperature, () → f32 °C
                                                                            // TOBJ1, 0.02 K per LSB, PEC verified
    println!("ambient {:.2} °C", sensor.read_ambient_temperature().expect("ambient")); // Read ambient temperature, () → f32 °C
                                                                            // TA, die temperature
    match sensor.read_object2_temperature() {                              // Read object 2 temperature, () → f32 °C
        Ok(t) => println!("object 2 {:.2} °C", t),                          // dual-zone parts only
        Err(Mlx90614Error::SingleZone) => println!("object 2: single-zone part"),
        Err(e) => panic!("object 2: {:?}", e),
    }
    println!("raw IR1 {}", sensor.read_raw_ir(1).expect("raw IR"));        // Read raw IR, (channel 1–2) → i32
                                                                            // sign-magnitude decoded
    println!("RAM 0x06 0x{:04X}", sensor.read_ram(0x06).expect("RAM"));    // Read RAM word, (address 0x00–0x1F) → u16
                                                                            // here TA
    println!("EEPROM 0x05 0x{:04X}", sensor.read_eeprom(0x05).expect("EEPROM")); // Read EEPROM word, (address 0x00–0x1F) → u16
                                                                            // here CONFIG1

    let eps = sensor.get_emissivity().expect("emissivity");                // Read emissivity, () → f32
                                                                            // EEPROM 0x04 / 65535
    sensor.set_emissivity(&mut delay, eps).expect("set_emissivity");       // Write emissivity, (delay, epsilon 0.1–1.0) → ()
                                                                            // erase + write + verify, effective after power cycle
    let config = sensor.get_config().expect("config");                     // Read CONFIG1, () → u16
    println!("config 0x{:04X}", config);
    let fir_code = (config >> 8) & 7;
    let fir = if fir_code >= 4 { 128 << (fir_code - 4) } else { 1024 };
    sensor.set_filters(&mut delay, fir, (config & 7) as u8).expect("set_filters"); // Set filters, (delay, fir 128–1024, iir 0–7) → ()
                                                                            // CONFIG1 bits 10:8 and 2:0 only
    sensor.set_gain(&mut delay, ((config >> 11) & 7) as u8).expect("set_gain"); // Set gain, (delay, code 0–7) → ()
                                                                            // CONFIG1 bits 13:11 only
    let address = sensor.get_address().expect("address");                  // Read slave address, () → u8
                                                                            // EEPROM 0x0E bits 6:0
    sensor.set_address(&mut delay, address).expect("set_address");         // Write slave address, (delay, address 0x01–0x7F) → ()
                                                                            // effective after power cycle
    let (to_min, to_max) = sensor.get_range().expect("range");             // Read PWM range, () → (f32, f32) °C
    println!("range {:.2}..{:.2} °C", to_min, to_max);
    sensor.set_range(&mut delay, to_min, to_max).expect("set_range");      // Write PWM range, (delay, to_min_c, to_max_c) → ()
                                                                            // TOMIN/TOMAX = 100 × (T + 273.15)
    let word = sensor.read_eeprom(0x04).expect("EEPROM");
    sensor.write_eeprom(&mut delay, 0x04, word).expect("write_eeprom");    // Write EEPROM word, (delay, address, value) → ()
                                                                            // refuses 0x0F, 0x19 and the ID cells

    println!("flags 0x{:04X}", sensor.read_flags().expect("flags"));       // Read flags, () → u16
                                                                            // EEBUSY bit 7, EE_DEAD bit 5, INIT bit 4
    println!("ID 0x{:016X}", sensor.read_id().expect("id"));               // Read device ID, () → u64
                                                                            // 64 bits from EEPROM 0x1C–0x1F

    sensor.sleep().expect("sleep");                                        // Enter sleep, () → ()
                                                                            // command 0xFF + PEC, about 2.5 µA
    sleep(Duration::from_secs(1));
    sensor.wake(&mut wake_pin, &mut delay).expect("wake");                 // Wake, (wake_pin, delay) → ()
                                                                            // SDA low 40 ms, then 250 ms until valid
    println!("object {:.2} °C", sensor.read_object_temperature().expect("object"));   // Read object temperature, () → f32 °C
}
