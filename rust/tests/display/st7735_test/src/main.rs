//! Hardware smoke test of the ST7735 driver on a Linux host (spidev + gpio-cdev).
//!
//! The picture itself is verified by eye (see the demo example).
//! Wire D/C# and RES# to the GPIO lines below (env overrides); the chip has no BUSY line.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::st7735::{color565, MipiTftFullOps, Panel, St7735Full, BLUE, GREEN, RED, WHITE};
use periph::connection::display::{DisplayConnection, NoPin, WireMode};
use spidev::{SpiModeFlags, Spidev, SpidevOptions};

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

// Dummy CS: spidev manages CS# in the kernel.
struct NullCs;
impl embedded_hal::digital::ErrorType for NullCs {
    type Error = core::convert::Infallible;
}
impl embedded_hal::digital::OutputPin for NullCs {
    fn set_low(&mut self) -> Result<(), Self::Error> {
        Ok(())
    }
    fn set_high(&mut self) -> Result<(), Self::Error> {
        Ok(())
    }
}

fn env_u32(name: &str, default: u32) -> u32 {
    std::env::var(name).ok().and_then(|v| v.parse().ok()).unwrap_or(default)
}

fn main() {
    let chip_path = std::env::var("GPIO_CHIP").unwrap_or_else(|_| "/dev/gpiochip0".into());
    let spi_bus = env_u32("SPI_BUS", 0);
    let spi_device = env_u32("SPI_DEVICE", 0);
    let dc_offset = env_u32("DISPLAY_DC", 25);
    let res_offset = env_u32("DISPLAY_RES", 24);

    let mut chip = Chip::new(&chip_path).expect("open gpio chip");
    let dc = CdevPin::new(
        chip.get_line(dc_offset).expect("dc line")
            .request(LineRequestFlags::OUTPUT, 0, "display_test").expect("request dc"),
    ).expect("dc pin");
    let res = CdevPin::new(
        chip.get_line(res_offset).expect("res line")
            .request(LineRequestFlags::OUTPUT, 1, "display_test").expect("request res"),
    ).expect("res pin");

    let mut spi = Spidev::open(format!("/dev/spidev{}.{}", spi_bus, spi_device)).expect("open spidev");
    spi.configure(
        &SpidevOptions::new()
            .max_speed_hz(15_000_000)
            .mode(SpiModeFlags::SPI_MODE_0)
            .build(),
    )
    .expect("configure spidev");
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).expect("spi device");

    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex)
        .expect("new connection");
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
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
