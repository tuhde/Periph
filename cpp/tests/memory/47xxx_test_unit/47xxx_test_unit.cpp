#include <stdio.h>
#include <string.h>
#include <algorithm>
#include "I2CConnectionMock.h"
#include "47XXX.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool last_write_is(const I2CConnectionMock& c, std::initializer_list<uint8_t> expect) {
    const auto& w = c.writes().back();
    return w.size() == expect.size() && std::equal(w.begin(), w.end(), expect.begin());
}

int main() {
    I2CConnectionMock sram(2);
    sram.setAddressWidth(2);
    I2CConnectionMock ctrl;
    EERAM47XXXFull ram(sram, 512, ctrl);
    check_true(sram.writes().empty() && ctrl.writes().empty(), "init_no_traffic");
    check_true(ram.size() == 512, "size_512");
    EERAM47XXXFull big(sram, 2048, ctrl);
    check_true(big.size() == 2048, "size_2048");
    EERAM47XXXMinimal bad(sram, 100);
    check_true(bad.read_byte(0x0200) == 0 && !bad.write_byte(0x0200, 1), "size_invalid_is_512");

    sram.setRegister(0x01FF, {0x42});
    check_true(ram.read_byte(0x01FF) == 0x42, "read_byte");
    check_true(last_write_is(sram, {0x01, 0xFF}), "read_byte_address_bytes");
    check_true(ram.write_byte(0x0010, 0x99), "write_byte_ok");
    check_true(sram.registers().at(0x0010) == 0x99, "write_byte");
    check_true(last_write_is(sram, {0x00, 0x10, 0x99}), "write_byte_frame");

    EERAM47XXXMinimal minimal(sram);
    check_true(minimal.read_byte(0x01FF) == 0x42, "minimal_class");
    size_t before = sram.writes().size();
    check_true(ram.read_byte(512) == 0, "read_byte_range");
    check_true(!ram.write_byte(512, 1), "write_byte_range");
    check_true(sram.writes().size() == before, "range_no_traffic");
    check_true(big.write_byte(0x07FF, 5) && sram.registers().at(0x07FF) == 5, "write_byte_2048_last");

    // Chunking: 70 bytes at max_chunk=30 -> 30 + 30 + 10.
    check_true(ram.max_chunk() == 30, "max_chunk_default");
    uint8_t data[70];
    for (int i = 0; i < 70; i++) data[i] = (uint8_t)i;
    before = sram.writes().size();
    check_true(ram.write(0x0100, data, 70), "write_ok");
    const auto& ws = sram.writes();
    check_true(ws.size() - before == 3, "write_chunk_count");
    check_true(ws[before].size() == 32 && ws[before][0] == 0x01 && ws[before][1] == 0x00 &&
               ws[before][2] == 0 && ws[before][31] == 29, "write_chunk_0");
    check_true(ws[before + 2].size() == 12 && ws[before + 2][1] == 60 && ws[before + 2][11] == 69,
               "write_chunk_2");
    uint8_t back[70];
    before = sram.writes().size();
    check_true(ram.read(0x0100, back, 70), "read_ok");
    check_true(memcmp(back, data, 70) == 0, "read_roundtrip");
    check_true(sram.writes().size() - before == 3, "read_chunk_count");
    ram.set_max_chunk(100);
    check_true(ram.max_chunk() == 32, "max_chunk_clamped");
    ram.set_max_chunk(30);

    check_true(ram.fill(0x0000, 65, 0xAB), "fill_ok");
    bool all = true;
    for (int i = 0; i < 65; i++) all = all && sram.registers().at(i) == 0xAB;
    check_true(all, "fill");
    check_true(sram.registers().find(65) == sram.registers().end(), "fill_end");

    uint8_t two[2] = {1, 2};
    check_true(ram.write(0x01FE, two, 2), "write_last_bytes");
    check_true(!ram.write(0x01FF, two, 2), "write_wrap_rejected");
    uint8_t buf[0x20];
    check_true(!ram.read(0x01F0, buf, 0x20), "read_wrap_rejected");
    check_true(!ram.fill(0x01FF, 2), "fill_wrap_rejected");
    check_true(ram.read(0x0000, buf, 0), "read_zero_length");

    // STATUS: AM=1, BP=5, ASE=1, EVENT=1.
    ctrl.setRegister(0x00, {(uint8_t)(0x80 | (5 << 2) | 0x02 | 0x01)});
    check_true(ram.read_status() == 0x97, "read_status");
    check_true(ram.array_modified(), "array_modified");
    check_true(ram.auto_store_enabled(), "auto_store_enabled");
    check_true(ram.event(), "event");
    check_true(ram.block_protect() == 5, "block_protect");

    ctrl.setRegister(0x00, {0x00});
    check_true(!ram.array_modified(), "am_clear");
    ctrl.clearWrites();
    ram.set_auto_store(true);
    check_true(last_write_is(ctrl, {0x00, 0x02}), "set_auto_store_on");
    check_true(ram.set_block_protect(3), "set_block_protect_ok");
    check_true(last_write_is(ctrl, {0x00, (uint8_t)(0x02 | (3 << 2))}), "set_bp_keeps_ase");
    ram.set_auto_store(false);
    check_true(last_write_is(ctrl, {0x00, (uint8_t)(3 << 2)}), "set_auto_store_off_keeps_bp");
    ctrl.setRegister(0x00, {(uint8_t)(0x80 | (3 << 2) | 0x02 | 0x01)});
    ram.clear_event();
    check_true(last_write_is(ctrl, {0x00, (uint8_t)((3 << 2) | 0x02)}), "clear_event");
    check_true(!ram.set_block_protect(8), "bp_invalid");
    ram.set_block_protect(0);
    check_true(last_write_is(ctrl, {0x00, 0x02}), "bp_zero");

    ctrl.clearWrites();
    ram.store();
    check_true(ctrl.writes().size() == 1 && last_write_is(ctrl, {0x55, 0x33}), "store");
    ram.recall();
    check_true(last_write_is(ctrl, {0x55, 0xDD}), "recall");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
