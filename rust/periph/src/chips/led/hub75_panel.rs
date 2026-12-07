//! Generic driver for HUB75 / HUB75E RGB LED matrix panels, single or chained.
//!
//! See `specs/led/hub75_panel.md`. The driver holds the panel geometry, the
//! arrangement of chained panels, a frame buffer and simple drawing operations;
//! refresh, colour conversion and dithering are the job of
//! [`Hub75Connection`]. Nothing is allocated: the caller provides the frame
//! buffer, [`frame_len`] bytes long.

use crate::connection::hub75::{Engine, Error, Hub75Connection, PanelConfig};

/// Corner of the panel grid, seen from the front, that holds chain position 0.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum ChainStart {
    /// Top right corner.
    #[default]
    TopRight,
    /// Top left corner.
    TopLeft,
    /// Bottom right corner.
    BottomRight,
    /// Bottom left corner.
    BottomLeft,
}

/// Direction of the chain from one row of panels to the next.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum ChainOrder {
    /// Every row runs in the same direction.
    #[default]
    Progressive,
    /// The direction alternates from row to row.
    Serpentine,
}

/// Clockwise rotation of the whole picture.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Rotation {
    /// Not rotated.
    #[default]
    Deg0,
    /// 90 degrees.
    Deg90,
    /// 180 degrees.
    Deg180,
    /// 270 degrees.
    Deg270,
}

/// Maps a position `(u, v)` on a panel to the electrical position `(ex, ey)`.
///
/// Needed when scan differs from `height / 2`. With `m = height / (2 * scan)`,
/// `ex` is `0 .. width * m` and `ey` is `0 .. 2 * scan`.
pub type PixelMap = fn(u16, u16) -> (u16, u16);

/// Arrangement of chained panels.
#[derive(Clone, Copy, Debug)]
pub struct Arrangement {
    /// Panels per row of the grid.
    pub panels_x: u16,
    /// Rows of panels.
    pub panels_y: u16,
    /// Corner of chain position 0.
    pub chain_start: ChainStart,
    /// Chain direction from row to row.
    pub chain_order: ChainOrder,
    /// Picture rotation.
    pub rotation: Rotation,
    /// Required if scan differs from `height / 2`.
    pub pixel_map: Option<PixelMap>,
}

impl Default for Arrangement {
    fn default() -> Self {
        Self {
            panels_x: 1,
            panels_y: 1,
            chain_start: ChainStart::TopRight,
            chain_order: ChainOrder::Progressive,
            rotation: Rotation::Deg0,
            pixel_map: None,
        }
    }
}

/// Errors of the panel driver.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PanelError {
    /// Invalid grid, panel size or scan.
    InvalidArrangement,
    /// The pixel map is missing or not one-to-one.
    InvalidPixelMap,
    /// The frame buffer is shorter than [`frame_len`].
    BufferTooSmall,
    /// The `blit` data is not `w * h * 3` bytes long.
    BadBlitLength,
    /// Reported by the connection.
    Connection(Error),
}

impl From<Error> for PanelError {
    fn from(error: Error) -> Self {
        PanelError::Connection(error)
    }
}

/// Bytes of frame buffer needed for a grid of `panels_x` x `panels_y` panels.
pub const fn frame_len(width: u16, height: u16, panels_x: u16, panels_y: u16) -> usize {
    width as usize * height as usize * panels_x as usize * panels_y as usize * 3
}

#[derive(Clone, Copy)]
struct Layout {
    width: u32,
    height: u32,
    panel_columns: u32,
    columns: u32,
    arrangement: Arrangement,
}

impl Layout {
    fn turned(&self) -> bool {
        matches!(self.arrangement.rotation, Rotation::Deg90 | Rotation::Deg270)
    }

    fn canvas_width(&self) -> u32 {
        if self.turned() {
            self.arrangement.panels_y as u32 * self.height
        } else {
            self.arrangement.panels_x as u32 * self.width
        }
    }

