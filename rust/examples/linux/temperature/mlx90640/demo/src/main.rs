//! Demo for the MLX90640 — thermal camera.
//!
//! Sets 4 Hz per subpage and prints a complete frame once per second for 20 s
//! as an ASCII image (eight temperature bands) with the minimum, maximum,
//! hotspot position and ambient temperature. Reports the failed pixels, shows
//! the effect of emissivity 0.95, reads the centre pixel, switches to 16-bit
//! resolution and to subpage 0 only, then restores the defaults. Programming
//! a new I²C address is documented but skipped (it writes the EEPROM).

use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90640Full, Mlx90640SubpageMode, MLX90640_I2C_ADDRESS, MLX90640_PIXELS, MLX90640_RAM_WORDS};
use std::thread::sleep;
use std::time::{Duration, Instant};

const BANDS: &[u8] = b" .:-=+*#";

fn show(frame: &[f32; MLX90640_PIXELS]) {
    let (mut lo, mut hi, mut hot) = (f32::MAX, f32::MIN, 0);
    for (i, &t) in frame.iter().enumerate() {
        if t.is_nan() {
            continue;
        }
        lo = lo.min(t);
        if t > hi {
            hi = t;
            hot = i;
        }
    }
    let span = if hi > lo { hi - lo } else { 1.0 };
    for r in 0..24 {
        let line: String = (0..32)
            .map(|c| {
                let t = frame[r * 32 + c];
                if t.is_nan() { '?' } else { BANDS[(((t - lo) / span * 8.0) as usize).min(7)] as char }
            })
            .collect();
        println!("{}", line);
    }
    println!("min {:.1} °C  max {:.1} °C  hotspot row {} column {}", lo, hi, hot / 32, hot % 32);
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90640Full::new(dev, MLX90640_I2C_ADDRESS);      // Create MLX90640 Full driver, (i2c, addr=0x33)
    sensor.init(&mut delay).expect("init");                              // Read the EEPROM calibration, (delay) → Result<()>
    let mut frame = [0f32; MLX90640_PIXELS];

    // --- Camera setup: 4 Hz per subpage, defaults otherwise ---
    sensor.set_refresh_rate(4.0).unwrap();                               // Set refresh rate, (hertz) → Result<()>
    println!("refresh {} Hz, {} bit", sensor.get_refresh_rate().unwrap(), sensor.get_resolution().unwrap()); // Read refresh rate, () → Result<f32> Hz; Read ADC resolution, () → Result<u8> bits
    let mut bad = [0u16; 8];
    let n = sensor.bad_pixels(&mut bad);                                 // List bad pixels, (&mut [u16]) → usize
    println!("failed/outlier pixels: {:?}", &bad[..n.min(bad.len())]);
    sensor.correct_bad_pixels(true);                                     // Enable bad-pixel correction, (on) → ()

    // --- Thermal camera: one frame per second for 20 s ---
    for _ in 0..20 {
        let start = Instant::now();
        sensor.read_frame(&mut delay, &mut frame).unwrap();              // Read frame, (delay, &mut [f32; 768]) → Result<()> °C
        show(&frame);
        println!("ambient {:.1} °C", sensor.read_ambient(&mut delay).unwrap()); // Read ambient, (delay) → Result<f32> °C
        sleep(Duration::from_secs(1).saturating_sub(start.elapsed()));
    }

    // --- Emissivity: 1.0 → 0.95 raises the computed temperatures ---
    let centre = sensor.read_pixel(&mut delay, 12, 16).unwrap();         // Read pixel, (delay, row, column) → Result<f32> °C
    sensor.set_emissivity(0.95).unwrap();                                // Set emissivity, (epsilon) → Result<()>
    sensor.set_reflected_temperature(None);                              // Set reflected temperature, (Option<f32>) → () (None = Ta − 8 °C)
    let lowered = sensor.read_pixel(&mut delay, 12, 16).unwrap();        // Read pixel, (delay, row, column) → Result<f32> °C
    println!("centre: ε=1.0 {:.2} °C, ε={} {:.2} °C", centre, sensor.get_emissivity(), lowered); // Read emissivity, () → f32
    sensor.set_emissivity(1.0).unwrap();                                 // Set emissivity, (epsilon) → Result<()>

    // --- 16-bit resolution and subpage 0 only ---
    sensor.set_resolution(16).unwrap();                                  // Set ADC resolution, (bits) → Result<()>
    sensor.set_subpage_mode(Mlx90640SubpageMode::Subpage0).unwrap();     // Set subpage mode, (mode) → Result<()>
    sensor.clear_data_ready().unwrap();                                  // Clear new_data, () → Result<()>
    while !sensor.data_ready().unwrap() {                                // Read new_data, () → Result<bool>
        sleep(Duration::from_millis(10));
    }
    let subpage = sensor.read_subpage(&mut delay, &mut frame).unwrap();  // Read subpage, (delay, &mut [f32; 768]) → Result<u8>
    println!("subpage {} at 16 bit: centre {:.1} °C", subpage, frame[12 * 32 + 16]);
    let mut raw = [0i16; MLX90640_RAM_WORDS];
    sensor.read_raw(&mut raw).unwrap();                                  // Read raw RAM, (&mut [i16; 832]) → Result<()>
    println!("raw Ta_PTAT {} VDDpix {}", raw[800], raw[810]);

    // --- Step mode trigger and raw register access ---
    sensor.step_measurement().unwrap();                                  // Start step measurement, () → Result<()>
    println!("status 0x{:04X}", sensor.read_register(0x8000).unwrap());  // Read register, (address) → Result<u16>

    // --- Restore the defaults: chess pattern, alternating subpages, 18 bit, 2 Hz ---
    sensor.set_chess_mode(true).unwrap();                                // Set reading pattern, (chess) → Result<()>
    sensor.set_subpage_mode(Mlx90640SubpageMode::Alternate).unwrap();    // Set subpage mode, (mode) → Result<()>
    sensor.set_resolution(18).unwrap();                                  // Set ADC resolution, (bits) → Result<()>
    let control = sensor.read_register(0x800D).unwrap();                 // Read register, (address) → Result<u16>
    sensor.write_register(0x800D, (control & !0x0380) | (2 << 7)).unwrap(); // Write register, (address, value) → Result<()>
    println!("restored {} Hz", sensor.get_refresh_rate().unwrap());      // Read refresh rate, () → Result<f32> Hz

    // --- Skipped: writes the EEPROM (about 10 write cycles) ---
    // sensor.set_i2c_address(&mut delay, 0x34, true).unwrap();          // Program I²C address, (delay, address, allow_eeprom_write) → Result<()>
}
