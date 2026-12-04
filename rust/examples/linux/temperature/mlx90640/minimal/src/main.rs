use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{Mlx90640Minimal, MLX90640_I2C_ADDRESS, MLX90640_PIXELS};

// The MLX90640 uses 16-bit register addresses; the driver builds them itself.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;
    let mut sensor = Mlx90640Minimal::new(dev, MLX90640_I2C_ADDRESS); // Create MLX90640 driver, (i2c, addr=0x33)
    sensor.init(&mut delay).expect("init");                           // Read the EEPROM calibration, (delay) → Result<()>
    let mut frame = [0f32; MLX90640_PIXELS];

    loop {
        sensor.read_frame(&mut delay, &mut frame).expect("frame");     // Read frame, (delay, &mut [f32; 768]) → Result<()> °C, row-major 24 × 32
        let valid = frame.iter().copied().filter(|t| !t.is_nan());
        let (lo, hi) = valid.fold((f32::MAX, f32::MIN), |(lo, hi), t| (lo.min(t), hi.max(t)));
        let ambient = sensor.read_ambient(&mut delay).expect("ambient"); // Read ambient, (delay) → Result<f32> °C
        println!("min {:.1} °C  max {:.1} °C  centre {:.1} °C  ambient {:.1} °C", lo, hi, frame[12 * 32 + 16], ambient);
    }
}