    fn canvas_height(&self) -> u32 {
        if self.turned() {
            self.arrangement.panels_x as u32 * self.width
        } else {
            self.arrangement.panels_y as u32 * self.height
        }
    }

    /// Buffer offset of canvas pixel `(x, y)`, which must be on the canvas.
    fn offset(&self, x: u32, y: u32) -> usize {
        let a = &self.arrangement;
        let (panels_x, panels_y) = (a.panels_x as u32, a.panels_y as u32);
        let grid_width = panels_x * self.width;
        let grid_height = panels_y * self.height;
        let (gx, gy) = match a.rotation {
            Rotation::Deg0 => (x, y),
            Rotation::Deg90 => (grid_width - 1 - y, x),
            Rotation::Deg180 => (grid_width - 1 - x, grid_height - 1 - y),
            Rotation::Deg270 => (y, grid_height - 1 - x),
        };
        let (col, mut u) = (gx / self.width, gx % self.width);
        let (mut row, mut v) = (gy / self.height, gy % self.height);
        if matches!(a.chain_start, ChainStart::BottomRight | ChainStart::BottomLeft) {
            row = panels_y - 1 - row;
        }
        let mut from_right =
            matches!(a.chain_start, ChainStart::TopRight | ChainStart::BottomRight);
        if a.chain_order == ChainOrder::Serpentine && row % 2 == 1 {
            from_right = !from_right;
        }
        let n = row * panels_x + if from_right { panels_x - 1 - col } else { col };
        if !from_right {
            // Panels in left-to-right rows hang upside down.
            u = self.width - 1 - u;
            v = self.height - 1 - v;
        }
        if self.panel_columns != self.width {
            if let Some(map) = a.pixel_map {
                let (ex, ey) = map(u as u16, v as u16);
                u = ex as u32;
                v = ey as u32;
            }
        }
        let frame_x = (panels_x * panels_y - 1 - n) * self.panel_columns + u;
        (v as usize * self.columns as usize + frame_x as usize) * 3
    }
}

fn gcd(mut a: u32, mut b: u32) -> u32 {
    while b != 0 {
        (a, b) = (b, a % b);
    }
    a
}

/// One HUB75 panel (or a grid of them) that can be filled with a colour.
pub struct Hub75PanelMinimal<'c, 'b, E: Engine> {
    connection: Hub75Connection<'c, E>,
    buffer: &'b mut [u8],
    layout: Layout,
}

impl<'c, 'b, E: Engine> Hub75PanelMinimal<'c, 'b, E> {
    /// Start the connection with one panel, scan = `height / 2` and the
    /// transport defaults; the panel is black afterwards.
    ///
    /// # Arguments
    /// * `connection` — HUB75 connection that has not been started (taken over).
    /// * `buffer` — frame buffer, at least `frame_len(width, height, 1, 1)` bytes.
    /// * `width` — pixels per panel, horizontal (typically 64).
    /// * `height` — pixels per panel, vertical: 16, 32 or 64.
    pub fn new(
        connection: Hub75Connection<'c, E>,
        buffer: &'b mut [u8],
        width: u16,
        height: u16,
    ) -> Result<Self, PanelError> {
        Self::setup(connection, buffer, width, height, Arrangement::default(), &PanelConfig::default())
    }

