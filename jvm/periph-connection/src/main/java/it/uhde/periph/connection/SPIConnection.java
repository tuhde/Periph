package it.uhde.periph.connection;

import java.io.IOException;
import java.lang.foreign.*;

/**
 * SPI connection for Linux host (wraps spidev, opens /dev/spidevBUS.DEVICE).
 *
 * <p>Open the SPI device at construction; pass bus and device numbers plus
 * optional mode (0–3) and clock frequency in Hz. CS is managed by the kernel
 * spidev driver — the caller never touches it.
 *
 * <p>Implements the {@link Connection} contract used by every chip driver:
 * {@link #write(byte[])} sends bytes, {@link #read(int)} reads bytes, and
 * {@link #writeRead(byte[], int)} does a full-duplex write-then-read with CS
 * held for the entire operation. The write-read method uses
 * {@code SPI_IOC_MESSAGE(2)} so the command phase and the read phase share a
 * single CS assertion (no inter-phase release).
 *
 * <p>Close the device with {@link #close()} when no longer needed.
 *
 * <p>Backed by raw {@code ioctl()}/{@code read()}/{@code write()} syscalls via
 * the Java 22+ Foreign Function & Memory API — no JNI, no native libraries.
 */
public final class SPIConnection implements RegisterConnection, SPIExtensions {

    private static final int O_RDWR = 2;

    private static final long SPI_IOC_WR_MODE         = 0x40016b01L;
    private static final int  SPI_NO_CS               = 0x40;
    private static final long SPI_IOC_MESSAGE_1       = 0x40206b00L;
    private static final long SPI_IOC_MESSAGE_2       = 0x40206b02L;
    private static final int  SPI_IOC_XFER_SIZE       = 32;

    private final int _fd;
    private final String _path;
    private final int _mode;
    private volatile int _speedHz;
    private final int _readBit;
    private final Integer _multiByteBit;
    private final OutputPin _cs;     // GPIO chip select (SPI_NO_CS); null = kernel-managed CS
    private boolean _held;           // select() active: CS low across calls

    /**
     * Open an SPI device.
     *
     * @param busNum       SPI bus number (e.g. 0 for /dev/spidev0.x).
     * @param deviceNum    Chip-select line on the bus (e.g. 0 for /dev/spidevx.0).
     * @param mode         SPI mode 0–3 (CPOL/CPHA); default 0.
     * @param maxSpeedHz   Clock frequency in Hz; default 1 000 000.
     * @param readBit      Bit ORed into the command byte for a read; 0 if the
     *                     chip has no such bit. Default 0x80.
     * @param multiByteBit Bit ORed in for multi-byte (burst) transfers when
     *                     length &gt; 1; {@code null} if the chip has no such
     *                     bit and always auto-increments.
     * @throws IOException if the device cannot be opened or configured.
     */
    public SPIConnection(int busNum, int deviceNum, int mode, int maxSpeedHz,
                          int readBit, Integer multiByteBit) throws IOException {
        this(busNum, deviceNum, mode, maxSpeedHz, readBit, multiByteBit, null);
    }

    /**
     * Open {@code /dev/spidevBUS.DEVICE} and drive chip select from a GPIO.
     *
     * <p>The kernel's chip select is disabled ({@code SPI_NO_CS}) and {@code csPin} is driven
     * high immediately. This enables the {@link SPIExtensions} operations that need CS control
     * ({@code idleClocks}, {@code select}/{@code deselect}), as SD cards require.
     *
     * @param busNum      SPI bus number
     * @param deviceNum   chip-select line on the bus (unused by the kernel once {@code SPI_NO_CS} is set)
     * @param mode        SPI mode 0..3
     * @param maxSpeedHz  clock frequency in Hz
     * @param csPin       output wired to the device's CS
     * @throws IOException if the device cannot be opened or configured
     */
    public SPIConnection(int busNum, int deviceNum, int mode, int maxSpeedHz, OutputPin csPin) throws IOException {
        this(busNum, deviceNum, mode, maxSpeedHz, 0x80, null, csPin);
    }

    private SPIConnection(int busNum, int deviceNum, int mode, int maxSpeedHz,
                          int readBit, Integer multiByteBit, OutputPin csPin) throws IOException {
        if (mode < 0 || mode > 3) {
            throw new IOException("SPI mode must be 0..3 (got " + mode + ")");
        }
        this._mode         = mode;
        this._speedHz       = maxSpeedHz;
        this._readBit       = readBit;
        this._multiByteBit  = multiByteBit;
        this._cs            = csPin;
        this._path          = "/dev/spidev" + busNum + "." + deviceNum;
        this._fd            = openDevice(busNum, deviceNum, mode | (csPin != null ? SPI_NO_CS : 0), maxSpeedHz);
        if (csPin != null) csPin.set(true);
    }

