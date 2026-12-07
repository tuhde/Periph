//! ESP32-S3 smoke test for the HUB75 connection; no panel needed.
#![no_std]
#![no_main]

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::dma::DmaDescriptor;
use esp_hal::gpio::Pin;
use esp_hal::time::Instant;
use esp_println::println;
use periph::connection::hub75::esp32s3::{Esp32S3Engine, Pins};
use periph::connection::hub75::{Error, Hub75Connection, PanelConfig, TABLE_WORDS};

esp_app_desc!();

// One 64x32 panel, 8 bit planes: 2 x 16 x 8 x 64 words and, with the default
// timing, 2 x 1040 descriptors.
const PLANE_WORDS: usize = 2 * 16 * 8 * 64;
const DESCRIPTORS: usize = 2 * 1100;
const FRAME_BYTES: usize = 64 * 32 * 3;

static mut PLANES: [u16; PLANE_WORDS] = [0; PLANE_WORDS];
static mut RING: [DmaDescriptor; DESCRIPTORS] = [DmaDescriptor::EMPTY; DESCRIPTORS];
static mut TABLES: [u16; TABLE_WORDS] = [0; TABLE_WORDS];
static mut FRAME: [u8; FRAME_BYTES] = [0; FRAME_BYTES];

#[esp_hal::main]
fn main() -> ! {
    let p = esp_hal::init(esp_hal::Config::default());
    let mut passed = 0u32;
    let mut failed = 0u32;
    let mut check = |ok: bool, label: &str| {
        if ok {
            println!("PASS {}", label);
            passed += 1;
        } else {
            println!("FAIL {}", label);
            failed += 1;
        }
    };

    let pins = Pins {
        data: [
            p.GPIO4.degrade(),
            p.GPIO5.degrade(),
            p.GPIO6.degrade(),
            p.GPIO7.degrade(),
            p.GPIO15.degrade(),
            p.GPIO16.degrade(),
        ],
        address: [
            Some(p.GPIO18.degrade()),
            Some(p.GPIO8.degrade()),
            Some(p.GPIO3.degrade()),
            Some(p.GPIO42.degrade()),
            None,
        ],
        clk: p.GPIO41.degrade(),
        lat: p.GPIO40.degrade(),
        oe: p.GPIO2.degrade(),
    };
    // SAFETY: each static is borrowed exactly once.
    let (planes, ring, tables, frame) = unsafe {
        (
            &mut *core::ptr::addr_of_mut!(PLANES),
            &mut *core::ptr::addr_of_mut!(RING),
            &mut *core::ptr::addr_of_mut!(TABLES),
            &mut *core::ptr::addr_of_mut!(FRAME),
        )
    };
    let engine = Esp32S3Engine::new(p.LCD_CAM, p.DMA_CH0, pins, planes, ring);
    let mut connection = Hub75Connection::new(engine, 10_000_000, tables);

    check(connection.start(&PanelConfig::default()).is_ok(), "start");
    for (i, byte) in frame.iter_mut().enumerate() {
        *byte = i as u8;
    }
    check(connection.write_frame(frame).is_ok(), "write_frame");
    check(connection.wait_frame().is_ok(), "wait_frame");

    // Swapping right after a swap takes one whole refresh.
    let _ = connection.clear();
    let _ = connection.wait_frame();
    let begin = Instant::now();
    for _ in 0..20 {
        let _ = connection.clear();
        let _ = connection.wait_frame();
    }
    let measured = 20e6 / begin.elapsed().as_micros() as f32;
    let expected = connection.refresh_hz();
    println!("refresh: measured {} Hz, computed {} Hz", measured, expected);
    check(
        measured > 0.9 * expected && measured < 1.1 * expected,
        "refresh rate within 10 percent",
    );

    check(
        connection.write_frame(&frame[1..]) == Err(Error::BadFrameSize),
        "wrong size rejected",
    );
    check(connection.set_brightness(32).is_ok(), "set_brightness");
    connection.disable();
    connection.enable();
    check(connection.write_frame(frame).is_ok(), "disable and enable");
    check(connection.read(&mut [0]) == Err(Error::Unsupported), "read unsupported");
    connection.close();
    check(
        connection.write_frame(frame) == Err(Error::WrongState),
        "closed rejects write",
    );

    println!("===DONE: {} passed, {} failed===", passed, failed);
    loop {}
}