    fn setup(
        mut connection: Hub75Connection<'c, E>,
        buffer: &'b mut [u8],
        width: u16,
        height: u16,
        arrangement: Arrangement,
        settings: &PanelConfig<'_>,
    ) -> Result<Self, PanelError> {
        let invalid = Err(PanelError::InvalidArrangement);
        if arrangement.panels_x == 0 || arrangement.panels_y == 0 {
            return invalid;
        }
        let rows = settings.scan.map_or(height as u32, |s| 2 * s as u32);
        if width == 0 || height == 0 || height > 64 || rows == 0 || height as u32 % rows != 0 {
            return invalid;
        }
        let fold = height as u32 / rows;
        // The connection accepts at most 8192 columns; checking it here keeps
        // the size calculations below from overflowing.
        let chain = arrangement.panels_x as u64 * arrangement.panels_y as u64;
        let columns = chain.saturating_mul(width as u64 * fold as u64);
        if chain > u16::MAX as u64 || columns > 8192 {
            return invalid;
        }
        let size = chain as usize * width as usize * height as usize * 3;
        let buffer = buffer.get_mut(..size).ok_or(PanelError::BufferTooSmall)?;
        let layout = Layout {
            width: width as u32,
            height: height as u32,
            panel_columns: width as u32 * fold,
            columns: columns as u32,
            arrangement,
        };
        buffer.fill(0);
        if fold != 1 {
            Self::check_pixel_map(&layout, rows, buffer)?;
        }
        let mut config = *settings;
        config.width = width;
        config.height = height;
        config.chain = chain as u16;
        connection.start(&config)?;
        Ok(Self { connection, buffer, layout })
    }

    /// The frame buffer serves as scratch memory for the one-to-one check.
    fn check_pixel_map(layout: &Layout, rows: u32, scratch: &mut [u8]) -> Result<(), PanelError> {
        let map = layout.arrangement.pixel_map.ok_or(PanelError::InvalidPixelMap)?;
        for v in 0..layout.height as u16 {
            for u in 0..layout.width as u16 {
                let (ex, ey) = map(u, v);
                if ex as u32 >= layout.panel_columns || ey as u32 >= rows {
                    return Err(PanelError::InvalidPixelMap);
                }
                let seen = &mut scratch[ey as usize * layout.panel_columns as usize + ex as usize];
                if *seen != 0 {
                    return Err(PanelError::InvalidPixelMap);
                }
                *seen = 1;
            }
        }
        scratch.fill(0);
        Ok(())
    }

    fn present(&mut self) -> Result<(), PanelError> {
        Ok(self.connection.write_frame(self.buffer)?)
    }

    /// Fill the whole canvas with one colour and show it.
    pub fn fill(&mut self, r: u8, g: u8, b: u8) -> Result<(), PanelError> {
        for pixel in self.buffer.chunks_exact_mut(3) {
            pixel.copy_from_slice(&[r, g, b]);
        }
        self.present()
    }

    /// Show black; same as `fill(0, 0, 0)`.
    pub fn off(&mut self) -> Result<(), PanelError> {
        self.fill(0, 0, 0)
    }
}

/// Chained panels, per-pixel drawing and all panel settings.
///
/// Drawing operations change only the frame buffer; [`show`](Self::show) makes
/// them visible. `(0, 0)` is the top left corner of the canvas.
pub struct Hub75PanelFull<'c, 'b, E: Engine> {
    inner: Hub75PanelMinimal<'c, 'b, E>,
}

impl<'c, 'b, E: Engine> Hub75PanelFull<'c, 'b, E> {
    /// Start the connection with an arrangement and panel settings.
    ///
    /// # Arguments
    /// * `connection` — HUB75 connection that has not been started (taken over).
    /// * `buffer` — frame buffer, at least [`frame_len`] bytes.
    /// * `width`, `height` — size of one panel in pixels.
    /// * `arrangement` — grid, chain direction, rotation and pixel map.
    /// * `settings` — panel facts and user settings; `width`, `height` and
    ///   `chain` are set by the driver.
    pub fn new(
        connection: Hub75Connection<'c, E>,
        buffer: &'b mut [u8],
        width: u16,
        height: u16,
        arrangement: Arrangement,
        settings: &PanelConfig<'_>,
    ) -> Result<Self, PanelError> {
        Ok(Self {
            inner: Hub75PanelMinimal::setup(connection, buffer, width, height, arrangement, settings)?,
        })
    }

    /// Fill the whole canvas with one colour and show it.
    pub fn fill(&mut self, r: u8, g: u8, b: u8) -> Result<(), PanelError> {
        self.inner.fill(r, g, b)
    }

