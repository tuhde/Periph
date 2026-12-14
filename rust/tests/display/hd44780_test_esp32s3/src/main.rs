#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::display::hd44780::Rom;
use periph::chips::display::Hd44780Full;
use periph::connection::charlcd::Pcf8574CharLcd;

esp_app_desc!();

const TEST_ADDR: u8 = 0x27;

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    // The PCF8574 backpack supports 100 kHz at most
    let dev = I2c::new(peripherals.I2C0, Config::default().with_frequency(esp_hal::time::Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut passed = 0i32;
    let mut failed = 0i32;

    // The driver is write-only, so the tests check that every call completes without a bus
    // error (a NACK is an error); the display is judged by eye.
    let link = Pcf8574CharLcd::new(dev, Delay::new(), TEST_ADDR);
    let mut lcd = match Hd44780Full::new(link, 16, 2, Rom::A00, false) {
        Ok(lcd) => {
            check_true!(true, "init", passed, failed);
            lcd
        }
        Err(_) => {
            println!("FAIL init");
            println!("===DONE: 0 passed, 1 failed===");
            loop {}
        }
    };
    let text_ok = lcd.clear().is_ok()
        && lcd.print_at(0, 0, "HD44780 test").is_ok()
        && lcd.set_cursor(30, 5).is_ok()
        && lcd.write("21\u{b0}C").is_ok()
        && lcd.write_char(0x41).is_ok()
        && lcd.home().is_ok();
    check_true!(text_ok, "text", passed, failed);
    let control_ok = lcd.display(true).is_ok()
        && lcd.cursor(true, true).is_ok()
        && lcd.cursor(false, false).is_ok()
        && lcd.set_entry_mode(true, false).is_ok()
        && lcd.shift_display(true).is_ok()
        && lcd.shift_display(false).is_ok()
        && lcd.shift_cursor(true).is_ok()
        && lcd.shift_cursor(false).is_ok()
        && lcd.set_ddram_address(0x10).is_ok()
        && lcd.home().is_ok();
    check_true!(control_ok, "display_control", passed, failed);
    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    let raw_ok = lcd.create_char(0, &heart).is_ok()
        && lcd.set_cursor(0, 1).is_ok()
        && lcd.write_char(0).is_ok()
        && lcd.backlight(false).is_ok()
        && lcd.backlight(true).is_ok()
        && lcd.send_command(0x0C).is_ok()
        && lcd.send_data(0x2A).is_ok();
    check_true!(raw_ok, "custom_char_and_raw", passed, failed);
    check_true!(lcd.create_char(8, &heart).is_err(), "create_char_invalid_index", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
