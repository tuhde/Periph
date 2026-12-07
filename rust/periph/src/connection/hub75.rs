//! HUB75 / HUB75E RGB LED matrix connection (write-only, refreshed in the background).
//!
//! See `specs/transport_hub75.md`. Configuration, timing and colour conversion
//! are available on every target; the hardware engine is in [`esp32s3`] and
//! needs the `esp32s3` feature. [`mock::MockEngine`] runs on any target.
//!
//! Nothing is allocated: the caller provides the table, plane and descriptor
//! memory, and [`Error::OutOfMemory`] reports a buffer that is too small.
//!
//! ```rust,ignore
//! let mut connection = Hub75Connection::new(engine, 10_000_000, tables);
//! connection.start(&PanelConfig::default())?;      // one 64x32 panel
//! connection.write_frame(&frame)?;                 // 64 x 32 x 3 bytes
//! ```

use core::convert::Infallible;

use embedded_hal::digital::OutputPin;

/// Longest chain that can use `panel_correction`.
pub const MAX_CORRECTED_CHAIN: usize = 32;
/// Table words needed for each distinct correction.
pub const TABLE_WORDS: usize = 3 * 256;

const MAX_CLOCK_HZ: u32 = 25_000_000;
const MAX_COLUMNS: u32 = 8192;
const BAYER: [u16; 16] = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5];
const LAT: u16 = 1 << 6;
const OE: u16 = 1 << 7;

/// Errors of the HUB75 connection.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Error {
    /// A panel configuration value is out of range.
    InvalidConfig,
    /// A needed pin is missing or the platform layout is violated.
    InvalidPins,
    /// `min_refresh_hz` cannot be met even with the shortest on-time.
    RefreshTooSlow,
    /// A buffer given by the caller is too small.
    OutOfMemory,
    /// `write_frame` got the wrong number of bytes.
    BadFrameSize,
    /// HUB75 is write-only.
    Unsupported,
    /// Not started, already started or closed.
    WrongState,
    /// The peripheral or DMA channel could not be set up.
    Peripheral,
}

/// Spatial dithering mode.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Dither {
    /// Round to the nearest level.
    #[default]
    None,
    /// 4x4 Bayer ordered dithering.
    Ordered,
}

/// How a refresh engine generates the OE signal.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum OeMode {
    /// OE timing independent of the shift (RP2040 / RP2350 PIO).
    Separate,
    /// OE is part of the pixel stream (ESP32 / ESP32-S3).
    Stream,
}

/// Correction override of one panel; `None` fields use the connection-wide values.
#[derive(Clone, Copy, Debug, Default)]
pub struct Correction {
    /// Gamma per colour (R, G, B), > 0.
    pub gamma: Option<[f32; 3]>,
    /// Linear scale per colour (R, G, B), 0-1.
    pub gain: Option<[f32; 3]>,
}

/// Everything known about the panels, passed to [`Hub75Connection::start`].
#[derive(Clone, Copy, Debug)]
pub struct PanelConfig<'c> {
    /// Pixels per panel, horizontal.
    pub width: u16,
    /// Pixels per panel, vertical: 16, 32 or 64.
    pub height: u16,
    /// Panels in the electrical daisy chain.
    pub chain: u16,
    /// Row addresses; `None` means `height / 2`.
    pub scan: Option<u8>,
    /// Driver-IC words as (register word, latch clocks).
    pub driver_init: &'c [(u16, u16)],
    /// Panel samples on the falling CLK edge.
    pub invert_clk: bool,
    /// Minimum OE high time between slots, ns.
    pub blanking_ns: u32,
    /// Fastest shift clock the panel accepts, Hz.
    pub max_clock_hz: u32,
    /// Bit planes per channel, 1-10.
    pub bit_depth: u8,
    /// Gamma per colour, > 0.
    pub gamma: [f32; 3],
    /// Linear scale per colour, 0-1.
    pub gain: [f32; 3],
    /// One entry per chain position, position 0 wired to the controller.
    pub panel_correction: Option<&'c [Correction]>,
    /// Dithering mode.
    pub dither: Dither,
    /// Initial global brightness.
    pub brightness: u8,
    /// Required refresh rate, >= 1 Hz.
    pub min_refresh_hz: u16,
}

impl Default for PanelConfig<'_> {
    fn default() -> Self {
        Self {
            width: 64,
            height: 32,
            chain: 1,
            scan: None,
            driver_init: &[],
            invert_clk: false,
            blanking_ns: 400,
            max_clock_hz: MAX_CLOCK_HZ,
            bit_depth: 8,
            gamma: [2.2; 3],
            gain: [1.0; 3],
            panel_correction: None,
            dither: Dither::None,
            brightness: 255,
            min_refresh_hz: 100,
        }
    }
}

/// Binary code modulation timing in shift clock periods.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Timing {
    /// On-time of the least significant plane.
    pub base: u32,
    /// Stream engines: highest plane sent only once.
    pub k: u8,
    /// Blanking in clock periods.
    pub blanking: u32,
    /// Duration of one refresh.
    pub frame_period: u64,
}

fn stream_period(columns: u32, scan: u32, depth: u8, base: u32, window: u32) -> (u64, u8) {
    let mut k = 0u8;
    while k + 1 < depth && (base as u64) << (k + 1) <= window as u64 {
        k += 1;
    }
    let mut transmissions = k as u64 + 1;
    for p in k + 1..depth {
        transmissions += 1 << (p - k);
    }
    (scan as u64 * columns as u64 * transmissions, k)
}