    /// Show black.
    pub fn off(&mut self) -> Result<(), PanelError> {
        self.inner.off()
    }

    /// Canvas width in pixels, after rotation.
    pub fn width(&self) -> u32 {
        self.inner.layout.canvas_width()
    }

    /// Canvas height in pixels, after rotation.
    pub fn height(&self) -> u32 {
        self.inner.layout.canvas_height()
    }

    fn offset(&self, x: i32, y: i32) -> Option<usize> {
        let inside = x >= 0 && y >= 0 && (x as u32) < self.width() && (y as u32) < self.height();
        inside.then(|| self.inner.layout.offset(x as u32, y as u32))
    }

    /// Visible part of `start .. start + length` on an axis of `limit` pixels.
    fn clip(start: i32, length: i32, limit: u32) -> core::ops::Range<i32> {
        let end = (start as i64 + length as i64).clamp(0, limit as i64) as i32;
        start.max(0)..end
    }

    /// Set one pixel in the buffer; coordinates outside the canvas are ignored.
    pub fn set_pixel(&mut self, x: i32, y: i32, r: u8, g: u8, b: u8) {
        if let Some(at) = self.offset(x, y) {
            self.inner.buffer[at..at + 3].copy_from_slice(&[r, g, b]);
        }
    }

    /// Read one pixel from the buffer; black outside the canvas.
    pub fn get_pixel(&self, x: i32, y: i32) -> (u8, u8, u8) {
        match self.offset(x, y) {
            Some(at) => {
                let p = &self.inner.buffer[at..at + 3];
                (p[0], p[1], p[2])
            }
            None => (0, 0, 0),
        }
    }

    /// Fill a rectangle in the buffer, clipped to the canvas.
    #[allow(clippy::too_many_arguments)]
    pub fn fill_rect(&mut self, x: i32, y: i32, w: i32, h: i32, r: u8, g: u8, b: u8) {
        for row in Self::clip(y, h, self.height()) {
            for column in Self::clip(x, w, self.width()) {
                self.set_pixel(column, row, r, g, b);
            }
        }
    }

    /// Copy a row-major RGB888 image of `w` x `h` pixels into the buffer,
    /// clipped to the canvas.
    pub fn blit(&mut self, x: i32, y: i32, w: i32, h: i32, data: &[u8]) -> Result<(), PanelError> {
        if w < 0 || h < 0 || data.len() as u64 != w as u64 * h as u64 * 3 {
            return Err(PanelError::BadBlitLength);
        }
        for row in Self::clip(y, h, self.height()) {
            for column in Self::clip(x, w, self.width()) {
                let source = ((row as i64 - y as i64) * w as i64 + column as i64 - x as i64) as usize * 3;
                let p = &data[source..source + 3];
                self.set_pixel(column, row, p[0], p[1], p[2]);
            }
        }
        Ok(())
    }

    /// Rotate the pixels `first`, `first + step`, ... by `shift` places, in place.
    fn rotate_line(&mut self, first: u32, step: u32, count: u32, shift: u32) {
        let width = self.width();
        let layout = self.inner.layout;
        let at = |index: u32| {
            let position = first + index * step;
            layout.offset(position % width, position / width)
        };
        let buffer = &mut *self.inner.buffer;
        for start in 0..gcd(count, shift) {
            let mut carried = [0u8; 3];
            carried.copy_from_slice(&buffer[at(start)..at(start) + 3]);
            let mut index = start;
            loop {
                index = (index + shift) % count;
                let target = at(index);
                let mut displaced = [0u8; 3];
                displaced.copy_from_slice(&buffer[target..target + 3]);
                buffer[target..target + 3].copy_from_slice(&carried);
                carried = displaced;
                if index == start {
                    break;
                }
            }
        }
    }

