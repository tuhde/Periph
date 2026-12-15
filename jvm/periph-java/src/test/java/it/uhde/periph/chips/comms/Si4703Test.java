package it.uhde.periph.chips.comms;

import it.uhde.periph.connection.Connection;
import it.uhde.periph.connection.InputPin;
import it.uhde.periph.connection.OutputPin;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class Si4703Test {

    /** Simulated Si4702/03: no register pointer, writes start at 0x02, reads at 0x0A. */
    static class Sim implements Connection {
        final int[] r = new int[16];
        final List<byte[]> writes = new ArrayList<>();
        int seekTarget = 0x0A0;

        Sim(int dev, int deviceId) {
            r[0] = deviceId;
            r[1] = dev << 6;
            r[7] = 0x0100;
        }

        @Override public void write(byte[] data) {
            writes.add(data.clone());
            for (int i = 0; i < data.length / 2; i++) {
                int idx = 2 + i;
                int old = r[idx];
                r[idx] = ((data[2 * i] & 0xFF) << 8) | (data[2 * i + 1] & 0xFF);
                if (idx == 3) {
                    if ((r[3] & 0x8000) != 0 && (old & 0x8000) == 0) {
                        r[11] = r[3] & 0x3FF;
                        r[10] |= 0x4000;
                    } else if ((r[3] & 0x8000) == 0) {
                        r[10] &= ~0x4000;
                    }
                }
                if (idx == 2) {
                    if ((r[2] & 0x0100) != 0 && (old & 0x0100) == 0) {
                        r[11] = seekTarget & 0x3FF;
                        r[10] |= 0x4000;
                        if (seekTarget == 0xFFFF) r[10] |= 0x2000;
                    } else if ((r[2] & 0x0100) == 0) {
                        r[10] &= ~(0x4000 | 0x2000);
                    }
                }
            }
        }

        @Override public byte[] read(int n) {
            byte[] out = new byte[n];
            int idx = 0x0A;
            for (int i = 0; i < n / 2; i++) {
                out[2 * i] = (byte) (r[idx] >> 8);
                out[2 * i + 1] = (byte) r[idx];
                idx = (idx + 1) & 0x0F;
            }
            return out;
        }

        @Override public byte[] writeRead(byte[] data, int n) { return new byte[n]; }
        @Override public void enable() { }
        @Override public void disable() { }
        @Override public boolean isEnabled() { return true; }
        @Override public InputPin intPin() { return null; }
        @Override public OutputPin enPin() { return null; }
        @Override public void close() { }
    }

    private static Si4703Full chip(Sim sim) throws IOException {
        return new Si4703Full(sim, 100.0, 8, false);
    }

    @Test
    void init() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = chip(sim);
        assertEquals(0x4001, sim.r[2] & 0x4001);
        assertTrue((sim.r[2] & 0x0400) != 0);
        assertTrue((sim.r[4] & 0x0800) != 0);
        assertEquals((0x19 << 8) | 0x10 | 8, sim.r[5]);
        assertEquals(0x48, sim.r[6]);
        assertEquals(125, sim.r[3] & 0x3FF);
        assertEquals(0x0100, sim.r[7]);
        for (byte[] w : sim.writes) assertTrue(w.length <= 10, "write reaches register 0x07");
        assertArrayEquals(new int[] {9, 0, 0}, fm.partInfo());
        assertTrue(fm.hasRds());
    }

    @Test
    void notFoundAndSi4702() throws IOException {
        assertThrows(IOException.class, () -> new Si4703Minimal(new Sim(9, 0x1234)));
        Si4703Full fm = chip(new Sim(1, 0x1242));
        assertFalse(fm.hasRds());
        assertThrows(UnsupportedOperationException.class, () -> fm.enableRds(true));
    }

    @Test
    void crystal() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = new Si4703Full(sim, 100.0, 8, true);
        assertEquals(0x8100, sim.r[7]);
        assertEquals(12, sim.writes.get(0).length);
        assertThrows(IllegalArgumentException.class, () -> fm.setGpio(3, Si4703Minimal.GPIO_LOW));
    }

    @Test
    void tuneVolumeMuteSeek() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = chip(sim);
        fm.setFrequency(97.5);
        assertEquals(100, sim.r[3] & 0x3FF);
        assertEquals(97.5, fm.frequency(), 0.001);
        assertThrows(IllegalArgumentException.class, () -> fm.setFrequency(80.0));
        fm.setVolume(15);
        assertEquals(15, sim.r[5] & 0xF);
        assertThrows(IllegalArgumentException.class, () -> fm.setVolume(16));
        fm.mute(true);
        assertEquals(0, sim.r[2] & 0x4000);
        fm.mute(false);
        assertEquals(0x4000, sim.r[2] & 0x4000);
        Double f = fm.seek(true);
        assertNotNull(f);
        assertEquals(103.5, f, 0.001);
        assertEquals(0, sim.r[2] & 0x0100);
        assertNotEquals(0, sim.r[2] & 0x0200);
        sim.seekTarget = 0xFFFF;
        assertNull(fm.seek(false));
        assertEquals(0, sim.r[2] & 0x0200);
    }

    @Test
    void configuration() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = chip(sim);
        fm.configure(Si4703Minimal.BAND_JAPAN, Si4703Minimal.SPACE_50K, 75, true);
        assertEquals(2, (sim.r[5] >> 6) & 3);
        assertEquals(2, (sim.r[5] >> 4) & 3);
        assertEquals(0, sim.r[4] & 0x0800);
        assertEquals(0, sim.r[2] & 0x0400);
        assertEquals(90.0, fm.frequency(), 0.001);
        assertThrows(IllegalArgumentException.class, () -> fm.configure(3, 0, 50, false));
        fm.configureSeek(30, 5, 10);
        assertEquals(30, sim.r[5] >> 8);
        assertEquals(0x5A, sim.r[6] & 0xFF);
        fm.setMono(true);
        fm.setSoftmute(false, 2, 3);
        assertNotEquals(0, sim.r[2] & 0x2000);
        assertNotEquals(0, sim.r[2] & 0x8000);
        assertEquals(0xB, sim.r[6] >> 12);
        fm.setExtendedVolumeRange(true);
        fm.setStereoBlend(2);
        fm.setAgc(false);
        assertNotEquals(0, sim.r[6] & 0x0100);
        assertEquals(2, (sim.r[4] >> 6) & 3);
        assertNotEquals(0, sim.r[4] & 0x0400);
        fm.setGpio(1, Si4703Minimal.GPIO_HIGH);
        fm.setGpio(2, Si4703Minimal.GPIO_FUNCTION);
        fm.setGpio(3, Si4703Minimal.GPIO_LOW);
        assertEquals(0x27, sim.r[4] & 0x3F);
        assertThrows(IllegalArgumentException.class, () -> fm.setGpio(1, Si4703Minimal.GPIO_FUNCTION));
    }

    @Test
    void statusAndRds() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = chip(sim);
        sim.r[10] = 0x1000 | 0x0100 | 50;
        assertEquals(50, fm.signalStrength());
        assertTrue(fm.isStereo());
        assertFalse(fm.isStation());
        sim.r[10] = 0x0100 | 50;
        assertTrue(fm.isStation());
        sim.r[10] = 0x0100 | 10;
        assertFalse(fm.isStation());

        fm.enableRds(true);
        assertNotEquals(0, sim.r[4] & 0x1000);
        assertNotEquals(0, sim.r[2] & 0x0800);
        sim.r[10] = 0x8000 | 0x0800;
        assertTrue(fm.rdsReady());
        assertTrue(fm.rdsSynchronized());
        sim.r[12] = 0x1111; sim.r[13] = 0x2222; sim.r[14] = 0x3333; sim.r[15] = 0x4444;
        sim.r[11] = 0;
        assertArrayEquals(new int[] {0x1111, 0x2222, 0x3333, 0x4444}, fm.readRdsGroup());
        sim.r[11] = 3 << 14;
        assertNull(fm.readRdsGroup());
        sim.r[11] = 1 << 14;
        assertNotNull(fm.readRdsGroup(1));
        assertNull(fm.readRdsGroup(0));
        sim.r[10] = 0;
        assertNull(fm.readRdsGroup());
    }

    @Test
    void standbyAndInterrupt() throws IOException {
        Sim sim = new Sim(9, 0x1242);
        Si4703Full fm = chip(sim);
        fm.mute(true);
        fm.enableRds(true);
        fm.standby(true, true);
        assertEquals(0, sim.r[4] & 0x1000);
        assertNotEquals(0, sim.r[7] & 0x4000);
        assertThrows(IllegalStateException.class, () -> fm.setFrequency(100.0));
        sim.r[2] = 0;
        fm.standby(false, false);
        assertEquals(0, sim.r[7] & 0x4000);
        assertEquals(0x0001, sim.r[2] & 0x4001);
        assertNotEquals(0, sim.r[4] & 0x1000);
        assertEquals(125, sim.r[3] & 0x3FF);

        fm.enableInterrupt(Si4703Minimal.SOURCE_SEEK_TUNE_COMPLETE | Si4703Minimal.SOURCE_RDS_READY);
        assertEquals(0xC000, sim.r[4] & 0xC000);
        assertEquals(1, (sim.r[4] >> 2) & 3);
        fm.disableInterrupt(Si4703Minimal.SOURCE_RDS_READY);
        assertEquals(1, (sim.r[4] >> 2) & 3);
        fm.disableInterrupt(Si4703Minimal.SOURCE_SEEK_TUNE_COMPLETE);
        assertEquals(0, (sim.r[4] >> 2) & 3);
        sim.r[10] = 0xC000;
        assertEquals(3, fm.pollInterrupt());
    }

    @Test
    void reset2wire() {
        List<String> log = new ArrayList<>();
        OutputPin rst = pin(log, "rst");
        OutputPin sdio = pin(log, "sdio");
        Si4703Minimal.reset2wire(rst, sdio);
        assertEquals(List.of("sdioL", "rstL", "rstH"), log);
        log.clear();
        Si4703Minimal.reset2wire(rst, null);
        assertEquals(List.of("rstL", "rstH"), log);
    }

    private static OutputPin pin(List<String> log, String name) {
        return new OutputPin() {
            @Override public void set(boolean high) { log.add(name + (high ? "H" : "L")); }
            @Override public void close() { }
        };
    }
}