fn separate_period(columns: u32, scan: u32, depth: u8, base: u32, blanking: u32) -> u64 {
    let sum: u64 = (0..depth)
        .map(|p| (((base as u64) << p) + blanking as u64).max(columns as u64))
        .sum();
    sum * scan as u64
}

/// Compute the timing with the largest base that still meets the refresh rate.
///
/// Returns `None` if the refresh rate cannot be met.
pub fn timing(
    mode: OeMode,
    columns: u32,
    scan: u32,
    bit_depth: u8,
    clock_hz: u32,
    min_refresh_hz: u32,
    blanking_ns: u32,
) -> Option<Timing> {
    if columns == 0 || scan == 0 || bit_depth == 0 || clock_hz == 0 || min_refresh_hz == 0 {
        return None;
    }
    let mut blanking = (blanking_ns as u64 * clock_hz as u64 + 999_999_999) / 1_000_000_000;
    if mode == OeMode::Stream {
        // One blank word for the address change and one for LAT.
        blanking = blanking.max(2);
    }
    let blanking = u32::try_from(blanking).ok()?;
    let limit = (clock_hz / min_refresh_hz) as u64;
    let window = columns.saturating_sub(blanking);
    let period = |base: u32| match mode {
        OeMode::Stream => stream_period(columns, scan, bit_depth, base, window).0,
        OeMode::Separate => separate_period(columns, scan, bit_depth, base, blanking),
    };
    let (mut low, mut high) = match mode {
        OeMode::Stream => (1u64, window as u64),
        OeMode::Separate => (1u64, limit),
    };
    let mut best = 0u32;
    while low <= high {
        let base = ((low + high) / 2) as u32;
        if period(base) <= limit {
            best = base;
            low = base as u64 + 1;
        } else {
            high = base as u64 - 1;
        }
    }
    if best == 0 {
        return None;
    }
    let k = match mode {
        OeMode::Stream => stream_period(columns, scan, bit_depth, best, window).1,
        OeMode::Separate => 0,
    };
    Some(Timing { base: best, k, blanking, frame_period: period(best) })
}

/// On-time of a window of `window` clock periods at the given brightness.
pub fn on_time(window: u32, brightness: u8) -> u32 {
    ((window as u64 * brightness as u64 * 2 + 255) / 510) as u32
}

/// Correction table entry in 1/32 level steps for an input value.
pub fn table_value(bit_depth: u8, gain: f32, gamma: f32, value: u8) -> u16 {
    let full = 32.0 * ((1u32 << bit_depth) - 1) as f64;
    libm::floor(full * gain as f64 * libm::pow(value as f64 / 255.0, gamma as f64) + 0.5) as u16
}

/// Level 0 ... 2^D-1 for a table entry at frame coordinates (x, y).
pub fn quantise(entry: u16, dither: Dither, x: u32, y: u32) -> u16 {
    let offset = match dither {
        Dither::None => 16,
        Dither::Ordered => 2 * BAYER[((y & 3) * 4 + (x & 3)) as usize] + 1,
    };
    ((entry as u32 + offset as u32) >> 5) as u16
}

/// A plane word: one byte per column, or the 16-bit word of a stream engine.
pub trait Word: Copy {
    /// Replace the six data bits and keep the others.
    fn set_data(&mut self, bits: u8);
}

impl Word for u8 {
    fn set_data(&mut self, bits: u8) {
        *self = (*self & !0x3F) | bits;
    }
}

impl Word for u16 {
    fn set_data(&mut self, bits: u8) {
        *self = (*self & !0x3F) | bits as u16;
    }
}

/// Geometry and colour data of a started connection, given to the engine.
pub struct Geometry<'t> {
    /// Columns shifted per row address (L).
    pub columns: u32,
    /// Row addresses (S).
    pub scan: u8,
    /// Bit planes (D).
    pub bit_depth: u8,
    /// Panel samples on the falling CLK edge.
    pub invert_clk: bool,
    chain: u16,
    panel_columns: u32,
    dither: Dither,
    tables: &'t [u16],
    panel_set: &'t [u8; MAX_CORRECTED_CHAIN],
    corrected: bool,
}

impl Geometry<'_> {
    /// Number of address lines in use.
    pub fn address_bits(&self) -> u8 {
        self.scan.trailing_zeros() as u8
    }

    /// Words of one plane buffer.
    pub fn plane_words(&self) -> usize {
        self.columns as usize * self.scan as usize * self.bit_depth as usize
    }

    /// Convert RGB data (`None`: black) into bit planes.
    ///
    /// Writes bits 0-5 of word `((row * D) + plane) * L + (column ^ swap_mask)`.
    pub fn pack<W: Word>(&self, planes: &mut [W], rgb: Option<&[u8]>, swap_mask: u32) {
        let (columns, scan, depth) =
            (self.columns as usize, self.scan as usize, self.bit_depth as usize);
        for row in 0..scan {
            for x in 0..columns {
                let mut level = [0u16; 6];
                if let Some(rgb) = rgb {
                    // The first column shifted travels to the far end of the chain.
                    let panel = self.chain as usize - 1 - x / self.panel_columns as usize;
                    let set = if self.corrected { self.panel_set[panel] as usize } else { 0 };
                    let table = &self.tables[set * TABLE_WORDS..(set + 1) * TABLE_WORDS];
                    for half in 0..2 {
                        let y = row + half * scan;
                        let pixel = (y * columns + x) * 3;
                        for colour in 0..3 {
                            let entry = table[colour * 256 + rgb[pixel + colour] as usize];
                            level[half * 3 + colour] =
                                quantise(entry, self.dither, x as u32, y as u32);
                        }
                    }
                }
                let mut index = row * depth * columns + (x ^ swap_mask as usize);
                for p in 0..depth {
                    let mut bits = 0u8;
                    for (line, value) in level.iter().enumerate() {
                        bits |= (((value >> p) & 1) as u8) << line;
                    }
                    planes[index].set_data(bits);
                    index += columns;
                }
            }
        }
    }
}

