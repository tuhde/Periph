//! One 64x32 panel on an ESP32-S3.
#![no_std]
#![no_main]

use core::ptr::addr_of_mut;

use esp_backtrace as _;
use esp_bootloader_esp_idf::esp_app_desc;
use esp_hal::delay::Delay;
use esp_hal::dma::DmaDescriptor;
use esp_hal::gpio::Pin;
use esp_println::println;
use periph::chips::led::hub75_panel::{frame_len, Hub75PanelMinimal};
use periph::connection::hub75::esp32s3::{Esp32S3Engine, Pins};
use periph::connection::hub75::{Hub75Connection, TABLE_WORDS};

esp_app_desc!();

// One 64x32 panel, 8 bit planes: 2 x 16 x 8 x 64 words and, with the default
// timing, 2 x 1040 descriptors. Larger arrangements need larger buffers.
const PLANE_WORDS: usize = 2 * 16 * 8 * 64;
const DESCRIPTORS: usize = 2 * 1100;
const FRAME_BYTES: usize = frame_len(64, 32, 1, 1);

static mut PLANES: [u16; PLANE_WORDS] = [0; PLANE_WORDS];
static mut RING: [DmaDescriptor; DESCRIPTORS] = [DmaDescriptor::EMPTY; DESCRIPTORS];
static mut TABLES: [u16; TABLE_WORDS] = [0; TABLE_WORDS];
static mut FRAME: [u8; FRAME_BYTES] = [0; FRAME_BYTES];

/// HUB75 connection on GPIO4-7/15/16 (R1..B2), 18/8/3/42/17 (A..E), 41 (CLK),
/// 40 (LAT) and 2 (OE). A macro, so that the peripherals can be borrowed again
/// after the previous connection has been dropped.
macro_rules! connection {
    ($p:ident) => {{
        let pins = Pins {
            data: [
                $p.GPIO4.reborrow().degrade(),
                $p.GPIO5.reborrow().degrade(),
                $p.GPIO6.reborrow().degrade(),
                $p.GPIO7.reborrow().degrade(),
                $p.GPIO15.reborrow().degrade(),
                $p.GPIO16.reborrow().degrade(),
            ],
            address: [
                Some($p.GPIO18.reborrow().degrade()),
                Some($p.GPIO8.reborrow().degrade()),
                Some($p.GPIO3.reborrow().degrade()),
                Some($p.GPIO42.reborrow().degrade()),
                Some($p.GPIO17.reborrow().degrade()),
            ],
            clk: $p.GPIO41.reborrow().degrade(),
            lat: $p.GPIO40.reborrow().degrade(),
            oe: $p.GPIO2.reborrow().degrade(),
        };
        // SAFETY: only one connection and panel exist at a time.
        let (planes, ring, tables) = unsafe {
            (
                &mut *addr_of_mut!(PLANES),
                &mut *addr_of_mut!(RING),
                &mut *addr_of_mut!(TABLES),
            )
        };
        let engine = Esp32S3Engine::new(
            $p.LCD_CAM.reborrow(),
            $p.DMA_CH0.reborrow(),
            pins,
            planes,
            ring,
        );
        Hub75Connection::new(engine, 10_000_000, tables)
    }};
}

/// The frame buffer; call only when no panel is using it.
macro_rules! frame {
    () => {
        // SAFETY: only one panel exists at a time.
        unsafe { &mut *addr_of_mut!(FRAME) }
    };
}

#[esp_hal::main]
fn main() -> ! {
    let mut p = esp_hal::init(esp_hal::Config::default());
    let delay = Delay::new();
    let connection = connection!(p);                                    // Create HUB75 connection, (engine, clock_hz Hz, tables)
    let mut panel = Hub75PanelMinimal::new(connection, frame!(), 64, 32) // Create panel driver, (connection, buffer, width px, height px)
        .expect("panel setup");
    println!("panel running");
    loop {
        let _ = panel.fill(255, 0, 0);                                  // Fill the panel red, (r, g, b) → Result<()>
        delay.delay_millis(1000);
        let _ = panel.fill(0, 255, 0);                                  // Fill the panel green, (r, g, b) → Result<()>
        delay.delay_millis(1000);
        let _ = panel.fill(0, 0, 255);                                  // Fill the panel blue, (r, g, b) → Result<()>
        delay.delay_millis(1000);
        let _ = panel.off();                                            // Show black, () → Result<()>
        delay.delay_millis(1000);
    }
}
