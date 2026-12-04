use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90640Full, Mlx90640SubpageMode, MLX90640_I2C_ADDRESS, MLX90640_PIXELS, MLX90640_RAM_WORDS};

const WRITE_EEPROM: bool = false; // set true to program a new I²C address (limited EEPROM write cycles)

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90640Full::new(dev, MLX90640_I2C_ADDRESS);      // Create MLX90640 Full driver, (i2c, addr=0x33)
    sensor.init(&mut delay).expect("init");                              // Read the EEPROM calibration, (delay) → Result<()>
                                                                         // waits 80 ms + one refresh period, 832 EEPROM words
    let mut frame = [0f32; MLX90640_PIXELS];
    sensor.read_frame(&mut delay, &mut frame).expect("frame");           // Read frame, (delay, &mut [f32; 768]) → Result<()> °C
                                                                         // two subpages, NaN for failed pixels
    println!("pixel (0,0) {:.1} °C", frame[0]);
    println!("ambient {:.2} °C", sensor.read_ambient(&mut delay).unwrap()); // Read ambient, (delay) → Result<f32> °C
                                                                         // Ta from a new subpage
    let subpage = sensor.read_subpage(&mut delay, &mut frame).unwrap();  // Read subpage, (delay, &mut [f32; 768]) → Result<u8>
                                                                         // only that subpage's chess pixels are valid
    println!("subpage {}", subpage);
    println!("pixel (12,16) {:.2} °C", sensor.read_pixel(&mut delay, 12, 16).unwrap()); // Read pixel, (delay, row, column) → Result<f32> °C
                                                                         // computes only that pixel from its next subpage
    let mut raw = [0i16; MLX90640_RAM_WORDS];
    sensor.read_raw(&mut raw).unwrap();                                  // Read raw RAM, (&mut [i16; 832]) → Result<()>
                                                                         // 0x0400–0x073F, signed
    println!("raw VDDpix {} PTAT {}", raw[810], raw[800]);
    println!("data ready {}", sensor.data_ready().unwrap());             // Read new_data, () → Result<bool>
                                                                         // status register bit 3
    sensor.clear_data_ready().unwrap();                                  // Clear new_data, () → Result<()>

    sensor.set_refresh_rate(4.0).unwrap();                               // Set refresh rate, (hertz) → Result<()>
                                                                         // 0.5–64 Hz per subpage
    println!("refresh rate {} Hz", sensor.get_refresh_rate().unwrap());  // Read refresh rate, () → Result<f32> Hz
    sensor.set_resolution(19).unwrap();                                  // Set ADC resolution, (bits) → Result<()>
                                                                         // 16–19, corrected in the calculation
    println!("resolution {} bit", sensor.get_resolution().unwrap());     // Read ADC resolution, () → Result<u8> bits
    sensor.set_resolution(18).unwrap();                                  // Set ADC resolution, (bits) → Result<()>
    sensor.set_chess_mode(false).unwrap();                               // Set reading pattern, (chess) → Result<()>
                                                                         // interleaved: offset correction, lower accuracy
    sensor.set_chess_mode(true).unwrap();                                // Set reading pattern, (chess) → Result<()>
    sensor.set_subpage_mode(Mlx90640SubpageMode::Subpage0).unwrap();     // Set subpage mode, (mode) → Result<()>
                                                                         // Alternate, Subpage0, Subpage1
    sensor.set_subpage_mode(Mlx90640SubpageMode::Alternate).unwrap();    // Set subpage mode, (mode) → Result<()>

    sensor.set_emissivity(0.95).unwrap();                                // Set emissivity, (epsilon) → Result<()>
                                                                         // 0.1–1.0, driver-side only
    println!("emissivity {}", sensor.get_emissivity());                  // Read emissivity, () → f32
    sensor.set_reflected_temperature(Some(20.0));                        // Set reflected temperature, (Option<f32>) → ()
                                                                         // None = Ta − 8 °C
    sensor.set_reflected_temperature(None);                              // Set reflected temperature, (Option<f32>) → ()
    sensor.set_emissivity(1.0).unwrap();                                 // Set emissivity, (epsilon) → Result<()>

    let mut bad = [0u16; 8];
    let n = sensor.bad_pixels(&mut bad);                                 // List bad pixels, (&mut [u16]) → usize
                                                                         // frame indices: failed (0x0000) or outlier
    println!("bad pixels {:?}", &bad[..n.min(bad.len())]);
    sensor.correct_bad_pixels(true);                                     // Enable bad-pixel correction, (on) → ()
                                                                         // mean of the valid neighbours in read_frame
    sensor.read_frame(&mut delay, &mut frame).unwrap();                  // Read frame, (delay, &mut [f32; 768]) → Result<()> °C
    sensor.correct_bad_pixels(false);                                    // Enable bad-pixel correction, (on) → ()

    sensor.step_measurement().unwrap();                                  // Start step measurement, () → Result<()>
                                                                         // sets start_of_measurement in 0x8000

    let control = sensor.read_register(0x800D).unwrap();                 // Read register, (address) → Result<u16>
                                                                         // control register 1
    println!("control register 1 0x{:04X}", control);
    sensor.write_register(0x800D, control).unwrap();                     // Write register, (address, value) → Result<()>
                                                                         // EEPROM region 0x2400–0x273F refused
    if WRITE_EEPROM {
        sensor.set_i2c_address(&mut delay, 0x34, true).unwrap();         // Program I²C address, (delay, address, allow_eeprom_write) → Result<()>
                                                                         // erase + write 0x240F, active after power cycle
    }
}