/// Write the LAT, OE and row address bits of a 16-bit stream buffer.
///
/// Word layout: bits 0-5 data (preserved), 6 LAT, 7 OE, 8-12 A-E. The buffer
/// holds one transmission of `columns` words per (row, plane), in that order.
pub fn stream_control(
    buffer: &mut [u16],
    columns: u32,
    scan: u32,
    bit_depth: u8,
    timing: &Timing,
    brightness: u8,
    swap_mask: u32,
) {
    let lead = timing.blanking / 2;
    for row in 0..scan {
        for p in 0..bit_depth {
            // A transmission shows the data latched at the end of the previous one.
            let shown_row = if p == 0 { (row + scan - 1) % scan } else { row };
            let previous = if p == 0 { bit_depth - 1 } else { p - 1 };
            let on = on_time(timing.base << previous.min(timing.k), brightness);
            let start = (row as usize * bit_depth as usize + p as usize) * columns as usize;
            for x in 0..columns {
                let mut control = (shown_row << 8) as u16;
                if x < lead || x >= lead + on {
                    control |= OE;
                }
                if x == columns - 1 {
                    control |= LAT;
                }
                let word = &mut buffer[start + (x ^ swap_mask) as usize];
                *word = (*word & 0x3F) | control;
            }
        }
    }
}

/// A line driven directly during driver-IC initialisation.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Line {
    /// Data line 0-5: R1 G1 B1 R2 G2 B2.
    Data(u8),
    /// Shift clock.
    Clk,
    /// Latch.
    Lat,
    /// Output enable, active low.
    Oe,
}

