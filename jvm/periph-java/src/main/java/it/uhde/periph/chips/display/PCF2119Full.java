package it.uhde.periph.chips.display;

import it.uhde.periph.connection.Connection;

import java.io.IOException;

/**
 * PCF2119x / PCF2113x — character LCD controller/driver with icons (full driver).
 *
 * <p>Extends {@link PCF2119Minimal} with the display layouts, display control (on/off, cursor,
 * blink, entry mode, shifts), the LCD voltage generator (character and icon voltage, stages,
 * temperature coefficient), 160 / 120 icons with blink, mirroring, 16 user characters (CGRAM),
 * raw character writes, re-initialisation and the optional busy-flag read-back.
 *
 * <p>Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
 * phase of the icons; {@link #createChar} on these codes overwrites icons.
 */
public class PCF2119Full extends PCF2119Minimal {

    /** Busy flag and address counter returned by {@link #readBusy()}. */
    public record BusyStatus(boolean busy, int address) { }

    /**
     * Construct the driver (PCF2119x, character set A, generator off) and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
     * @throws IOException on I2C error
     */
    public PCF2119Full(Connection connection) throws IOException {
        super(connection);
    }

    /**
     * Construct the driver for a chip variant and initialise the chip.
     *
     * @param connection I2C connection bound to the PCF2119 address (400 kHz maximum)
     * @param variant    2119 or 2113
     * @param charset    character ROM of the type number: A, D, F, I, R, S (PCF2119) or A, D, E, W (PCF2113)
     * @param vlcd       internal LCD voltage in volts (2.2 .. 6.5), or 0 to leave the generator off
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException unknown variant, character set not available for the variant, or vlcd out of range
     */
    public PCF2119Full(Connection connection, int variant, String charset, double vlcd) throws IOException {
        super(connection, variant, charset, vlcd);
    }

    /**
     * Select the display layout (Function set); updates {@link #rows()} and {@link #columns()}.
     *
     * @param layout {@link #LAYOUT_2_LINES}, {@link #LAYOUT_1_LINE} or {@link #LAYOUT_1_LINE_MUX9}
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if the layout is invalid (nothing is sent)
     */
    public void configure(int layout) throws IOException {
        if (layout < LAYOUT_2_LINES || layout > LAYOUT_1_LINE_MUX9) {
            throw new IllegalArgumentException("layout must be one of the LAYOUT_* constants");
        }
        this.layout = layout;
        applyLayout();
        instr(functionByte(0), 40);
    }

    /**
     * Run the initialisation sequence again with the current layout and voltage settings.
     * Clears the text, the CGRAM and the icons.
     *
     * @throws IOException on I2C error
     */
    public void resetByInstruction() throws IOException {
        java.util.Arrays.fill(icons, 0);
        java.util.Arrays.fill(iblink, 0);
        initSequence();
    }

    private void setDisplayBit(int mask, boolean on) throws IOException {
        display = on ? (display | mask) : (display & ~mask);
        display = (display & 0x07) | CMD_DISPLAY;
        instr(display, 40);
    }

    /**
     * Turn the display on or off (the DDRAM content is kept; the voltage generator stops).
     *
     * @param on {@code true} = display on
     * @throws IOException on I2C error
     */
    public void display(boolean on) throws IOException {
        setDisplayBit(0x04, on);
    }

