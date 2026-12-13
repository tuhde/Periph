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
use periph::chips::display::st7735::{color565, MipiTftFullOps, Panel, St7735Full, BLUE, GREEN, RED, WHITE};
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
    let spi_bus = Spi::new(peripherals.SPI2, Config::default().with_frequency(Rate::from_mhz(15)))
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

    let mut tft = St7735Full::new(connection, Panel::Green128x160, 0, None, None, None, None, None).expect("init");
    check_true!(true, "init_valid", passed, failed);
    check_true!(tft.width() == 128 && tft.height() == 160, "geometry_128x160", passed, failed);
    let swapped = tft.set_rotation(1).is_ok() && tft.width() == 160 && tft.height() == 128;
    check_true!(swapped && tft.set_rotation(0).is_ok(), "rotation_swaps_size", passed, failed);
    check_true!(color565(255, 0, 0) == RED, "color565", passed, failed);
    check_true!(tft.begin_pixels(0, 0, 129, 1).is_err(), "window_outside_rejected", passed, failed);
    let ok = tft.fill(BLUE).is_ok()
        && tft.fill_rect(10, 10, 40, 30, RED).is_ok()
        && tft.draw_line(0, 0, 127, 159, WHITE).is_ok()
        && tft.draw_rect(20, 60, 50, 40, GREEN, false).is_ok()
        && tft.blit(5, 5, 4, 4, &[0u8; 32]).is_ok()
        && tft.begin_pixels(100, 100, 8, 8).is_ok()
        && tft.write_pixels(&[0u8; 128]).is_ok()
        && tft.end_pixels().is_ok()
        && tft.set_scroll_area(0, 0).is_ok()
        && tft.scroll(10).is_ok()
        && tft.scroll_off().is_ok()
        && tft.set_partial_area(0, 99).is_ok()
        && tft.partial_off().is_ok()
        && tft.set_idle(true).is_ok()
        && tft.set_idle(false).is_ok()
        && tft.set_gamma_curve(1).is_ok()
        && tft.set_vcom(14).is_ok()
        && tft.set_frame_rate(1, 44, 45).is_ok()
        && tft.sleep().is_ok()
        && tft.wake().is_ok()
        && tft.display_off().is_ok()
        && tft.display_on().is_ok();
    check_true!(ok, "commands_accepted", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);

    loop {}
}