/// A refresh engine: the platform part of the connection.
pub trait Engine {
    /// OE generation of the engine.
    const OE_MODE: OeMode;
    /// Closest shift clock not above `requested` that the engine can produce.
    fn clock(&mut self, requested: u32) -> u32 {
        requested
    }
    /// True if all pins needed for `address_bits` address lines are usable.
    fn check_pins(&self, address_bits: u8) -> bool;
    /// Drive a line directly, before the engine starts.
    fn gpio_write(&mut self, line: Line, high: bool);
    /// Pause of at least 20 ns between two bit-banged edges.
    fn gpio_delay(&mut self) {}
    /// Claim peripherals and start refreshing black.
    fn start(&mut self, geometry: &Geometry<'_>, timing: &Timing, brightness: u8)
        -> Result<(), Error>;
    /// Stop, drive OE high and the other lines low.
    fn stop(&mut self);
    /// Block until no buffer swap is pending.
    fn wait_swap(&mut self);
    /// Convert into the back buffer and request a swap at the next frame boundary.
    fn submit(&mut self, geometry: &Geometry<'_>, rgb: Option<&[u8]>);
    /// Apply a brightness from the next frame boundary on; 0 keeps the panel dark.
    fn set_brightness(&mut self, level: u8);
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum State {
    New,
    Running,
    Closed,
}

#[derive(Clone, Copy)]
struct Shape {
    columns: u32,
    scan: u8,
    bit_depth: u8,
    chain: u16,
    panel_columns: u32,
    dither: Dither,
    invert_clk: bool,
    corrected: bool,
}

/// Connection to a chain of HUB75 / HUB75E panels.
///
/// The user constructs it with the engine (wiring) and table memory; the panel
/// driver then calls [`start`](Self::start) with the panel configuration.
pub struct Hub75Connection<'a, E: Engine> {
    engine: E,
    clock_hz: u32,
    tables: &'a mut [u16],
    panel_set: [u8; MAX_CORRECTED_CHAIN],
    en_pin: Option<(&'a mut dyn OutputPin<Error = Infallible>, bool)>,
    shape: Shape,
    timing: Timing,
    effective_clock: u32,
    brightness: u8,
    enabled: bool,
    state: State,
}

fn valid_gamma(v: &[f32; 3]) -> bool {
    v.iter().all(|g| *g > 0.0 && *g < 1e6)
}

fn valid_gain(v: &[f32; 3]) -> bool {
    v.iter().all(|g| (0.0..=1.0).contains(g))
}

impl<'a, E: Engine> Hub75Connection<'a, E> {
    /// Store the wiring; no peripheral is started.
    ///
    /// `tables` needs [`TABLE_WORDS`] words for each distinct correction.
    pub fn new(engine: E, clock_hz: u32, tables: &'a mut [u16]) -> Self {
        Self {
            engine,
            clock_hz,
            tables,
            panel_set: [0; MAX_CORRECTED_CHAIN],
            en_pin: None,
            shape: Shape {
                columns: 0,
                scan: 0,
                bit_depth: 0,
                chain: 0,
                panel_columns: 0,
                dither: Dither::None,
                invert_clk: false,
                corrected: false,
            },
            timing: Timing::default(),
            effective_clock: 0,
            brightness: 255,
            enabled: true,
            state: State::New,
        }
    }

    /// Add an enable pin for the level shifter or panel supply.
    pub fn with_en_pin(
        mut self,
        pin: &'a mut dyn OutputPin<Error = Infallible>,
        active_high: bool,
    ) -> Self {
        self.en_pin = Some((pin, active_high));
        self
    }

    fn geometry<'s>(
        shape: &Shape,
        tables: &'s [u16],
        panel_set: &'s [u8; MAX_CORRECTED_CHAIN],
    ) -> Geometry<'s> {
        Geometry {
            columns: shape.columns,
            scan: shape.scan,
            bit_depth: shape.bit_depth,
            invert_clk: shape.invert_clk,
            chain: shape.chain,
            panel_columns: shape.panel_columns,
            dither: shape.dither,
            tables,
            panel_set,
            corrected: shape.corrected,
        }
    }

    fn configure(&mut self, config: &PanelConfig<'_>) -> Result<(), Error> {
        let invalid = Err(Error::InvalidConfig);
        if config.width == 0 || config.chain == 0 || !matches!(config.height, 16 | 32 | 64) {
            return invalid;
        }
        let scan = config.scan.map_or(config.height / 2, u16::from);
        if !matches!(scan, 2 | 4 | 8 | 16 | 32) || (config.height / 2) % scan != 0 {
            return invalid;
        }
        let fold = (config.height / (2 * scan)) as u32;
        let columns = config.width as u64 * config.chain as u64 * fold as u64;
        if columns > MAX_COLUMNS as u64
            || self.clock_hz == 0
            || self.clock_hz > MAX_CLOCK_HZ
            || config.max_clock_hz == 0
            || !(1..=10).contains(&config.bit_depth)
            || !valid_gamma(&config.gamma)
            || !valid_gain(&config.gain)
            || config.min_refresh_hz == 0
        {
            return invalid;
        }
        if let Some(list) = config.panel_correction {
            if list.len() != config.chain as usize
                || list.len() > MAX_CORRECTED_CHAIN
                || list.iter().any(|c| {
                    c.gamma.is_some_and(|g| !valid_gamma(&g))
                        || c.gain.is_some_and(|g| !valid_gain(&g))
                })
            {
                return invalid;
            }
        }
        if !config.driver_init.is_empty()
            && (columns % 16 != 0
                || config.driver_init.iter().any(|&(_, l)| l == 0 || l as u64 > columns))
        {
            return invalid;
        }
        self.shape = Shape {
            columns: columns as u32,
            scan: scan as u8,
            bit_depth: config.bit_depth,
            chain: config.chain,
            panel_columns: config.width as u32 * fold,
            dither: config.dither,
            invert_clk: config.invert_clk,
            corrected: config.panel_correction.is_some(),
        };
        self.brightness = config.brightness;
        Ok(())
    }

    /// One table set per distinct correction.
    fn build_tables(&mut self, config: &PanelConfig<'_>) -> Result<(), Error> {
        let resolve = |panel: usize| {
            let c = config.panel_correction.map(|list| list[panel]).unwrap_or_default();
            (c.gamma.unwrap_or(config.gamma), c.gain.unwrap_or(config.gain))
        };
        let panels = config.panel_correction.map_or(1, |list| list.len());
        let mut sets = 0usize;
        for panel in 0..panels {
            let wanted = resolve(panel);
            if let Some(earlier) = (0..panel).find(|&o| resolve(o) == wanted) {
                self.panel_set[panel] = self.panel_set[earlier];
                continue;
            }
            let table = self
                .tables
                .get_mut(sets * TABLE_WORDS..(sets + 1) * TABLE_WORDS)
                .ok_or(Error::OutOfMemory)?;
            for (colour, part) in table.chunks_mut(256).enumerate() {
                for (value, entry) in part.iter_mut().enumerate() {
                    *entry = table_value(
                        config.bit_depth,
                        wanted.1[colour],
                        wanted.0[colour],
                        value as u8,
                    );
                }
            }
            self.panel_set[panel] = sets as u8;
            sets += 1;
        }
        Ok(())
    }

    fn send_driver_init(&mut self, entries: &[(u16, u16)]) {
        let columns = self.shape.columns;
        let idle = self.shape.invert_clk;
        let engine = &mut self.engine;
        engine.gpio_write(Line::Oe, true);
        engine.gpio_write(Line::Clk, idle);
        engine.gpio_write(Line::Lat, false);
        for &(word, latch_clocks) in entries {
            for i in 0..columns {
                let bit = (word >> (15 - (i % 16))) & 1 != 0;
                for line in 0..6 {
                    engine.gpio_write(Line::Data(line), bit);
                }
                engine.gpio_write(Line::Lat, i >= columns - latch_clocks as u32);
                engine.gpio_delay();
                engine.gpio_write(Line::Clk, !idle);
                engine.gpio_delay();
                engine.gpio_write(Line::Clk, idle);
            }
            engine.gpio_write(Line::Lat, false);
            engine.gpio_delay();
        }
        for line in 0..6 {
            engine.gpio_write(Line::Data(line), false);
        }
    }

    /// Validate the configuration and start the refresh engine (black).
    ///
    /// Allowed once; a failed start leaves the connection unusable.
    pub fn start(&mut self, config: &PanelConfig<'_>) -> Result<(), Error> {
        if self.state != State::New {
            return Err(Error::WrongState);
        }
        self.state = State::Closed;
        self.configure(config)?;
        if !self.engine.check_pins(self.shape.scan.trailing_zeros() as u8) {
            return Err(Error::InvalidPins);
        }
        self.effective_clock = self.engine.clock(self.clock_hz.min(config.max_clock_hz));
        self.timing = timing(
            E::OE_MODE,
            self.shape.columns,
            self.shape.scan as u32,
            self.shape.bit_depth,
            self.effective_clock,
            config.min_refresh_hz as u32,
            config.blanking_ns,
        )
        .ok_or(Error::RefreshTooSlow)?;
        self.build_tables(config)?;
        if !config.driver_init.is_empty() {
            self.send_driver_init(config.driver_init);
        }
        let geometry = Self::geometry(&self.shape, self.tables, &self.panel_set);
        let level = if self.enabled { self.brightness } else { 0 };
        self.engine.start(&geometry, &self.timing, level)?;
        self.state = State::Running;
        Ok(())
    }

    fn running(&self) -> Result<(), Error> {
        if self.state == State::Running {
            Ok(())
        } else {
            Err(Error::WrongState)
        }
    }

    fn submit(&mut self, rgb: Option<&[u8]>) {
        self.engine.wait_swap();
        let geometry = Self::geometry(&self.shape, self.tables, &self.panel_set);
        self.engine.submit(&geometry, rgb);
    }

    /// Show a new frame without tearing.
    ///
    /// `data` is RGB, row-major in electrical coordinates, [`frame_bytes`](Self::frame_bytes)
    /// long. It is not retained.
    pub fn write_frame(&mut self, data: &[u8]) -> Result<(), Error> {
        self.running()?;
        if !self.enabled {
            return Ok(());
        }
        if data.len() != self.frame_bytes() {
            return Err(Error::BadFrameSize);
        }
        self.submit(Some(data));
        Ok(())
    }

    /// Same as [`write_frame`](Self::write_frame).
    pub fn write(&mut self, data: &[u8]) -> Result<(), Error> {
        self.write_frame(data)
    }

    /// Not supported: HUB75 is write-only.
    pub fn read(&mut self, _buf: &mut [u8]) -> Result<(), Error> {
        Err(Error::Unsupported)
    }

    /// Not supported: HUB75 is write-only.
    pub fn write_read(&mut self, _data: &[u8], _buf: &mut [u8]) -> Result<(), Error> {
        Err(Error::Unsupported)
    }

    /// Show an all-black frame.
    pub fn clear(&mut self) -> Result<(), Error> {
        self.running()?;
        if self.enabled {
            self.submit(None);
        }
        Ok(())
    }

    /// Change the global brightness without resending the frame.
    pub fn set_brightness(&mut self, level: u8) -> Result<(), Error> {
        self.running()?;
        self.brightness = level;
        if self.enabled {
            self.engine.set_brightness(level);
        }
        Ok(())
    }

    /// Block until the most recently submitted frame is on the panel.
    pub fn wait_frame(&mut self) -> Result<(), Error> {
        self.running()?;
        self.engine.wait_swap();
        Ok(())
    }

    fn drive_en(&mut self, on: bool) {
        if let Some((pin, active_high)) = self.en_pin.as_mut() {
            let result = if on == *active_high { pin.set_high() } else { pin.set_low() };
            match result {
                Ok(()) => {}
                Err(never) => match never {},
            }
        }
    }

    /// Resume lighting the panel with the last accepted frame.
    pub fn enable(&mut self) {
        self.enabled = true;
        self.drive_en(true);
        if self.state == State::Running {
            self.engine.set_brightness(self.brightness);
        }
    }

    /// Blank the panel; later writes are ignored until [`enable`](Self::enable).
    pub fn disable(&mut self) {
        if self.state == State::Running {
            self.engine.set_brightness(0);
        }
        self.enabled = false;
        self.drive_en(false);
    }

    /// Return the current software-gate state.
    pub fn is_enabled(&self) -> bool {
        self.enabled
    }

    /// Stop the engine and release the peripherals.
    pub fn close(&mut self) {
        if self.state == State::Running {
            self.engine.stop();
        }
        self.state = State::Closed;
    }

    /// Columns of the electrical frame.
    pub fn columns(&self) -> u32 {
        self.shape.columns
    }

    /// Rows of the electrical frame (2 x scan).
    pub fn rows(&self) -> u32 {
        2 * self.shape.scan as u32
    }

    /// Expected length of `write_frame` data.
    pub fn frame_bytes(&self) -> usize {
        self.columns() as usize * self.rows() as usize * 3
    }

    /// Current global brightness.
    pub fn brightness(&self) -> u8 {
        self.brightness
    }

    /// Effective shift clock after start, Hz.
    pub fn clock_hz(&self) -> u32 {
        self.effective_clock
    }

    /// Computed refresh rate in Hz, 0 before start.
    pub fn refresh_hz(&self) -> f32 {
        if self.timing.frame_period == 0 {
            0.0
        } else {
            self.effective_clock as f32 / self.timing.frame_period as f32
        }
    }

    /// Timing chosen by start.
    pub fn timing(&self) -> &Timing {
        &self.timing
    }

    /// The refresh engine.
    pub fn engine(&self) -> &E {
        &self.engine
    }
}

impl<E: Engine> Drop for Hub75Connection<'_, E> {
    fn drop(&mut self) {
        self.close();
    }
}

