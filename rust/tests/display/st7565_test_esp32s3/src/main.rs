#![no_std]
#![no_main]

use embedded_hal_bus::spi::ExclusiveDevice;
use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::gpio::{Level, Output, OutputConfig};
use esp_hal::spi::master::{Config, Spi};
use esp_hal::time::Rate;
use esp_println::println;
use periph::chips::display::st7565::{Config as LcdConfig, St7565Full};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond {
            println!("PASS {}", $label);
            $passed += 1;
        } else {
            println!("FAIL {}", $label);
            $failed += 1;
        }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    // SPI2: DIN on GPIO3 (MOSI), CLK on GPIO5 (SCK); CS# on GPIO4 (driven by ExclusiveDevice).
    let spi_bus = Spi::new(peripherals.SPI2, Config::default().with_frequency(Rate::from_mhz(4)))
        .unwrap()
        .with_mosi(peripherals.GPIO3)
        .with_sck(peripherals.GPIO5);
    let cs = Output::new(peripherals.GPIO4, Level::High, OutputConfig::default());
    let device = ExclusiveDevice::new(spi_bus, cs, Delay::new()).unwrap();

    // D/C# on GPIO6, RES# on GPIO7 (no BUSY line).
    let dc = Output::new(peripherals.GPIO6, Level::Low, OutputConfig::default());
    let res = Output::new(peripherals.GPIO7, Level::High, OutputConfig::default());

    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay::new(), WireMode::Simplex)
        .unwrap();

    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut lcd = St7565Full::new_spi(connection, LcdConfig::st7565()).expect("init");
    check_true!(true, "init_valid", passed, failed);
    check_true!(lcd.width() == 128 && lcd.height() == 64, "geometry_128x64", passed, failed);
    lcd.draw_rect(0, 0, 128, 64, true, false);
    check_true!(lcd.get_pixel(0, 0) && !lcd.get_pixel(5, 5), "framebuffer_readback", passed, failed);
    check_true!(lcd.set_contrast(64).is_err(), "contrast_range_rejected", passed, failed);
    check_true!(lcd.set_booster(7).is_err(), "booster_rejected", passed, failed);
    lcd.draw_line(0, 0, 127, 63, true);
    let ok = lcd.show().is_ok()
        && lcd.show_page(0).is_ok()
        && lcd.write_icons(&[0u8; 128]).is_ok()
        && lcd.set_contrast(30).is_ok()
        && lcd.set_contrast(22).is_ok()
        && lcd.set_regulation_ratio(6.0).is_ok()
        && lcd.set_regulation_ratio(6.5).is_ok()
        && lcd.set_bias(7).is_ok()
        && lcd.set_bias(9).is_ok()
        && lcd.set_invert(true).is_ok()
        && lcd.set_invert(false).is_ok()
        && lcd.set_all_on(true).is_ok()
        && lcd.set_all_on(false).is_ok()
        && lcd.set_flip(true, true).is_ok()
        && lcd.set_flip(false, false).is_ok()
        && lcd.set_start_line(16).is_ok()
        && lcd.set_start_line(0).is_ok()
        && lcd.set_display(false).is_ok()
        && lcd.set_display(true).is_ok()
        && lcd.sleep().is_ok()
        && lcd.wake().is_ok()
        && lcd.refresh().is_ok();
    check_true!(ok, "commands_accepted", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);

    loop {}
}