    /** Open with an explicit mode/clock, default register-addressing convention (readBit 0x80, no multi-byte bit). */
    public SPIConnection(int busNum, int deviceNum, int mode, int maxSpeedHz) throws IOException {
        this(busNum, deviceNum, mode, maxSpeedHz, 0x80, null);
    }

    /** Open with default mode 0 and 1 MHz clock. */
    public SPIConnection(int busNum, int deviceNum) throws IOException {
        this(busNum, deviceNum, 0, 1_000_000);
    }

    /**
     * Read {@code length} bytes starting at register {@code reg}, building the SPI command byte.
     */
    @Override
    public byte[] read(int reg, int length) throws IOException {
        int cmd = reg | _readBit;
        if (length > 1 && _multiByteBit != null) cmd |= _multiByteBit;
        return writeRead(new byte[]{(byte) cmd}, length);
    }

    /**
     * Write {@code data} to register {@code reg}, building the SPI command byte.
     */
    @Override
    public void write(int reg, byte[] data) throws IOException {
        int cmd = (reg & ~_readBit) | ((data.length > 1 && _multiByteBit != null) ? _multiByteBit : 0);
        byte[] payload = new byte[data.length + 1];
        payload[0] = (byte) cmd;
        System.arraycopy(data, 0, payload, 1, data.length);
        write(payload);
    }

    private static int openDevice(int busNum, int deviceNum, int mode, int maxSpeedHz) throws IOException {
        String devPath = "/dev/spidev" + busNum + "." + deviceNum;
        int fd = -1;
        try (var arena = Arena.ofConfined()) {
            var cap = Libc.capture(arena);
            fd = (int) Libc.OPEN.invoke(cap, arena.allocateFrom(devPath), O_RDWR);
            if (fd < 0) throw Libc.error("open(" + devPath + ")", cap);

            var u8  = arena.allocate(ValueLayout.JAVA_BYTE);
            var u32 = arena.allocate(ValueLayout.JAVA_INT);

            u8.set(ValueLayout.JAVA_BYTE, 0, (byte) mode);
            int rc = (int) Libc.IOCTL_PTR.invoke(cap, fd, SPI_IOC_WR_MODE, u8);
            if (rc < 0) throw Libc.error("SPI_IOC_WR_MODE ioctl(" + devPath + ")", cap);

            u32.set(ValueLayout.JAVA_INT, 0, maxSpeedHz);
            rc = (int) Libc.IOCTL_PTR.invoke(cap, fd, 0x40046b04L /* SPI_IOC_WR_MAX_SPEED_HZ */, u32);
            if (rc < 0) throw Libc.error("SPI_IOC_WR_MAX_SPEED_HZ ioctl(" + devPath + ")", cap);

            return fd;
        } catch (IOException e) {
            Libc.closeQuietly(fd);
            throw e;
        } catch (Throwable t) {
            Libc.closeQuietly(fd);
            throw new IOException(t);
        }
    }

    /** @return the configured SPI mode (0–3). */
    public int getMode()    { return _mode; }

    /** @return the configured clock frequency in Hz. */
    public int getSpeedHz() { return _speedHz; }

    @Override public void enable()  { /* always enabled */ }
    @Override public void disable() { /* no-op; per-AGENTS, default behaviour is no gate */ }
    @Override public boolean isEnabled() { return true; }
    @Override public InputPin  intPin() { return null; }
    @Override public OutputPin enPin()  { return null; }

    /**
     * Send bytes to the device.
     *
     * @param data bytes to send
     * @throws IOException on SPI error
     */
    private void csLow() {
        if (_cs != null && !_held) _cs.set(false);
    }

    private void csHigh() {
        if (_cs != null && !_held) _cs.set(true);
    }

    /** One full-duplex transfer of {@code tx.length} bytes; returns the received bytes. */
    private byte[] transfer(byte[] tx) throws IOException {
        return transfer(tx, 0, tx.length, true);
    }