pub mod mock {
    //! In-memory engine for unit tests of the connection and of panel drivers.

    use super::{Engine, Error, Geometry, Line, OeMode, Timing};

    /// Keeps the converted planes in caller memory and records what happened.
    pub struct MockEngine<'m> {
        planes: &'m mut [u8],
        /// Frames submitted since start (clear included).
        pub frames: usize,
        /// Last brightness applied; 0 means dark.
        pub brightness: u8,
        /// True while the emulated engine runs.
        pub running: bool,
        /// Make the next start fail.
        pub fail_start: bool,
        /// Missing address lines make `check_pins` fail above this count.
        pub address_lines: u8,
        /// Rising CLK edges seen during driver initialisation.
        pub init_count: usize,
        /// Per edge (first 64): data lines in bits 0-5, LAT in bit 6.
        pub init_clocks: [u8; 64],
        levels: u8,
        clock_level: bool,
        columns: usize,
        scan: usize,
        bit_depth: usize,
    }

    impl<'m> MockEngine<'m> {
        /// Use `planes` (scan x bit depth x columns bytes) as the plane buffer.
        pub fn new(planes: &'m mut [u8]) -> Self {
            Self {
                planes,
                frames: 0,
                brightness: 0,
                running: false,
                fail_start: false,
                address_lines: 5,
                init_count: 0,
                init_clocks: [0; 64],
                levels: 0,
                clock_level: false,
                columns: 0,
                scan: 0,
                bit_depth: 0,
            }
        }

        /// Level of the current planes at electrical (x, y), colour 0-2.
        pub fn level(&self, x: usize, y: usize, colour: usize) -> u16 {
            let row = y % self.scan;
            let line = (y / self.scan) * 3 + colour;
            (0..self.bit_depth).fold(0, |value, p| {
                let byte = self.planes[(row * self.bit_depth + p) * self.columns + x];
                value | ((((byte >> line) & 1) as u16) << p)
            })
        }
    }

    impl Engine for MockEngine<'_> {
        const OE_MODE: OeMode = OeMode::Separate;

        fn check_pins(&self, address_bits: u8) -> bool {
            address_bits <= self.address_lines
        }

        fn gpio_write(&mut self, line: Line, high: bool) {
            let bit = match line {
                Line::Data(n) => Some(n),
                Line::Lat => Some(6),
                Line::Clk => {
                    if high && !self.clock_level {
                        if let Some(slot) = self.init_clocks.get_mut(self.init_count) {
                            *slot = self.levels;
                        }
                        self.init_count += 1;
                    }
                    self.clock_level = high;
                    None
                }
                Line::Oe => None,
            };
            if let Some(bit) = bit {
                self.levels = (self.levels & !(1 << bit)) | ((high as u8) << bit);
            }
        }

        fn start(&mut self, geometry: &Geometry<'_>, _: &Timing, brightness: u8)
            -> Result<(), Error> {
            if self.fail_start || self.planes.len() < geometry.plane_words() {
                return Err(Error::OutOfMemory);
            }
            self.planes.fill(0);
            self.columns = geometry.columns as usize;
            self.scan = geometry.scan as usize;
            self.bit_depth = geometry.bit_depth as usize;
            self.brightness = brightness;
            self.running = true;
            Ok(())
        }

        fn stop(&mut self) {
            self.running = false;
        }

        fn wait_swap(&mut self) {}

        fn submit(&mut self, geometry: &Geometry<'_>, rgb: Option<&[u8]>) {
            geometry.pack(self.planes, rgb, 0);
            self.frames += 1;
        }

        fn set_brightness(&mut self, level: u8) {
            self.brightness = level;
        }
    }
}