    /// Shift the picture in the buffer by `(dx, dy)`, wrapping around the edges.
    pub fn scroll(&mut self, dx: i32, dy: i32) {
        let (width, height) = (self.width(), self.height());
        let right = dx.rem_euclid(width as i32) as u32;
        let down = dy.rem_euclid(height as i32) as u32;
        if right != 0 {
            for y in 0..height {
                self.rotate_line(y * width, 1, width, right);
            }
        }
        if down != 0 {
            for x in 0..width {
                self.rotate_line(x, width, height, down);
            }
        }
    }

    /// Show the frame buffer on the panels.
    pub fn show(&mut self) -> Result<(), PanelError> {
        self.inner.present()
    }

    /// Wait until the shown frame is on the panels.
    pub fn wait_frame(&mut self) -> Result<(), PanelError> {
        Ok(self.inner.connection.wait_frame()?)
    }

    /// Change the global brightness; takes effect without [`show`](Self::show).
    pub fn set_brightness(&mut self, level: u8) -> Result<(), PanelError> {
        Ok(self.inner.connection.set_brightness(level)?)
    }

    /// Close the connection; the panels go dark.
    pub fn close(&mut self) {
        self.inner.connection.close();
    }
}

#[cfg(test)]
mod tests {
    extern crate std;

    use super::*;
    use crate::connection::hub75::mock::MockEngine;
    use crate::connection::hub75::TABLE_WORDS;
    use std::vec;
    use std::vec::Vec;

    struct Memory {
        planes: Vec<u8>,
        tables: Vec<u16>,
        frame: Vec<u8>,
    }

    fn memory() -> Memory {
        Memory {
            planes: vec![0; 65536],
            tables: vec![0; TABLE_WORDS],
            frame: vec![0; 32768],
        }
    }