    /** As {@link #transfer(byte[])} over part of {@code tx}; returns {@code null} unless {@code wantRx}. */
    private byte[] transfer(byte[] tx, int offset, int total, boolean wantRx) throws IOException {
        try (var arena = Arena.ofConfined()) {
            var cap = Libc.capture(arena);
            var txBuf = arena.allocate(Math.max(total, 1));
            var rxBuf = arena.allocate(Math.max(total, 1));
            txBuf.copyFrom(MemorySegment.ofArray(tx).asSlice(offset, total));
            var xfer = arena.allocate(SPI_IOC_XFER_SIZE);
            xfer.set(ValueLayout.JAVA_LONG, 0, txBuf.address());   // tx_buf
            xfer.set(ValueLayout.JAVA_LONG, 8, rxBuf.address());   // rx_buf
            xfer.set(ValueLayout.JAVA_INT,  16, total);            // len
            xfer.set(ValueLayout.JAVA_INT,  20, _speedHz);         // speed_hz
            csLow();
            try {
                int rc = (int) Libc.IOCTL_PTR.invoke(cap, _fd, SPI_IOC_MESSAGE_1, xfer);
                if (rc < 0) throw Libc.error("SPI_IOC_MESSAGE ioctl(" + _path + ")", cap);
                if (rc != total) throw Libc.shortTransfer("SPI_IOC_MESSAGE ioctl(" + _path + ")", rc, total);
            } finally {
                csHigh();
            }
            return wantRx ? rxBuf.toArray(ValueLayout.JAVA_BYTE) : null;
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException(t);
        }
    }

    private static byte[] ones(int n) {
        byte[] b = new byte[n];
        java.util.Arrays.fill(b, (byte) 0xFF);   // MOSI idles high (SD cards read other levels as commands)
        return b;
    }

    @Override
    public void write(byte[] data) throws IOException {
        if (data == null || data.length == 0) return;
        transfer(data, 0, data.length, false);
    }

    /**
     * Send part of a buffer to the device without copying it on the Java side.
     *
     * @param data   buffer
     * @param offset first byte to send
     * @param length number of bytes to send
     * @throws IOException on SPI error
     */
    public void write(byte[] data, int offset, int length) throws IOException {
        java.util.Objects.checkFromIndexSize(offset, length, data.length);
        if (length == 0) return;
        transfer(data, offset, length, false);
    }

    @Override
    public byte[] read(int n) throws IOException {
        if (n == 0) return new byte[0];
        byte[] full = transfer(ones(n));
        return java.util.Arrays.copyOf(full, n);
    }

    @Override
    public byte[] writeRead(byte[] data, int n) throws IOException {
        int cmdLen = data == null ? 0 : data.length;
        byte[] tx = ones(cmdLen + n);
        if (cmdLen > 0) System.arraycopy(data, 0, tx, 0, cmdLen);
        byte[] full = transfer(tx);
        byte[] resp = new byte[n];
        System.arraycopy(full, cmdLen, resp, 0, n);
        return resp;
    }

    @Override
    public void readInto(byte[] buf) throws IOException {
        if (buf.length == 0) return;
        System.arraycopy(transfer(ones(buf.length)), 0, buf, 0, buf.length);
    }

    @Override
    public void idleClocks(int n) throws IOException {
        if (_cs == null) throw new UnsupportedOperationException("idleClocks needs a GPIO chip select (SPI_NO_CS)");
        _cs.set(true);
        boolean held = _held;
        _held = true;                       // make csLow()/csHigh() no-ops: CS stays high for these clocks
        try {
            transfer(ones((n + 7) / 8));
        } finally {
            _held = held;
        }
        if (held) _cs.set(false);
    }

    @Override
    public void setSpeed(int hz) throws IOException {
        try (var arena = Arena.ofConfined()) {
            var cap = Libc.capture(arena);
            var u32 = arena.allocate(ValueLayout.JAVA_INT);
            u32.set(ValueLayout.JAVA_INT, 0, hz);
            int rc = (int) Libc.IOCTL_PTR.invoke(cap, _fd, 0x40046b04L /* SPI_IOC_WR_MAX_SPEED_HZ */, u32);
            if (rc < 0) throw Libc.error("SPI_IOC_WR_MAX_SPEED_HZ ioctl(" + _path + ")", cap);
            _speedHz = hz;
        } catch (IOException e) {
            throw e;
        } catch (Throwable t) {
            throw new IOException(t);
        }
    }

    @Override
    public void select() throws IOException {
        if (_cs == null) throw new UnsupportedOperationException("select needs a GPIO chip select (SPI_NO_CS)");
        _cs.set(false);
        _held = true;
    }

    @Override
    public void deselect() throws IOException {
        _held = false;
        if (_cs != null) _cs.set(true);
    }

    @Override
    public void close() throws IOException {
        Libc.close(_fd, _path);
    }
}
