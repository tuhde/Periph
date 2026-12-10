//! Hardware test of the SSD1327 driver on a Linux host (/dev/i2c-N).
//!
//! The picture itself is verified by eye (see the demo example).
use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::ssd1327::Ssd1327Full;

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

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3C);
    let mut passed = 0i32;
    let mut failed = 0i32;

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut chip = Ssd1327Full::new(dev, addr, Delay, 128, 128, 0x00).expect("init SSD1327");

    check_true!(chip.width() == 128 && chip.height() == 128, "geometry_128x128", passed, failed);

    chip.clear(0);
    for g in 0..16 {
        chip.draw_rect(g * 8, 0, 8, 128, g as u8, true);
    }
    chip.draw_rect(0, 0, 128, 128, 15, false);
    chip.draw_line(0, 0, 127, 127, 8);
    chip.show().expect("show");
    check_true!(chip.get_pixel(8, 5) == 1 && chip.get_pixel(127, 5) == 15, "framebuffer_pixels", passed, failed);
    chip.draw_rect(100, 100, 20, 20, 15, true);
    chip.show_region(100, 100, 20, 20).expect("show_region");

    chip.set_contrast(0x40).expect("set_contrast");
    chip.set_contrast(0x7F).expect("set_contrast");
    chip.set_invert(true).expect("set_invert");
    chip.set_invert(false).expect("set_invert");
    chip.set_all_on(1).expect("set_all_on");
    chip.set_all_on(2).expect("set_all_on");
    chip.set_all_on(0).expect("set_all_on");
    chip.set_flip(true, true).expect("set_flip");
    chip.set_flip(false, false).expect("set_flip");
    chip.set_start_line(16).expect("set_start_line");
    chip.set_start_line(0).expect("set_start_line");
    chip.set_display_offset(0).expect("set_display_offset");
    chip.set_multiplex(128).expect("set_multiplex");
    chip.set_clock(1, 0).expect("set_clock");
    chip.set_phase_length(4, 7).expect("set_phase_length");
    chip.set_second_precharge(false, 4).expect("set_second_precharge");
    chip.set_precharge_voltage(5).expect("set_precharge_voltage");
    chip.set_vcomh(5).expect("set_vcomh");
    chip.set_gray_table(Some(&[1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28])).expect("set_gray_table");
    chip.set_gray_table(None).expect("set_gray_table");
    chip.set_command_lock(false).expect("set_command_lock");
    chip.set_scroll_horizontal(true, 0, 127, 0, 0, 63).expect("set_scroll_horizontal");
    chip.scroll_start().expect("scroll_start");
    chip.scroll_stop().expect("scroll_stop");
    chip.sleep(true).expect("sleep");
    chip.wake().expect("wake");
    chip.show().expect("show");
    check_true!(true, "commands_accepted", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed != 0 {
        std::process::exit(1);
    }
}
