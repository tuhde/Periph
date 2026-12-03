use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::temperature::{
    Mlx90614Error, Mlx90614Full, Mlx90614Minimal, MLX90614_FLAG_EEBUSY, MLX90614_FLAG_INIT,
};
use std::thread::sleep;
use std::time::Duration;

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

// Hardware test (bus at 100 kHz or less). Sleep is not exercised: no wake pin.
fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    const ADDR_DEFAULT: u8 = 0x5A;
    let addr: u8 = std::env::var("I2C_ADDR").ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(ADDR_DEFAULT);

    let mut passed = 0i32;
    let mut failed = 0i32;
    let mut delay = Delay;

    let i2c = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut minimal = Mlx90614Minimal::new(i2c, addr);
    sleep(Duration::from_millis(300));
    let t_obj = minimal.read_object_temperature().expect("object");
    check_true!(t_obj >= -70.0 && t_obj <= 380.0, "object_plausible", passed, failed);
    let mut full = Mlx90614Full::new(minimal.release(), addr);
    let t_amb = full.read_ambient_temperature().expect("ambient");
    check_true!(t_amb >= -40.0 && t_amb <= 125.0, "ambient_plausible", passed, failed);
    let ta = full.read_ram(0x06).expect("ram") as f32 * 0.02 - 273.15;
    check_true!((ta - t_amb).abs() < 1.0, "ram_matches_ambient", passed, failed);
    check_true!(full.read_raw_ir(1).is_ok(), "raw_ir_read", passed, failed);
    let flags = full.read_flags().expect("flags");
    check_true!(flags & MLX90614_FLAG_INIT != 0, "flags_init", passed, failed);
    check_true!(flags & MLX90614_FLAG_EEBUSY == 0, "flags_not_busy", passed, failed);
    check_true!(full.get_address().expect("address") == addr, "address_matches", passed, failed);
    check_true!(full.read_id().expect("id") != 0, "id_nonzero", passed, failed);
    let config = full.get_config().expect("config");
    check_true!(config == full.read_eeprom(0x05).expect("eeprom"), "config_matches_eeprom", passed, failed);
    check_true!((config >> 8) & 7 >= 4, "fir_code_valid", passed, failed);
    if config & 0x40 != 0 {
        let t2 = full.read_object2_temperature().expect("object2");
        check_true!(t2 >= -70.0 && t2 <= 380.0, "object2_plausible", passed, failed);
    } else {
        check_true!(matches!(full.read_object2_temperature(), Err(Mlx90614Error::SingleZone)), "object2_single_zone", passed, failed);
    }
    let (lo, hi) = full.get_range().expect("range");
    check_true!(lo <= hi, "range_ordered", passed, failed);

    let eps = full.get_emissivity().expect("emissivity");
    check_true!(eps >= 0.1 && eps <= 1.0, "emissivity_range", passed, failed);
    let word = full.read_eeprom(0x04).expect("eeprom");
    full.write_eeprom(&mut delay, 0x04, word).expect("write_eeprom");
    check_true!(full.read_eeprom(0x04).expect("eeprom") == word, "emissivity_roundtrip", passed, failed);

    check_true!(matches!(full.write_eeprom(&mut delay, 0x0F, 0), Err(Mlx90614Error::Protected)), "write_eeprom_protected", passed, failed);
    check_true!(matches!(full.write_eeprom(&mut delay, 0x1C, 0), Err(Mlx90614Error::Protected)), "write_eeprom_id", passed, failed);
    check_true!(matches!(full.read_raw_ir(3), Err(Mlx90614Error::InvalidArgument)), "raw_ir_channel", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
}
