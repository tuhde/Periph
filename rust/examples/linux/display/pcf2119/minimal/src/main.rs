use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::pcf2119::Variant;
use periph::chips::display::Pcf2119Minimal;

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3A);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    // vlcd = Some(5.0) switches the internal LCD voltage generator on; use None with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is None).
    let mut lcd = Pcf2119Minimal::with_config(dev, Delay, addr, Variant::Pcf2119, 'A', Some(5.0)).expect("config"); // Create PCF2119 driver, (i2c, delay, addr=0x3A, variant, charset, vlcd) 2 x 16
    lcd.init().expect("init PCF2119"); // Run initialisation sequence, () → ()

    lcd.print_at(0, 0, "Hello, Periph!").expect("print"); // Write text, (col, row, text) → ()
    lcd.print_at(0, 1, "PCF2119 2 x 16").expect("print"); // Write text, (col, row, text) → ()
}
