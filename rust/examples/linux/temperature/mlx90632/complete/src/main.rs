use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90632Full, Mlx90632Mode, MLX90632_I2C_ADDRESS};

const WRITE_EEPROM: bool = false;   // set true to rewrite the refresh rate (limited EEPROM write cycles)
const EXTENDED_RANGE: bool = false; // set true on a medical-version part to try the extended range

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90632Full::new(dev, MLX90632_I2C_ADDRESS); // Create MLX90632 Full driver, (i2c, addr=0x3A)
                                                                    // no bus access
    sensor.init(&mut delay).expect("init");                         // Read calibration, (delay) → Result<()>
                                                                    // waits for eeprom_busy = 0, sets brown_out

    println!("product code 0x{:04X}", sensor.product_code().expect("product_code")); // Read product code, () → Result<u16>
                                                                    // EE_PRODUCT_CODE 0x2409: version and FOV
    let id = sensor.chip_id().expect("chip_id");                    // Read chip ID, () → Result<[u16; 3]>
                                                                    // 0x2405–0x2407
    println!("chip ID {:04X} {:04X} {:04X}", id[0], id[1], id[2]);

    let (obj, amb) = sensor.read(&mut delay).expect("read");        // Read temperatures, (delay) → Result<(object °C, ambient °C)>
                                                                    // waits for new_data, clears it afterwards
    println!("object {:.2} °C  ambient {:.2} °C", obj, amb);
    println!("object {:.2} °C", sensor.read_object(&mut delay).expect("object"));   // Read object temperature, (delay) → Result<f32 °C>
                                                                    // still reads the full RAM set
    println!("ambient {:.2} °C", sensor.read_ambient(&mut delay).expect("ambient")); // Read ambient temperature, (delay) → Result<f32 °C>
                                                                    // sensor package temperature
    println!("raw {:?}", sensor.read_raw().expect("raw"));          // Read raw RAM words, () → Result<Vec<i16, 9>>
                                                                    // RAM_4–RAM_9 (RAM_52–RAM_60 in extended range)
    println!("new data {}", sensor.new_data().expect("new_data"));  // Read new_data flag, () → Result<bool>
                                                                    // REG_STATUS bit 0
    sensor.clear_new_data().expect("clear_new_data");              // Clear new_data, () → Result<()>
                                                                    // read-modify-write of REG_STATUS
    println!("cycle position {}", sensor.cycle_position().expect("cycle_position")); // Read cycle position, () → Result<u8>
                                                                    // REG_STATUS[6:2], 1 or 2

    sensor.set_emissivity(0.95).expect("emissivity");               // Set emissivity, (epsilon) → Result<()>
                                                                    // 0.1–1.0, driver-side only
    println!("emissivity {}", sensor.get_emissivity());             // Read emissivity, () → f32
    println!("object at 0.95 {:.2} °C", sensor.read_object(&mut delay).expect("object")); // Read object temperature, (delay) → Result<f32 °C>
    sensor.set_emissivity(1.0).expect("emissivity");                // Set emissivity, (epsilon) → Result<()>

    sensor.set_mode(Mlx90632Mode::Step).expect("mode");             // Set mode, (mode) → Result<()>
                                                                    // Halt, SleepStep, Step, Continuous
    let (obj, amb) = sensor.measure_once(&mut delay).expect("measure_once"); // Step measurement, (delay) → Result<(object °C, ambient °C)>
                                                                    // two soc triggers so both table halves are fresh
    println!("step: object {:.2} °C  ambient {:.2} °C", obj, amb);
    sensor.set_mode(Mlx90632Mode::Continuous).expect("mode");       // Set mode, (mode) → Result<()>

    println!("refresh rate {} Hz", sensor.get_refresh_rate().expect("rate")); // Read refresh rate, () → Result<f32 Hz>
                                                                    // EE_MEAS_1 bits 10:8
    if WRITE_EEPROM {
        sensor.set_refresh_rate(&mut delay, 2.0, true).expect("rate"); // Write refresh rate, (delay, hertz, allow_eeprom_write) → Result<()>
                                                                    // 0.5–64 Hz, EEPROM erase + write in halt mode
    }
    if EXTENDED_RANGE {
        sensor.set_measurement_type(&mut delay, true).expect("type"); // Select measurement type, (delay, extended) → Result<()>
                                                                    // reset, halt, meas_select 0x11, mode restored
        let (obj, _) = sensor.read(&mut delay).expect("read");      // Read temperatures, (delay) → Result<(object °C, ambient °C)>
        println!("extended object {:.2} °C", obj);
        sensor.set_measurement_type(&mut delay, false).expect("type"); // Select measurement type, (delay, extended) → Result<()>
    }

    let control = sensor.read_register(0x3001).expect("read_register"); // Read register, (address) → Result<u16>
                                                                    // raw 16-bit word, here REG_CONTROL
    println!("REG_CONTROL 0x{:04X}", control);
    sensor.write_register(0x3001, control).expect("write_register"); // Write register, (address, value) → Result<()>
                                                                    // EEPROM region 0x2400–0x24FF refused

    sensor.soft_reset(&mut delay).expect("soft_reset");             // Soft reset, (delay) → Result<()>
                                                                    // 0x3005 ← 0x0006, then re-initialise
    println!("after reset {:.2} °C", sensor.read_object(&mut delay).expect("object")); // Read object temperature, (delay) → Result<f32 °C>
}
