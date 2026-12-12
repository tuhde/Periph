package it.uhde.periph.connection;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * In-memory fake {@link DisplayConn} for unit tests — no hardware, no bus.
 *
 * <p>Records every call in {@link #events()} in order, as strings:
 * {@code reset}, {@code command:<hex>:<hex bytes>}, {@code data:<hex bytes>},
 * {@code read:<n>}, {@code waitBusy:<activeHigh>:<timeoutMs>}, {@code delay:<ms>}, {@code delayUs:<us>},
 * {@code beginWrite:<hex>}, {@code endWrite}, {@code backlight:<on>}. {@code sendPixels} and {@code
 * sendFill} are recorded as one {@code data:} event holding the wire bytes.
 */
public class MockDisplayConnection implements DisplayConn {

    private final List<String> events = new ArrayList<>();
    private final List<int[]> commands = new ArrayList<>();
    private final List<byte[]> commandData = new ArrayList<>();
    private final List<Boolean> commandHeld = new ArrayList<>();
    private final List<Byte> readQueue = new ArrayList<>();
    private final WireMode wireMode;
    private boolean enabled = true;
    private boolean ready = true;
    private boolean busyHigh = false;
    private boolean writing = false;
    private boolean backlight = false;

    public MockDisplayConnection() { this(WireMode.SIMPLEX); }

    public MockDisplayConnection(WireMode wireMode) { this.wireMode = wireMode; }

    /** Set the {@link #waitBusy} result; {@code false} simulates a timeout. */
    public void setReady(boolean ready) { this.ready = ready; }

    /** Set the raw level {@link #busyLevel} returns. */
    public void setBusyHigh(boolean busyHigh) { this.busyHigh = busyHigh; }

    /** @return the last backlight level set */
    public boolean backlight() { return backlight; }

    /** Queue bytes that later {@link #readData} calls return, in order. */
    public void queueRead(byte... data) { for (byte b : data) readQueue.add(b); }

    /** @return every recorded call, in order */
    public List<String> events() { return events; }

    /** @return the command bytes sent, in order */
    public List<Integer> commands() {
        List<Integer> out = new ArrayList<>();
        for (int[] c : commands) out.add(c[0]);
        return out;
    }

    /** @return the parameter bytes of the {@code index}-th command */
    public byte[] commandData(int index) { return commandData.get(index); }

    /** @return whether the {@code index}-th command was sent with CS# hold requested */
    public boolean commandHeld(int index) { return commandHeld.get(index); }

    @Override public void enable()  { enabled = true; }
    @Override public void disable() { enabled = false; }
    @Override public boolean isEnabled() { return enabled; }

    @Override public void reset() { if (enabled) events.add("reset"); }
    @Override public void delay(long ms) { events.add("delay:" + ms); }
    @Override public void delayUs(long us) { events.add("delayUs:" + us); }
    @Override public boolean busyLevel() { return busyHigh; }

    @Override
    public boolean waitBusy(boolean busyActiveHigh, long timeoutMs) {
        events.add("waitBusy:" + busyActiveHigh + ":" + timeoutMs);
        return ready;
    }

    @Override
    public void sendCommand(int cmd, byte[] data) {
        if (!enabled) return;
        byte[] copy = data == null ? new byte[0] : data.clone();
        commands.add(new int[] {cmd & 0xFF});
        commandData.add(copy);
        commandHeld.add(false);
        events.add(String.format("command:%02x:%s", cmd & 0xFF, hex(copy)));
    }

    @Override
    public void sendCommand(int cmd, byte[] data, boolean holdCs) {
        if (!enabled) return;
        sendCommand(cmd, data);
        commandHeld.set(commandHeld.size() - 1, holdCs);
    }

    @Override
    public void sendData(byte[] data) {
        if (!enabled) return;
        events.add("data:" + hex(data));
    }

    @Override
    public void sendData(byte[] data, int offset, int length) {
        sendData(Arrays.copyOfRange(data, offset, offset + length));
    }

    @Override
    public void beginWrite(int cmd) {
        if (writing) throw new IllegalStateException("beginWrite() does not nest");
        if (!enabled) return;
        writing = true;
        events.add(String.format("beginWrite:%02x", cmd & 0xFF));
    }

    @Override
    public void endWrite() {
        if (!writing) return;
        writing = false;
        events.add("endWrite");
    }

    @Override
    public void sendPixels(byte[] data, int offset, int length, PixelFormat format) throws IOException {
        if (length % 2 != 0) throw new IllegalArgumentException("pixel data must have an even length");
        record(sink -> PixelEncoder.encode(
            i -> ((data[offset + 2 * i] & 0xFF) << 8) | (data[offset + 2 * i + 1] & 0xFF),
            length / 2, format, new byte[PixelEncoder.SCRATCH_SIZE], sink));
    }

    @Override
    public void sendPixels(short[] data, int offset, int count, PixelFormat format) throws IOException {
        record(sink -> PixelEncoder.encode(
            i -> data[offset + i] & 0xFFFF, count, format, new byte[PixelEncoder.SCRATCH_SIZE], sink));
    }

    @Override
    public void sendFill(int color, int count, PixelFormat format) throws IOException {
        record(sink -> PixelEncoder.fill(
            color & 0xFFFF, count, format, new byte[PixelEncoder.SCRATCH_SIZE], sink));
    }

    @Override
    public void setBacklight(boolean on) {
        if (!enabled) return;
        backlight = on;
        events.add("backlight:" + on);
    }

    private interface Block {
        void send(PixelEncoder.Sink sink) throws IOException;
    }

    private void record(Block block) throws IOException {
        if (!enabled) return;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        block.send((buf, length) -> out.write(buf, 0, length));
        if (out.size() > 0) events.add("data:" + hex(out.toByteArray()));
    }

    @Override
    public byte[] readData(int length) {
        if (wireMode == WireMode.SIMPLEX) {
            throw new UnsupportedOperationException("readData() is not available in SIMPLEX wire mode");
        }
        byte[] out = new byte[length];
        if (!enabled) return out;
        events.add("read:" + length);
        for (int i = 0; i < length && !readQueue.isEmpty(); i++) out[i] = readQueue.remove(0);
        return out;
    }

    @Override public void close() {}

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}
