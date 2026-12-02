use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::Pcf2116Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Pcf2116Minimal::new(dev, Delay, addr); // Create PCF2116 driver, (i2c, delay, addr=0x3A) 2 x 24
    lcd.init().expect("init PCF2116"); // Run initialisation sequence, () → ()

    lcd.print_at(0, 0, "Hello, Periph!").expect("print"); // Write text, (col, row, text) → ()
    lcd.print_at(0, 1, "PCF2116 2 x 24").expect("print"); // Write text, (col, row, text) → ()
}
