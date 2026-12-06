use linux_embedded_hal::{Delay, I2cdev};
use periph::chips::memory::Eeram47xxxFull;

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

fn main() {
    let i2c_bus: u8 = std::env::var("I2C_BUS").ok().and_then(|v| v.parse().ok()).unwrap_or(1);
    let addr: u8 = std::env::var("I2C_ADDR")
        .ok()
        .and_then(|v| u8::from_str_radix(v.trim_start_matches("0x"), 16).ok())
        .unwrap_or(0x50);

    let dev = I2cdev::new(format!("/dev/i2c-{}", i2c_bus)).expect("open i2c bus");
    let mut chip = Eeram47xxxFull::new(dev, addr, 512);
    let mut delay = Delay;

    let mut passed = 0i32;
    let mut failed = 0i32;

    check_eq!("size", chip.size(), 512usize, passed, failed);

    chip.write_byte(0x0010, 0x5A).expect("write_byte");
    check_eq!("write_byte_read_byte_round_trip", chip.read_byte(0x0010).unwrap(), 0x5Au8, passed, failed);

    let data: Vec<u8> = (0..100).collect();
    chip.write(0x0100, &data).expect("write");
    let mut back = vec![0u8; 100];
    chip.read(0x0100, &mut back).expect("read");
    check_eq!("chunked_write_read_round_trip", back, data, passed, failed);

    chip.fill(0x0100, 100, 0xC3).expect("fill");
    chip.read(0x0100, &mut back).expect("read");
    check_eq!("fill", back, vec![0xC3u8; 100], passed, failed);

    chip.write(0x01FE, &[0x12, 0x34]).expect("write");
    let mut tail = [0u8; 2];
    chip.read(0x01FE, &mut tail).expect("read");
    check_eq!("last_bytes_round_trip", tail, [0x12u8, 0x34], passed, failed);

    let mut wrap = [0u8; 2];
    check_true!(chip.read(0x01FF, &mut wrap).is_err(), "wrap_rejected", passed, failed);

    chip.set_auto_store(true, &mut delay).expect("set_auto_store");
    check_true!(chip.auto_store_enabled().unwrap(), "auto_store_enabled", passed, failed);
    chip.write_byte(0x0020, 0x01).expect("write_byte");
    check_true!(chip.array_modified().unwrap(), "array_modified_after_write", passed, failed);
    chip.set_block_protect(0, &mut delay).expect("set_block_protect");
    check_eq!("block_protect_0", chip.block_protect().unwrap(), 0u8, passed, failed);
    chip.clear_event(&mut delay).expect("clear_event");
    check_true!(!chip.event().unwrap(), "event_cleared", passed, failed);

    // Store, scramble, Recall: the stored value must return.
    chip.write(0x0000, &[0xDE, 0xAD, 0xBE, 0xEF]).expect("write");
    chip.store(&mut delay).expect("store");
    check_true!(!chip.array_modified().unwrap(), "array_modified_cleared_by_store", passed, failed);
    chip.write(0x0000, &[0xFF; 4]).expect("write");
    chip.recall(&mut delay).expect("recall");
    let mut magic = [0u8; 4];
    chip.read(0x0000, &mut magic).expect("read");
    check_eq!("recall_restores_stored_data", magic, [0xDEu8, 0xAD, 0xBE, 0xEF], passed, failed);

    // Block protect: upper 1/64 (0x1F8-0x1FF) NACKs writes.
    chip.write_byte(0x01FF, 0x11).expect("write_byte");
    chip.set_block_protect(1, &mut delay).expect("set_block_protect");
    check_eq!("block_protect_1", chip.block_protect().unwrap(), 1u8, passed, failed);
    check_true!(chip.write_byte(0x01FF, 0x22).is_err(), "protected_write_nacked", passed, failed);
    check_eq!("protected_byte_unchanged", chip.read_byte(0x01FF).unwrap(), 0x11u8, passed, failed);
    chip.set_block_protect(0, &mut delay).expect("set_block_protect");

    println!("===DONE: {} passed, {} failed===", passed, failed);
    std::process::exit(if failed == 0 { 0 } else { 1 });
}
