#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_hal::time::Rate;
use esp_println::println;
use periph::chips::temperature::{Mlx90640Error, Mlx90640Full, Mlx90640Minimal, Mlx90640SubpageMode, MLX90640_PIXELS, MLX90640_RAM_WORDS};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn plausible(v: &[f32]) -> bool {
    v.iter().all(|t| t.is_nan() || (-40.0..=300.0).contains(t))
}

fn valid(v: &[f32]) -> usize {
    v.iter().filter(|t| !t.is_nan()).count()
}

const ADDR: u8 = 0x33;

// Hardware test (I²C at 400 kHz): no EEPROM write (the I²C address change is only checked for its guard).
#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());
    let mut delay = Delay::new();
    let addr = ADDR;

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2c::new(peripherals.I2C0, Config::default().with_frequency(Rate::from_khz(400)))
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut minimal = Mlx90640Minimal::new(i2c, addr);
    check_true!(minimal.init(&mut delay).is_ok(), "minimal_init", passed, failed);
    let mut frame = [0f32; MLX90640_PIXELS];
    let ok = minimal.read_frame(&mut delay, &mut frame).is_ok();
    check_true!(ok && plausible(&frame) && valid(&frame) >= 760, "frame", passed, failed);
    let a = minimal.read_ambient(&mut delay).unwrap_or(f32::NAN);
    check_true!(a > -40.0 && a < 85.0, "ambient", passed, failed);

    let mut full = Mlx90640Full::new(minimal.release(), addr);
    check_true!(full.init(&mut delay).is_ok(), "full_init", passed, failed);
    let control = full.read_register(0x800D).unwrap_or(0);
    check_true!(control & 0x1000 != 0, "control_chess", passed, failed);
    let s0 = full.read_subpage(&mut delay, &mut frame).unwrap_or(9);
    let n = valid(&frame);
    check_true!((380..=384).contains(&n), "subpage_half_valid", passed, failed);
    let s1 = full.read_subpage(&mut delay, &mut frame).unwrap_or(9);
    check_true!(s0 < 2 && s1 < 2 && s0 != s1, "subpages_alternate", passed, failed);
    let px = full.read_pixel(&mut delay, 12, 16).unwrap_or(f32::NAN);
    check_true!(px > -40.0 && px < 300.0, "read_pixel", passed, failed);
    check_true!(matches!(full.read_pixel(&mut delay, 0, 32), Err(Mlx90640Error::InvalidArgument)), "read_pixel_range", passed, failed);
    let mut raw = [0i16; MLX90640_RAM_WORDS];
    check_true!(full.read_raw(&mut raw).is_ok() && raw[778] != 0, "read_raw", passed, failed);

    full.clear_data_ready().expect("clear_data_ready");
    check_true!(!full.data_ready().unwrap_or(true), "data_ready_cleared", passed, failed);
    delay.delay_millis(1200);
    check_true!(full.data_ready().unwrap_or(false), "data_ready_set", passed, failed);

    full.set_refresh_rate(4.0).expect("set_refresh_rate");
    check_true!(full.get_refresh_rate().unwrap_or(0.0) == 4.0, "refresh_rate", passed, failed);
    check_true!(matches!(full.set_refresh_rate(3.0), Err(Mlx90640Error::InvalidArgument)), "refresh_rate_invalid", passed, failed);
    full.set_resolution(19).expect("set_resolution");
    check_true!(full.get_resolution().unwrap_or(0) == 19, "resolution", passed, failed);
    let ok = full.read_frame(&mut delay, &mut frame).is_ok();
    check_true!(ok && plausible(&frame), "frame_19bit", passed, failed);
    full.set_resolution(18).expect("set_resolution");
    full.set_subpage_mode(Mlx90640SubpageMode::Subpage1).expect("set_subpage_mode");
    check_true!(full.read_register(0x800D).unwrap_or(0) & 0x0079 == 0x0019, "subpage_mode_reg", passed, failed);
    full.clear_data_ready().expect("clear_data_ready");
    delay.delay_millis(600);
    let a = full.read_subpage(&mut delay, &mut frame).unwrap_or(9);
    let b = full.read_subpage(&mut delay, &mut frame).unwrap_or(9);
    check_true!(a == 1 && b == 1, "subpage_repeat", passed, failed);
    full.set_subpage_mode(Mlx90640SubpageMode::Alternate).expect("set_subpage_mode");
    full.set_chess_mode(false).expect("set_chess_mode");
    check_true!(full.read_register(0x800D).unwrap_or(0xFFFF) & 0x1000 == 0, "interleaved", passed, failed);
    full.set_chess_mode(true).expect("set_chess_mode");

    check_true!(full.set_emissivity(0.95).is_ok() && full.get_emissivity() == 0.95, "emissivity", passed, failed);
    check_true!(matches!(full.set_emissivity(0.0), Err(Mlx90640Error::InvalidArgument)), "emissivity_range", passed, failed);
    full.set_emissivity(1.0).expect("set_emissivity");
    full.set_reflected_temperature(Some(20.0));
    let ok = full.read_frame(&mut delay, &mut frame).is_ok();
    check_true!(ok && plausible(&frame), "reflected_frame", passed, failed);
    full.set_reflected_temperature(None);

    let mut bad = [0u16; 16];
    check_true!(full.bad_pixels(&mut bad) <= 8, "bad_pixels_few", passed, failed);
    full.correct_bad_pixels(true);
    let ok = full.read_frame(&mut delay, &mut frame).is_ok();
    check_true!(ok && valid(&frame) == MLX90640_PIXELS, "corrected_frame_valid", passed, failed);
    full.correct_bad_pixels(false);

    check_true!(matches!(full.set_i2c_address(&mut delay, 0x34, false), Err(Mlx90640Error::EepromGuard)), "i2c_address_guard", passed, failed);
    check_true!(matches!(full.write_register(0x240C, 0x1901), Err(Mlx90640Error::Protected)), "write_register_eeprom", passed, failed);
    full.write_register(0x800D, control).expect("write_register");
    check_true!(full.read_register(0x800D).unwrap_or(0) == control, "write_register", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