    /**
     * Show or hide the cursor (underline) and its blinking.
     *
     * @param on    cursor on
     * @param blink blink on
     * @throws IOException on I2C error
     */
    public void cursor(boolean on, boolean blink) throws IOException {
        setDisplayBit(0x02, on);
        setDisplayBit(0x01, blink);
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     *
     * @param increment {@code true} = address + 1 after a write, {@code false} = address - 1
     * @param shift     {@code true} = shift the display on every write
     * @throws IOException on I2C error
     */
    public void setEntryMode(boolean increment, boolean shift) throws IOException {
        entry = CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
        instr(entry, 40);
    }

    /**
     * Shift the whole display one position (the cursor follows).
     *
     * @param right {@code true} = right, {@code false} = left
     * @throws IOException on I2C error
     */
    public void shiftDisplay(boolean right) throws IOException {
        instr(CMD_SHIFT | 0x08 | (right ? 0x04 : 0), 40);
    }

    /**
     * Shift the cursor one position.
     *
     * @param right {@code true} = right, {@code false} = left
     * @throws IOException on I2C error
     */
    public void shiftCursor(boolean right) throws IOException {
        ddram = (ddram + (right ? 1 : -1)) & 0x7F;
        instr(CMD_SHIFT | (right ? 0x04 : 0), 40);
    }

    /** Instruction(s) of the extended table: Function set H = 1, the instructions, Function set H = 0. */
    private void ext(int... instructions) throws IOException {
        instr(functionByte(1), 40);
        for (int b : instructions) instr(b, 40);
        instr(functionByte(0), 40);
    }

    /**
     * Set the LCD voltage VA of the character mode.
     *
     * @param volts 2.2 .. 6.5 V (never above 6.5 V), or 0 to switch the generator off (external VLCD supply)
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code volts} is out of range (nothing is sent)
     */
    public void setVlcd(double volts) throws IOException {
        va = volts == 0 ? 0 : vlcdCode(volts);
        ext(0x80 | va);
    }

    /**
     * Set the LCD voltage VB used in the icon mode.
     *
     * @param volts 2.2 .. 6.5 V, or 0 for generator off
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code volts} is out of range (nothing is sent)
     */
    public void setIconVlcd(double volts) throws IOException {
        vb = volts == 0 ? 0 : vlcdCode(volts);
        ext(0xC0 | vb);
    }

    /**
     * Set the number of stages of the high-voltage generator.
     *
     * @param stages 2, 3 or 4 (reset value 4)
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code stages} is not 2, 3 or 4
     */
    public void setVoltageMultiplier(int stages) throws IOException {
        if (stages < 2 || stages > 4) {
            throw new IllegalArgumentException("stages must be 2, 3 or 4");
        }
        this.stages = stages;
        ext(0x40 | (stages - 2));
    }

    /**
     * Set the temperature coefficient of the LCD voltage.
     *
     * @param level 0..3 = -0.16, -0.18, -0.21, -0.24 %/K
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code level} is out of range
     */
    public void setTemperatureCoefficient(int level) throws IOException {
        if (level < 0 || level > 3) {
            throw new IllegalArgumentException("level must be 0..3");
        }
        tc = level;
        ext(0x10 | TC_CODE[level]);
    }

    /**
     * Mirror the display columns and/or rows (both = rotate by 180 degrees).
     *
     * @param mirrorColumns {@code true} = mirror the columns (P)
     * @param mirrorRows    {@code true} = mirror the rows (Q)
     * @throws IOException on I2C error
     */
    public void setOrientation(boolean mirrorColumns, boolean mirrorRows) throws IOException {
        dispCfg = (mirrorColumns ? 2 : 0) | (mirrorRows ? 1 : 0);
        ext(0x04 | dispCfg);
    }

    /**
     * Select the split-screen column connection (L bit).
     *
     * @param mirrored {@code true} = mirrored connection, {@code false} = standard
     * @throws IOException on I2C error
     */
    public void setScreen(boolean mirrored) throws IOException {
        screen = mirrored ? 1 : 0;
        ext(0x02 | screen);
    }

    /** Write {@code data} into the CGRAM from {@code address} (0..127) and restore the DDRAM address. */
    private void cgramWrite(int address, byte[] data) throws IOException {
        boolean fix = (entry & 3) != 2;
        if (fix) instr(0x06, 40);
        instr(CMD_DDRAM | (address & 0x40), 40);
        instr(CMD_CGRAM | (address & 0x3F), 40);
        data(data, 0, data.length);
        instr(CMD_DDRAM | ddram, 40);
        if (fix) instr(entry, 40);
    }

    private void writeOddPhase(int start, int count) throws IOException {
        byte[] buf = new byte[count];
        for (int i = 0; i < count; i++) {
            buf[i] = (byte) (icons[start + i] & ~iblink[start + i] & 0x1F);
        }
        cgramWrite(32 + start, buf);
    }

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     *
     * @param index character code 0..15 (0..3 / 4..7 double as icon patterns)
     * @param rows  8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed with the cursor
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code index} is out of range or {@code rows} does not have 8 entries
     */
    public void createChar(int index, int[] rows) throws IOException {
        if (index < 0 || index > 15) {
            throw new IllegalArgumentException("index must be 0..15");
        }
        if (rows.length != 8) {
            throw new IllegalArgumentException("rows must have 8 entries");
        }
        byte[] buf = new byte[8];
        for (int i = 0; i < 8; i++) buf[i] = (byte) (rows[i] & 0x1F);
        cgramWrite(index * 8, buf);
    }

