#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::i2c::master::{Config, I2c};
use esp_println::println;
use periph::chips::memory::Eeram47xxxFull;

esp_app_desc!();

const TEST_ADDR: u8 = 0x50;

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

macro_rules! check_eq {
    ($label:expr, $got:expr, $expected:expr, $passed:expr, $failed:expr) => {
        if $got == $expected {
            println!("PASS {}", $label);
            $passed += 1;
        } else {
            println!("FAIL {}: got {:?}, expected {:?}", $label, $got, $expected);
            $failed += 1;
        }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let peripherals = esp_hal::init(esp_hal::Config::default());

    let i2c = I2c::new(peripherals.I2C0, Config::default())
        .unwrap()
        .with_sda(peripherals.GPIO1)
        .with_scl(peripherals.GPIO2);

    let mut delay = Delay::new();
    let mut passed = 0i32;
    let mut failed = 0i32;

    let mut chip = Eeram47xxxFull::new(i2c, TEST_ADDR, 512);

    check_eq!("size", chip.size(), 512usize, passed, failed);

    let _ = chip.write_byte(0x0010, 0x5A);
    check_eq!("write_byte_read_byte_round_trip", chip.read_byte(0x0010).unwrap_or(0xFF), 0x5Au8, passed, failed);

    let mut data = [0u8; 100];
    for (i, d) in data.iter_mut().enumerate() {
        *d = i as u8;
    }
    let _ = chip.write(0x0100, &data);
    let mut back = [0u8; 100];
    let _ = chip.read(0x0100, &mut back);
    check_eq!("chunked_write_read_round_trip", back, data, passed, failed);

    let _ = chip.fill(0x0100, 100, 0xC3);
    let _ = chip.read(0x0100, &mut back);
    check_eq!("fill", back, [0xC3u8; 100], passed, failed);

    let _ = chip.write(0x01FE, &[0x12, 0x34]);
    let mut tail = [0u8; 2];
    let _ = chip.read(0x01FE, &mut tail);
    check_eq!("last_bytes_round_trip", tail, [0x12u8, 0x34], passed, failed);

    let mut wrap = [0u8; 2];
    check_true!(chip.read(0x01FF, &mut wrap).is_err(), "wrap_rejected", passed, failed);

    let _ = chip.set_auto_store(true, &mut delay);
    check_true!(chip.auto_store_enabled().unwrap_or(false), "auto_store_enabled", passed, failed);
    let _ = chip.write_byte(0x0020, 0x01);
    check_true!(chip.array_modified().unwrap_or(true), "array_modified_after_write", passed, failed);
    let _ = chip.set_block_protect(0, &mut delay);
    check_eq!("block_protect_0", chip.block_protect().unwrap_or(0xFF), 0u8, passed, failed);
    let _ = chip.clear_event(&mut delay);
    check_true!(!chip.event().unwrap_or(true), "event_cleared", passed, failed);

    // Store, scramble, Recall: the stored value must return.
    let _ = chip.write(0x0000, &[0xDE, 0xAD, 0xBE, 0xEF]);
    let _ = chip.store(&mut delay);
    check_true!(!chip.array_modified().unwrap_or(true), "array_modified_cleared_by_store", passed, failed);
    let _ = chip.write(0x0000, &[0xFF; 4]);
    let _ = chip.recall(&mut delay);
    let mut magic = [0u8; 4];
    let _ = chip.read(0x0000, &mut magic);
    check_eq!("recall_restores_stored_data", magic, [0xDEu8, 0xAD, 0xBE, 0xEF], passed, failed);

    // Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes.
    let _ = chip.write_byte(0x01FF, 0x11);
    let _ = chip.set_block_protect(1, &mut delay);
    check_eq!("block_protect_1", chip.block_protect().unwrap_or(0xFF), 1u8, passed, failed);
    check_true!(chip.write_byte(0x01FF, 0x22).is_err(), "protected_write_nacked", passed, failed);
    check_eq!("protected_byte_unchanged", chip.read_byte(0x01FF).unwrap_or(0xFF), 0x11u8, passed, failed);
    let _ = chip.set_block_protect(0, &mut delay);

    println!("===DONE: {} passed, {} failed===", passed, failed);

    loop {}
}