#[cfg(feature = "esp32s3")]
pub mod esp32s3 {
    //! ESP32-S3 engine: LCD_CAM 16-bit parallel output with a circular DMA ring.
    //!
    //! LAT, OE and the row address are part of the pixel stream, so the refresh
    //! needs no CPU. A swap relinks the end of the running ring to the other
    //! buffer's ring and is detected when the DMA hands back its first descriptor.

    use esp_hal::dma::{BurstConfig, DmaDescriptor, DmaTxBuffer, Owner, Preparation};
    use esp_hal::gpio::{AnyPin, Level, Output, OutputConfig};
    use esp_hal::lcd_cam::lcd::i8080::{Command, Config, I8080, I8080Transfer};
    use esp_hal::lcd_cam::lcd::{ClockMode, Phase, Polarity};
    use esp_hal::lcd_cam::{LcdCam, LcdDmaTxChannel};
    use esp_hal::peripherals::LCD_CAM;
    use esp_hal::time::Rate;
    use esp_hal::Blocking;

    use super::{stream_control, Engine, Error, Geometry, Line, OeMode, Timing};

    const MAX_CHUNK: usize = 4092;

    /// GPIOs of the connector; unused address lines are `None`.
    pub struct Pins<'d> {
        /// R1 G1 B1 R2 G2 B2.
        pub data: [AnyPin<'d>; 6],
        /// A B C D E.
        pub address: [Option<AnyPin<'d>>; 5],
        /// Shift clock.
        pub clk: AnyPin<'d>,
        /// Latch.
        pub lat: AnyPin<'d>,
        /// Output enable, active low.
        pub oe: AnyPin<'d>,
    }

    /// DMA descriptors needed by one ring; two rings are used.
    pub fn descriptors_per_ring(columns: u32, scan: u8, bit_depth: u8, timing: &Timing) -> usize {
        let chunks = (columns as usize * 2).div_ceil(MAX_CHUNK);
        let transmissions: usize = (0..bit_depth).map(|p| repeats(p, timing.k)).sum();
        scan as usize * transmissions * chunks
    }

    fn repeats(plane: u8, k: u8) -> usize {
        if plane > k {
            1 << (plane - k)
        } else {
            1
        }
    }

    /// The ring handed to the DMA; the memory stays owned by the engine.
    struct Ring {
        start: *mut DmaDescriptor,
    }

    // SAFETY: the descriptors and buffers are `'static` and outlive the transfer.
    unsafe impl DmaTxBuffer for Ring {
        type View = ();
        type Final = ();

        fn prepare(&mut self) -> Preparation {
            Preparation {
                start: self.start,
                accesses_psram: false,
                burst_transfer: BurstConfig::default(),
                check_owner: Some(false),
                auto_write_back: true,
            }
        }

        fn into_view(self) {}

        fn from_view(_view: ()) {}
    }

    /// LCD_CAM refresh engine.
    ///
    /// `planes` needs `2 x scan x bit depth x columns` words and `descriptors`
    /// `2 x descriptors_per_ring()` entries, both in internal RAM.
    pub struct Esp32S3Engine<'d, DMA: LcdDmaTxChannel<'d>> {
        pins: Pins<'d>,
        lcd_cam: Option<LCD_CAM<'d>>,
        dma: Option<DMA>,
        planes: &'static mut [u16],
        descriptors: &'static mut [DmaDescriptor],
        transfer: Option<I8080Transfer<'d, Ring, Blocking>>,
        clock_hz: u32,
        words: usize,
        ring: usize,
        front: usize,
        pending: bool,
        columns: u32,
        scan: u8,
        bit_depth: u8,
        timing: Timing,
        brightness: u8,
    }

    impl<'d, DMA: LcdDmaTxChannel<'d>> Esp32S3Engine<'d, DMA> {
        /// Take the peripherals and buffers and drive OE high.
        pub fn new(
            lcd_cam: LCD_CAM<'d>,
            dma: DMA,
            mut pins: Pins<'d>,
            planes: &'static mut [u16],
            descriptors: &'static mut [DmaDescriptor],
        ) -> Self {
            drive(&mut pins.oe, true);
            Self {
                pins,
                lcd_cam: Some(lcd_cam),
                dma: Some(dma),
                planes,
                descriptors,
                transfer: None,
                clock_hz: 0,
                words: 0,
                ring: 0,
                front: 0,
                pending: false,
                columns: 0,
                scan: 0,
                bit_depth: 0,
                timing: Timing::default(),
                brightness: 0,
            }
        }

        fn write_control(&mut self, buffer: usize) {
            let words = &mut self.planes[buffer * self.words..(buffer + 1) * self.words];
            stream_control(
                words,
                self.columns,
                self.scan as u32,
                self.bit_depth,
                &self.timing,
                self.brightness,
                0,
            );
        }

        fn first(&mut self, ring: usize) -> *mut DmaDescriptor {
            &mut self.descriptors[ring * self.ring]
        }

        fn last(&mut self, ring: usize) -> *mut DmaDescriptor {
            &mut self.descriptors[(ring + 1) * self.ring - 1]
        }

        fn build_ring(&mut self, index: usize) {
            let columns = self.columns as usize;
            let base = self.planes[index * self.words..].as_mut_ptr();
            let mut n = index * self.ring;
            for row in 0..self.scan as usize {
                for p in 0..self.bit_depth {
                    let offset = (row * self.bit_depth as usize + p as usize) * columns;
                    for _ in 0..repeats(p, self.timing.k) {
                        let mut left = columns * 2;
                        // SAFETY: offset + columns lies inside this buffer.
                        let mut data = unsafe { base.add(offset) } as *mut u8;
                        while left > 0 {
                            let size = left.min(MAX_CHUNK);
                            let next: *mut DmaDescriptor = &mut self.descriptors[n + 1
                                - if n + 1 == (index + 1) * self.ring { self.ring } else { 0 }];
                            let descriptor = &mut self.descriptors[n];
                            *descriptor = DmaDescriptor::EMPTY;
                            descriptor.set_size(size);
                            descriptor.set_length(size);
                            descriptor.set_owner(Owner::Dma);
                            descriptor.buffer = data;
                            descriptor.next = next;
                            // SAFETY: size bytes remain in this transmission.
                            data = unsafe { data.add(size) };
                            left -= size;
                            n += 1;
                        }
                    }
                }
            }
        }

        fn swap(&mut self) {
            let back = self.front ^ 1;
            let head = self.first(back);
            let back_last = self.last(back);
            let front_last = self.last(self.front);
            // SAFETY: the back ring is idle; the DMA only reads `next` of the front ring.
            unsafe {
                (*back_last).next = head;
                (*head).set_owner(Owner::Dma);
                core::sync::atomic::fence(core::sync::atomic::Ordering::SeqCst);
                core::ptr::write_volatile(core::ptr::addr_of_mut!((*front_last).next), head);
            }
            self.front = back;
            self.pending = true;
        }

        fn wait(&mut self) {
            if !self.pending {
                return;
            }
            let head = self.first(self.front);
            // SAFETY: the descriptor stays valid; the DMA writes its owner bit.
            while unsafe { core::ptr::read_volatile(head) }.owner() == Owner::Dma {}
            self.pending = false;
        }

        fn line(&mut self, line: Line) -> &mut AnyPin<'d> {
            match line {
                Line::Data(n) => &mut self.pins.data[n as usize],
                Line::Clk => &mut self.pins.clk,
                Line::Lat => &mut self.pins.lat,
                Line::Oe => &mut self.pins.oe,
            }
        }
    }

    // Configure the pin as a GPIO output; the level stays after the driver is dropped.
    fn drive(pin: &mut AnyPin<'_>, high: bool) {
        let level = if high { Level::High } else { Level::Low };
        let _ = Output::new(pin.reborrow(), level, OutputConfig::default());
    }

    impl<'d, DMA: LcdDmaTxChannel<'d>> Engine for Esp32S3Engine<'d, DMA> {
        const OE_MODE: OeMode = OeMode::Stream;

        fn clock(&mut self, requested: u32) -> u32 {
            self.clock_hz = requested;
            requested
        }

        fn check_pins(&self, address_bits: u8) -> bool {
            self.pins.address.iter().take(address_bits as usize).all(Option::is_some)
        }

        fn gpio_write(&mut self, line: Line, high: bool) {
            drive(self.line(line), high);
        }

        fn gpio_delay(&mut self) {
            esp_hal::delay::Delay::new().delay_micros(1);
        }

        fn start(&mut self, geometry: &Geometry<'_>, timing: &Timing, brightness: u8)
            -> Result<(), Error> {
            self.columns = geometry.columns;
            self.scan = geometry.scan;
            self.bit_depth = geometry.bit_depth;
            self.timing = *timing;
            self.brightness = brightness;
            self.words = geometry.plane_words();
            self.ring = descriptors_per_ring(self.columns, self.scan, self.bit_depth, timing);
            if self.planes.len() < 2 * self.words || self.descriptors.len() < 2 * self.ring {
                return Err(Error::OutOfMemory);
            }
            self.planes[..2 * self.words].fill(0);
            for buffer in 0..2 {
                self.write_control(buffer);
                self.build_ring(buffer);
            }
            self.front = 0;
            self.pending = false;

            let (Some(lcd_cam), Some(dma)) = (self.lcd_cam.take(), self.dma.take()) else {
                return Err(Error::Peripheral);
            };
            // Data changes on the falling edge unless the panel samples there.
            let mode = ClockMode {
                polarity: Polarity::IdleLow,
                phase: if geometry.invert_clk { Phase::ShiftHigh } else { Phase::ShiftLow },
            };
            let config = Config::default()
                .with_frequency(Rate::from_hz(self.clock_hz))
                .with_clock_mode(mode);
            let lcd_cam = LcdCam::new(lcd_cam);
            let bits = geometry.address_bits() as usize;
            // SAFETY: the pins are used by the driver only while the transfer exists;
            // `stop` drops it before driving them again.
            let transfer = unsafe {
                let pins = &self.pins;
                let mut bus = I8080::new(lcd_cam.lcd, dma, config)
                    .map_err(|_| Error::Peripheral)?
                    .with_wrx(pins.clk.clone_unchecked())
                    .with_data0(pins.data[0].clone_unchecked())
                    .with_data1(pins.data[1].clone_unchecked())
                    .with_data2(pins.data[2].clone_unchecked())
                    .with_data3(pins.data[3].clone_unchecked())
                    .with_data4(pins.data[4].clone_unchecked())
                    .with_data5(pins.data[5].clone_unchecked())
                    .with_data6(pins.lat.clone_unchecked())
                    .with_data7(pins.oe.clone_unchecked());
                for (index, pin) in pins.address.iter().enumerate().take(bits) {
                    if let Some(pin) = pin {
                        let pin = pin.clone_unchecked();
                        bus = match index {
                            0 => bus.with_data8(pin),
                            1 => bus.with_data9(pin),
                            2 => bus.with_data10(pin),
                            3 => bus.with_data11(pin),
                            _ => bus.with_data12(pin),
                        };
                    }
                }
                let ring = Ring { start: &mut self.descriptors[0] };
                bus.send(Command::<u16>::None, 0, ring).map_err(|_| Error::Peripheral)?
            };
            self.transfer = Some(transfer);
            Ok(())
        }

        fn stop(&mut self) {
            drive(&mut self.pins.oe, true);
            if let Some(transfer) = self.transfer.take() {
                let _ = transfer.cancel();
            }
            drive(&mut self.pins.oe, true);
            for pin in self.pins.data.iter_mut() {
                drive(pin, false);
            }
            for pin in self.pins.address.iter_mut().flatten() {
                drive(pin, false);
            }
            drive(&mut self.pins.clk, false);
            drive(&mut self.pins.lat, false);
        }

        fn wait_swap(&mut self) {
            self.wait();
        }

        fn submit(&mut self, geometry: &Geometry<'_>, rgb: Option<&[u8]>) {
            let back = self.front ^ 1;
            let words = &mut self.planes[back * self.words..(back + 1) * self.words];
            geometry.pack(words, rgb, 0);
            self.swap();
        }

        fn set_brightness(&mut self, level: u8) {
            // The on-times are part of the stream: rewrite both buffers, one swap apart.
            self.wait();
            self.brightness = level;
            let (front, back) = (self.front, self.front ^ 1);
            self.planes
                .copy_within(front * self.words..(front + 1) * self.words, back * self.words);
            self.write_control(back);
            self.swap();
            self.wait();
            self.write_control(front);
        }
    }
}