    /**
     * Set the icon control bits IM, IB and DM. Switching the blink on writes the blink-phase icon
     * bytes. {@code direct = true} sets VLCD = VDD2 and must NOT be used with an external VLCD
     * supply.
     *
     * @param iconsOnly {@code true} = icon-only mode (MUX 1:2)
     * @param blink     {@code true} = icon blink enabled
     * @param direct    {@code true} = direct mode
     * @throws IOException on I2C error
     */
    public void setIconMode(boolean iconsOnly, boolean blink, boolean direct) throws IOException {
        boolean wasBlinking = (iconCtl & 2) != 0;
        iconCtl = (iconsOnly ? 4 : 0) | (blink ? 2 : 0) | (direct ? 1 : 0);
        ext(0x08 | iconCtl);
        if (blink && !wasBlinking) writeOddPhase(0, iaddr);
    }

    /**
     * Switch one icon on or off.
     *
     * @param index icon 0..159 (PCF2113: 0..119)
     * @param on    {@code true} = icon on
     * @param blink {@code true} = the icon blinks while the icon blink is enabled ({@link #setIconMode})
     * @throws IOException              on I2C error
     * @throws IllegalArgumentException if {@code index} is out of range
     */
    public void setIcon(int index, boolean on, boolean blink) throws IOException {
        if (index < 0 || index >= nicons) {
            throw new IllegalArgumentException("icon index out of range");
        }
        int a = index / 5;
        int bit = 1 << (4 - index % 5);
        if (on) icons[a] |= bit; else icons[a] &= ~bit;
        if (on && blink) iblink[a] |= bit; else iblink[a] &= ~bit;
        cgramWrite(a, new byte[]{(byte) icons[a]});
        if ((iconCtl & 2) != 0) writeOddPhase(a, 1);
    }

    /**
     * Switch all icons off.
     *
     * @throws IOException on I2C error
     */
    public void clearIcons() throws IOException {
        java.util.Arrays.fill(icons, 0);
        java.util.Arrays.fill(iblink, 0);
        cgramWrite(0, new byte[iaddr]);
        if ((iconCtl & 2) != 0) writeOddPhase(0, iaddr);
    }

    /**
     * Write raw character codes at the cursor (one data transaction per 96 codes).
     *
     * @param codes character codes (0..255)
     * @throws IOException on I2C error
     */
    public void writeChars(byte[] codes) throws IOException {
        data(codes, 0, codes.length);
        advance(codes.length);
    }

    /**
     * Read the busy flag and the address counter (needs a connection that can read): writes the
     * control byte {@code 0x00}, then reads one byte without releasing the bus.
     *
     * @return the busy flag and the 7-bit address counter
     * @throws IOException on I2C error
     */
    public BusyStatus readBusy() throws IOException {
        int value = connection.writeRead(new byte[]{0x00}, 1)[0] & 0xFF;
        return new BusyStatus((value & 0x80) != 0, value & 0x7F);
    }
}
