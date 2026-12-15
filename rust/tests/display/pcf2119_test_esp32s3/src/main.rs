#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::display::pcf2119::{Layout, Variant};
use periph::chips::display::{Pcf2119Full, Pcf2119Minimal};

esp_app_desc!();

const TEST_ADDR: u8 = 0x3A;

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    // PCF2119 supports 400 kHz at most; 100 kHz is used here
    let dev = I2c::new(peripherals.I2C0, Config::default().with_frequency(esp_hal::time::Rate::from_khz(100)))
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let addr = TEST_ADDR;
    let mut passed = 0i32;
    let mut failed = 0i32;

    // Minimal
    let mut lcd = Pcf2119Minimal::with_config(dev, Delay::new(), addr, Variant::Pcf2119, 'A', Some(5.0)).unwrap();
    check_true!(lcd.init().is_ok(), "init", passed, failed);
    check_true!(lcd.clear().is_ok(), "clear", passed, failed);
    check_true!(lcd.print_at(0, 0, "PCF2119 test").is_ok(), "print_at", passed, failed);
    check_true!(lcd.set_cursor(30, 5).is_ok(), "set_cursor_out_of_range_ignored", passed, failed);
    check_true!(lcd.write("caf\u{e9}").is_ok() && lcd.write_char(0x41).is_ok(), "write", passed, failed);
    check_true!(lcd.home().is_ok(), "home", passed, failed);
    let (dev, delay) = lcd.release();

    // Full: the drivers are write-only, so every call must complete without a bus error
    // (a NACK is an error); the display is judged by eye.
    let mut full = Pcf2119Full::with_config(dev, delay, addr, Variant::Pcf2119, 'A', Some(5.0)).unwrap();
    check_true!(full.init().is_ok(), "init_full", passed, failed);
    let configured = full.configure(Layout::TwoLines).is_ok();
    check_true!(configured && full.rows() == 2 && full.columns() == 16, "configure", passed, failed);
    let control_ok = full.display(true).is_ok()
        && full.cursor(true, true).is_ok()
        && full.cursor(false, false).is_ok()
        && full.set_entry_mode(true, false).is_ok()
        && full.shift_display(true).is_ok()
        && full.shift_display(false).is_ok()
        && full.shift_cursor(true).is_ok()
        && full.shift_cursor(false).is_ok()
        && full.home().is_ok();
    check_true!(control_ok, "display_control", passed, failed);
    let heart = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];
    let chars_ok = full.create_char(8, &heart).is_ok()
        && full.create_char(9, &heart).is_ok()
        && full.write_chars(&[8, 9]).is_ok();
    check_true!(chars_ok, "custom_chars", passed, failed);
    check_true!(full.create_char(16, &heart).is_err(), "create_char_invalid_index", passed, failed);
    let voltage_ok = full.set_vlcd(Some(5.0)).is_ok()
        && full.set_icon_vlcd(Some(5.0)).is_ok()
        && full.set_voltage_multiplier(4).is_ok()
        && full.set_temperature_coefficient(0).is_ok()
        && full.set_orientation(true, true).is_ok()
        && full.set_orientation(false, false).is_ok()
        && full.set_screen(false).is_ok();
    check_true!(voltage_ok, "voltage_orientation", passed, failed);
    let icons_ok = full.set_icon(0, true, false).is_ok()
        && full.set_icon(1, true, true).is_ok()
        && full.set_icon_mode(false, true, false).is_ok()
        && full.set_icon_mode(false, false, false).is_ok()
        && full.clear_icons().is_ok();
    check_true!(icons_ok, "icons", passed, failed);
    check_true!(full.set_icon(160, true, false).is_err(), "set_icon_invalid_index", passed, failed);
    check_true!(full.reset_by_instruction().is_ok(), "reset_by_instruction", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