    fn panel<'m>(
        m: &'m mut Memory,
        width: u16,
        height: u16,
        arrangement: Arrangement,
        settings: &PanelConfig<'_>,
    ) -> Result<Hub75PanelFull<'m, 'm, MockEngine<'m>>, PanelError> {
        let connection =
            Hub75Connection::new(MockEngine::new(&mut m.planes), 10_000_000, &mut m.tables);
        Hub75PanelFull::new(connection, &mut m.frame, width, height, arrangement, settings)
    }

    fn grid(
        panels_x: u16,
        panels_y: u16,
        chain_start: ChainStart,
        chain_order: ChainOrder,
        rotation: Rotation,
    ) -> Arrangement {
        Arrangement { panels_x, panels_y, chain_start, chain_order, rotation, pixel_map: None }
    }

    fn lit(p: &Hub75PanelFull<'_, '_, MockEngine<'_>>) -> Vec<(usize, usize)> {
        let columns = p.inner.layout.columns as usize;
        p.inner
            .buffer
            .chunks(3)
            .enumerate()
            .filter(|(_, c)| c.iter().any(|&v| v != 0))
            .map(|(i, _)| (i % columns, i / columns))
            .collect()
    }

    #[test]
    fn mapping_test_vectors() {
        use ChainOrder::{Progressive as P, Serpentine as S};
        use ChainStart::{TopLeft as TL, TopRight as TR};
        use Rotation::{Deg0 as R0, Deg90 as R90};
        let vectors = [
            (grid(2, 1, TR, P, R0), (0, 0), 1, (0, 0)),
            (grid(2, 1, TR, P, R0), (127, 31), 0, (127, 31)),
            (grid(2, 1, TL, P, R0), (0, 0), 0, (127, 31)),
            (grid(2, 2, TR, S, R0), (0, 0), 1, (128, 0)),
            (grid(2, 2, TR, S, R0), (127, 0), 0, (255, 0)),
            (grid(2, 2, TR, S, R0), (0, 32), 2, (127, 31)),
            (grid(2, 2, TR, S, R0), (127, 63), 3, (0, 0)),
            (grid(2, 2, TR, P, R0), (0, 32), 3, (0, 0)),
            (grid(1, 1, TR, P, R90), (0, 0), 0, (63, 0)),
            (grid(1, 1, TR, P, R90), (31, 63), 0, (0, 31)),
        ];
        for (a, (x, y), n, expected) in vectors {
            let mut m = memory();
            let mut p = panel(&mut m, 64, 32, a, &PanelConfig::default()).unwrap();
            p.set_pixel(x, y, 1, 2, 3);
            assert_eq!(lit(&p), [expected]);
            assert_eq!((a.panels_x * a.panels_y) as usize - 1 - expected.0 / 64, n);
            p.show().unwrap();
        }
    }

    #[test]
    fn every_arrangement_is_one_to_one() {
        use ChainStart::*;
        for start in [TopRight, TopLeft, BottomRight, BottomLeft] {
            for order in [ChainOrder::Progressive, ChainOrder::Serpentine] {
                for rotation in [Rotation::Deg0, Rotation::Deg90, Rotation::Deg180, Rotation::Deg270] {
                    let mut m = memory();
                    let a = grid(3, 2, start, order, rotation);
                    let p = panel(&mut m, 8, 16, a, &PanelConfig::default()).unwrap();
                    let mut seen = vec![false; 8 * 16 * 6];
                    for y in 0..p.height() as i32 {
                        for x in 0..p.width() as i32 {
                            let at = p.offset(x, y).unwrap() / 3;
                            assert!(!seen[at]);
                            seen[at] = true;
                        }
                    }
                    assert!(seen.iter().all(|&s| s));
                }
            }
        }
    }

    #[test]
    fn minimal_starts_black_and_fills() {
        let mut m = memory();
        let connection =
            Hub75Connection::new(MockEngine::new(&mut m.planes), 10_000_000, &mut m.tables);
        let mut p = Hub75PanelMinimal::new(connection, &mut m.frame, 64, 32).unwrap();
        assert_eq!((p.connection.columns(), p.connection.rows()), (64, 32));
        assert_eq!(p.connection.engine().frames, 0);
        p.fill(255, 0, 0).unwrap();
        assert_eq!(p.connection.engine().level(63, 31, 0), 255);
        assert_eq!(p.connection.engine().level(63, 31, 1), 0);
        p.off().unwrap();
        assert_eq!(p.connection.engine().level(0, 0, 0), 0);
    }

    #[test]
    fn drawing_and_clipping() {
        let mut m = memory();
        let mut p =
            panel(&mut m, 64, 32, Arrangement::default(), &PanelConfig::default()).unwrap();
        assert_eq!((p.width(), p.height()), (64, 32));
        p.set_pixel(3, 4, 9, 8, 7);
        p.set_pixel(64, 0, 1, 1, 1);
        p.set_pixel(-1, 0, 1, 1, 1);
        assert_eq!(p.get_pixel(3, 4), (9, 8, 7));
        assert_eq!(p.get_pixel(64, 0), (0, 0, 0));
        assert_eq!(lit(&p).len(), 1);
        assert_eq!(p.inner.connection.engine().frames, 0);

        p.off().unwrap();
        p.fill_rect(-2, 30, 4, 10, 5, 5, 5);
        p.fill_rect(10, 10, -3, 3, 5, 5, 5);
        p.fill_rect(i32::MAX - 5, 0, 100, 100, 5, 5, 5);
        p.fill_rect(i32::MIN, 0, i32::MIN + 5, 100, 5, 5, 5);
        assert_eq!(lit(&p), [(0, 30), (1, 30), (0, 31), (1, 31)]);

        p.off().unwrap();
        let image: [u8; 12] = core::array::from_fn(|i| i as u8 + 1);
        p.blit(-1, 31, 2, 2, &image).unwrap();
        assert_eq!(p.get_pixel(0, 31), (4, 5, 6));
        assert_eq!(lit(&p).len(), 1);
        p.blit(10, 10, 2, 2, &image).unwrap();
        assert_eq!(p.get_pixel(11, 11), (10, 11, 12));
        assert_eq!(p.blit(0, 0, 2, 2, &image[1..]), Err(PanelError::BadBlitLength));
        assert_eq!(p.blit(0, 0, -2, -2, &image), Err(PanelError::BadBlitLength));
    }

    #[test]
    fn scroll_wraps_around() {
        for rotation in [Rotation::Deg0, Rotation::Deg90] {
            let mut m = memory();
            let a = grid(2, 1, ChainStart::TopRight, ChainOrder::Progressive, rotation);
            let mut p = panel(&mut m, 64, 32, a, &PanelConfig::default()).unwrap();
            let (w, h) = (p.width() as i32, p.height() as i32);
            for y in 0..h {
                for x in 0..w {
                    p.set_pixel(x, y, x as u8, y as u8, 1);
                }
            }
            p.scroll(6, -3);
            for y in 0..h {
                for x in 0..w {
                    let moved = p.get_pixel((x + 6) % w, (y - 3).rem_euclid(h));
                    assert_eq!(moved, (x as u8, y as u8, 1));
                }
            }
            p.scroll(-6 - w, 3 + 2 * h);
            assert_eq!(p.get_pixel(5, 7), (5, 7, 1));
        }
    }

    #[test]
    fn settings_brightness_and_close() {
        let mut m = memory();
        let settings = PanelConfig { brightness: 10, width: 7, ..PanelConfig::default() };
        let mut p = panel(&mut m, 64, 32, Arrangement::default(), &settings).unwrap();
        assert_eq!(p.inner.connection.columns(), 64);
        assert_eq!(p.inner.connection.brightness(), 10);
        p.set_brightness(99).unwrap();
        assert_eq!(p.inner.connection.brightness(), 99);
        p.wait_frame().unwrap();
        p.close();
        assert!(!p.inner.connection.engine().running);
        assert_eq!(p.show(), Err(PanelError::Connection(Error::WrongState)));
    }

    fn folded(u: u16, v: u16) -> (u16, u16) {
        (u + 64 * (v / 8 % 2), v % 8 + 8 * (v / 16))
    }

    #[test]
    fn non_standard_scan() {
        let settings = PanelConfig { scan: Some(8), ..PanelConfig::default() };
        let mapped = |map: Option<PixelMap>| Arrangement { pixel_map: map, ..Arrangement::default() };
        let mut m = memory();
        let mut p = panel(&mut m, 64, 32, mapped(Some(folded)), &settings).unwrap();
        assert_eq!((p.inner.connection.columns(), p.inner.connection.rows()), (128, 16));
        p.set_pixel(1, 25, 1, 1, 1);
        assert_eq!(lit(&p), [(65, 9)]);

        let collides: PixelMap = |u, v| (u, v % 16);
        for map in [None, Some(collides), Some((|u, v| (u, v)) as PixelMap)] {
            let mut m = memory();
            let result = panel(&mut m, 64, 32, mapped(map), &settings);
            assert_eq!(result.err(), Some(PanelError::InvalidPixelMap));
        }
    }

    #[test]
    fn invalid_settings_are_rejected() {
        let reject = |width, height, a: Arrangement| {
            let mut m = memory();
            panel(&mut m, width, height, a, &PanelConfig::default()).err()
        };
        let invalid = Some(PanelError::InvalidArrangement);
        let d = Arrangement::default();
        assert_eq!(reject(64, 32, Arrangement { panels_x: 0, ..d }), invalid);
        assert_eq!(reject(0, 32, d), invalid);
        assert_eq!(reject(64, 32, Arrangement { panels_x: u16::MAX, panels_y: u16::MAX, ..d }), invalid);
        assert_eq!(reject(64, 48, d), Some(PanelError::Connection(Error::InvalidConfig)));
        assert_eq!(reject(64, 32, Arrangement { panels_x: 4, ..d }), None);
        assert_eq!(reject(64, 64, Arrangement { panels_x: 4, ..d }), Some(PanelError::BufferTooSmall));
        assert_eq!(frame_len(64, 32, 2, 2), 24576);
    }
}
