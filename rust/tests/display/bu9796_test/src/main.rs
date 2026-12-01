use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::display::{AllPixels, Bu9796Full, Bu9796Minimal};

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x3E);

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut lcd = Bu9796Minimal::new(i2c, Delay, addr);
    check_true!(lcd.init().is_ok(), "init", passed, failed);
    let ok = lcd.set_segment(0, 0, true).is_ok()
        && lcd.set_segment(14, 7, true).is_ok()
        && lcd.write_raw(5, &[0xFF, 0x81]).is_ok()
        && lcd.update().is_ok()
        && lcd.clear().is_ok();
    check_true!(ok, "write_segments", passed, failed);
    let (i2c, _) = lcd.release();

    let mut full = Bu9796Full::new(i2c, Delay, addr);
    full.init().expect("init");
    check_true!(full.read_register(2).expect("reg2") & 0x04 != 0, "reg2_display_on", passed, failed);
    check_true!(full.read_register(2).expect("reg2") & 0x30 == 0x20, "reg2_fixed_bits", passed, failed);

    full.set_contrast(17).expect("contrast");
    check_true!(full.read_register(1).expect("reg1") & 0x1F == 17, "reg1_evr", passed, failed);
    full.set_contrast(0).expect("contrast");
    check_true!(full.read_register(1).expect("reg1") & 0x1F == 0, "reg1_evr_zero", passed, failed);

    full.set_duty(false).expect("duty");
    let duty_quarter = full.read_register(1).expect("reg1") & 0x40 != 0;
    full.set_duty(true).expect("duty");
    check_true!(duty_quarter && full.read_register(1).expect("reg1") & 0x40 == 0, "reg1_duty", passed, failed);

    full.set_frame_rate(233).expect("rate");
    check_true!(full.read_register(1).expect("reg1") & 0x80 != 0, "reg1_frsel", passed, failed);
    full.set_frame_rate(50).expect("rate");
    check_true!(full.read_register(2).expect("reg2") >> 6 == 3 && full.read_register(1).expect("reg1") & 0x80 == 0,
                "reg2_frame_frequency", passed, failed);
    full.set_frame_rate(80).expect("rate");

    full.all_pixels(AllPixels::On).expect("apctl");
    check_true!(full.read_register(2).expect("reg2") & 0x03 == 0x02, "reg2_apon", passed, failed);
    full.all_pixels(AllPixels::Off).expect("apctl");
    check_true!(full.read_register(2).expect("reg2") & 0x03 == 0x01, "reg2_apoff", passed, failed);
    full.all_pixels(AllPixels::Normal).expect("apctl");
    check_true!(full.read_register(2).expect("reg2") & 0x03 == 0, "reg2_normal", passed, failed);

    full.set_inversion(true).expect("inversion");
    let line = full.read_register(2).expect("reg2") & 0x08;
    full.set_inversion(false).expect("inversion");
    check_true!(line != full.read_register(2).expect("reg2") & 0x08, "reg2_waveform_toggles", passed, failed);

    full.display_off().expect("off");
    check_true!(full.read_register(2).expect("reg2") & 0x04 == 0, "reg2_display_off", passed, failed);
    full.display_on().expect("on");

    full.set_segment(4, 3, true).expect("segment");
    check_true!(full.get_pixel(4, 3).unwrap_or(false) && !full.get_pixel(4, 2).unwrap_or(true), "get_pixel", passed, failed);

    full.software_reset().expect("reset");
    check_true!(full.read_register(2).expect("reg2") & 0x04 == 0, "software_reset_display_off", passed, failed);
    full.update().expect("update");
    full.display_on().expect("on");
    check_true!(full.read_register(2).expect("reg2") & 0x04 != 0, "display_on_after_reset", passed, failed);
    full.display_off().expect("off");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    if failed > 0 { std::process::exit(1); }
}
