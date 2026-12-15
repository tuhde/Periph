use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::comms::{Si4703Minimal};
use embedded_hal::delay::DelayNs;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut delay = Delay;

    // The chip must have been reset into 2-wire mode since power-on (see si4703::reset_2wire).
    let mut fm = Si4703Minimal::new(dev, Delay, 100.0, 8, false).expect("init Si4703");   // Create Si4703 driver, (i2c, delay, frequency_mhz, volume, crystal_oscillator) → Result<Si4703Minimal>

    loop {
        if let Some(freq) = fm.seek(true).expect("seek") {    // Seek to next station, (up=true) → Option<f32> MHz
            println!("{:.2} MHz", freq);
        }
        delay.delay_ms(3000);
    }
}
