#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_hal::main;
use esp_println::println;
use periph::chips::temperature::{Lm75bFull, Lm75bMinimal};

esp_app_desc!();

macro_rules! check_true {
    ($cond:expr, $label:expr, $passed:expr, $failed:expr) => {
        if $cond { println!("PASS {}", $label); $passed += 1; }
        else      { println!("FAIL {}", $label); $failed += 1; }
    };
}

const ADDR: u8 = 0x48;

#[main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());
    let delay = Delay::new();

    let mut passed = 0i32;
    let mut failed = 0i32;

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .expect("i2c config")
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);
    let mut minimal = Lm75bMinimal::new(i2c, ADDR);
    let t0 = minimal.read_temperature().expect("read_temperature");
    check_true!(t0 >= -40.0 && t0 <= 125.0, "minimal_temperature_plausible", passed, failed);
    let mut full = Lm75bFull::new(minimal.release(), ADDR).expect("init");
    full.write_config(0x00).expect("write_config");
    delay.delay_millis(150);
    let t = full.read_temperature().expect("read_temperature");
    check_true!(t >= -40.0 && t <= 125.0, "temperature_plausible", passed, failed);
    let raw_t = full.read_raw().expect("read_raw") as f32 * 0.125;
    check_true!((raw_t - t).abs() < 1.0, "raw_matches_temperature", passed, failed);
    check_true!(full.read_config().expect("read_config") == 0x00, "default_config", passed, failed);
    check_true!(full.get_tos().expect("get_tos") == 80.0 && full.get_thyst().expect("get_thyst") == 75.0, "default_limits", passed, failed);

    full.set_tos(40.5).expect("set_tos");
    check_true!(full.get_tos().expect("get_tos") == 40.5, "tos_roundtrip", passed, failed);
    full.set_thyst(-10.5).expect("set_thyst");
    check_true!(full.get_thyst().expect("get_thyst") == -10.5, "thyst_roundtrip", passed, failed);
    full.set_tos(80.0).expect("set_tos");
    full.set_thyst(75.0).expect("set_thyst");

    full.set_fault_queue(4).ok().expect("set_fault_queue");
    check_true!((full.read_config().expect("read_config") >> 3) & 3 == 2, "fault_queue", passed, failed);
    full.set_fault_queue(1).ok().expect("set_fault_queue");
    full.set_os_polarity(true).expect("set_os_polarity");
    check_true!(full.read_config().expect("read_config") & 0x04 != 0, "os_polarity", passed, failed);
    full.set_os_polarity(false).expect("set_os_polarity");
    full.set_os_mode(true).expect("set_os_mode");
    check_true!(full.read_config().expect("read_config") & 0x02 != 0, "os_mode", passed, failed);
    full.set_os_mode(false).expect("set_os_mode");
    check_true!(full.read_config().expect("read_config") == 0x00, "config_restored", passed, failed);

    full.shutdown().expect("shutdown");
    check_true!(full.is_shutdown().expect("is_shutdown"), "shutdown", passed, failed);
    full.wake().expect("wake");
    check_true!(!full.is_shutdown().expect("is_shutdown"), "wake", passed, failed);
    delay.delay_millis(150);

    // Tos below ambient makes the OS model active; restoring the defaults clears it.
    full.set_thyst(t - 21.0).expect("set_thyst");
    full.set_tos(t - 20.0).expect("set_tos");
    check_true!(full.poll_interrupt().expect("poll_interrupt"), "poll_interrupt_active", passed, failed);
    full.set_tos(80.0).expect("set_tos");
    full.set_thyst(75.0).expect("set_thyst");
    check_true!(!full.poll_interrupt().expect("poll_interrupt"), "poll_interrupt_clear", passed, failed);

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {
        delay.delay_millis(1000);
    }
}
