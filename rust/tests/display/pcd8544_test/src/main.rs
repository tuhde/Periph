//! Hardware smoke test of the PCD8544 driver on a Linux host (spidev + gpio-cdev).
//!
//! The picture itself is verified by eye (see the demo example).
//! Wire D/C# and RES# to the GPIO lines below (env overrides); the chip has no BUSY line.
use embedded_hal_bus::spi::ExclusiveDevice;
use gpio_cdev::{Chip, LineRequestFlags};
use linux_embedded_hal::{CdevPin, Delay, SpidevBus};
use periph::chips::display::pcd8544::{Config, Pcd8544Full};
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
            .max_speed_hz(4_000_000)
            .mode(SpiModeFlags::SPI_MODE_0)
            .build(),
    )
    .expect("configure spidev");
    let device = ExclusiveDevice::new_no_delay(SpidevBus(spi), NullCs).expect("spi device");

    let connection = DisplayConnection::new(device, dc, Some(res), None::<NoPin>, Delay, WireMode::Simplex)
        .expect("new connection");
    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut lcd = Pcd8544Full::new(connection, Config::default()).expect("init");
    check_true!(true, "init_valid", passed, failed);
    lcd.draw_rect(0, 0, 84, 48, true, false);
    check_true!(lcd.get_pixel(0, 0) && !lcd.get_pixel(5, 5), "framebuffer_readback", passed, failed);
    check_true!(lcd.set_contrast(91).is_err(), "contrast_range_rejected", passed, failed);
    check_true!(lcd.set_bias(8).is_err(), "bias_range_rejected", passed, failed);
    lcd.draw_line(0, 0, 83, 47, true);
    let ok = lcd.show().is_ok()
        && lcd.show_page(0).is_ok()
        && lcd.set_contrast(70).is_ok()
        && lcd.set_contrast(60).is_ok()
        && lcd.set_bias(4).is_ok()
        && lcd.set_bias(3).is_ok()
        && lcd.set_temp_coefficient(2).is_ok()
        && lcd.set_temp_coefficient(0).is_ok()
        && lcd.set_invert(true).is_ok()
        && lcd.set_invert(false).is_ok()
        && lcd.set_all_on(true).is_ok()
        && lcd.set_all_on(false).is_ok()
        && lcd.set_display(false).is_ok()
        && lcd.set_display(true).is_ok()
        && lcd.sleep().is_ok()
        && lcd.wake().is_ok()
        && lcd.refresh().is_ok();
    check_true!(ok, "commands_accepted", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
