#include <cstdio>
#include <cstdint>
#include <cmath>
#include <vector>
#include "I2CConnectionMock.h"
#include "TEA5767.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// Bit constants mirrored from cpp/src/chips/comms/TEA5767.h (protected there,
// re-declared here to build expected values).
static const uint8_t MUTE = 0x80, SM = 0x40;
static const uint8_t SUD = 0x80, MS = 0x08, MR = 0x04, ML = 0x02;
static const uint8_t STBY = 0x40, BL = 0x20, SMUTE = 0x08, HCC = 0x04, SNC = 0x02;
static const uint8_t PLLREF = 0x80, DTC = 0x40;
static const uint8_t RF = 0x80, BLF = 0x40, STEREO = 0x80;

typedef std::vector<uint8_t> Bytes;

// Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
static const Bytes INIT = {0x2F, 0xCA, 0x50, 0x1E, 0x00};
static const Bytes INIT_UP = {0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00};

static Bytes status(uint16_t pll, bool rf = true, bool blf = false, bool stereo = false,
                    uint8_t if_count = 0x37, uint8_t level = 0) {
    return Bytes{static_cast<uint8_t>((rf ? RF : 0) | (blf ? BLF : 0) | ((pll >> 8) & 0x3F)),
                 static_cast<uint8_t>(pll & 0xFF),
                 static_cast<uint8_t>((stereo ? STEREO : 0) | if_count),
                 static_cast<uint8_t>(level << 4), 0x00};
}

static Bytes with_pll(Bytes w, uint16_t pll) {
    w[0] = static_cast<uint8_t>((w[0] & 0xC0) | (pll >> 8));
    w[1] = static_cast<uint8_t>(pll & 0xFF);
    return w;
}

static bool near(float a, float b) { return std::fabs(a - b) < 1e-4f; }

struct Fixture {
    I2CConnectionMock conn;
    TEA5767Full* fm;
    Fixture() {
        conn.queueRead(status(0x2FCA));
        fm = new TEA5767Full(conn);
    }
    ~Fixture() { delete fm; }
    const Bytes& last() { return conn.writes().back(); }
};

int main() {
    {
        Fixture f;
        check_true(f.conn.writes().size() == 1 && f.conn.writes()[0] == INIT, "init_writes_defaults");
        f.conn.queueRead(status(0x2FCA));
        check_true(near(f.fm->frequency(), 100.0f), "frequency_100");
        f.conn.queueRead(status(12369));  // 101.1 MHz
        check_true(near(f.fm->frequency(), 101.1f), "frequency_101_1");
    }
    {
        Fixture f;
        f.conn.queueRead(status(10709));
        check_true(f.fm->set_frequency(87.5f), "set_frequency_ok");
        check_true(f.last() == with_pll(INIT, 10709), "set_frequency_87_5");
        size_t n = f.conn.writes().size();
        check_true(!f.fm->set_frequency(110.0f) && f.conn.writes().size() == n, "set_frequency_range");
    }
    {
        Fixture f;
        f.fm->mute(true);
        check_true(f.last() == Bytes({0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00}), "mute_true");
        f.fm->mute(false);
        check_true(f.last() == INIT, "mute_false");
    }
    {
        Fixture f;
        f.conn.queueRead(status(12369));
        f.conn.queueRead(status(12369));
        float freq = 0.0f;
        bool ok = f.fm->seek(true, freq);
        uint16_t start = 12247;  // 100.1 MHz
        Bytes search = {static_cast<uint8_t>(SM | MUTE | (start >> 8)), static_cast<uint8_t>(start & 0xFF),
                        SUD | 0x50, 0x1E, 0x00};
        check_true(f.conn.writes()[1] == search, "seek_search_write");
        check_true(f.conn.writes()[2] == with_pll(INIT_UP, 12369), "seek_clears_sm");
        check_true(ok && near(freq, 101.1f), "seek_result");
    }
    {
        Fixture f;
        f.conn.queueRead(status(12369));
        f.conn.queueRead(status(12369));
        float freq;
        f.fm->seek(false, freq);
        uint16_t start = 12222;  // 99.9 MHz
        Bytes search = {static_cast<uint8_t>(SM | MUTE | (start >> 8)), static_cast<uint8_t>(start & 0xFF),
                        0x50, 0x1E, 0x00};
        check_true(f.conn.writes()[1] == search, "seek_down_write");
    }
    {
        Fixture f;
        f.conn.queueRead(status(13211, true, true));  // stopped at 108 MHz
        f.conn.queueRead(status(0x2FCA));
        float freq = -1.0f;
        bool ok = f.fm->seek(true, freq);
        check_true(!ok && freq == -1.0f, "seek_band_limit_false");
        check_true(f.last() == INIT_UP, "seek_band_limit_retunes");
    }
    {
        Fixture f;
        f.fm->mute(true);
        f.conn.queueRead(status(12369));
        f.conn.queueRead(status(12369));
        float freq;
        f.fm->seek(true, freq);
        check_true((f.last()[0] & MUTE) != 0, "seek_keeps_mute");
    }
    {
        Fixture f;
        f.conn.queueRead(status(8018));
        check_true(f.fm->configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_13M, true,
                                   TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID), "configure_ok");
        check_true(f.last() == Bytes({8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, 0x00}), "configure_13m");
        f.conn.queueRead(status(8018));
        check_true(near(f.fm->frequency(), 100.0f), "frequency_13m");
    }
    {
        Fixture f;
        f.conn.queueRead(status(8018));
        f.fm->configure(TEA5767Full::BAND_US_EUROPE, TEA5767Full::CLOCK_6M5, true,
                        TEA5767Full::DE_EMPHASIS_50US, TEA5767Full::SSL_MID);
        check_true(f.last() == Bytes({8018 >> 8, 8018 & 0xFF, 0x50, 0x0E, PLLREF}), "configure_6m5");
    }
    {
        Fixture f;
        f.conn.queueRead(status(12180));
        f.fm->configure(TEA5767Full::BAND_JAPAN, TEA5767Full::CLOCK_32K, false,
                        TEA5767Full::DE_EMPHASIS_75US, TEA5767Full::SSL_HIGH);
        check_true(f.last() == Bytes({12180 >> 8, 12180 & 0xFF, 0x60, 0x1E | BL, DTC}), "configure_low_side");
        f.conn.queueRead(status(12180));
        check_true(near(f.fm->frequency(), 100.0f), "frequency_low_side");
        size_t n = f.conn.writes().size();
        check_true(!f.fm->configure(0, 0, true, 0, 0) && f.conn.writes().size() == n, "configure_ssl_range");
    }
    {
        Fixture f;
        Bytes w = INIT;
        f.fm->set_mono(true);
        w[2] |= MS;
        check_true(f.last() == w, "set_mono");
        f.fm->set_channel_mute(true, false);
        w[2] |= ML;
        check_true(f.last() == w, "set_channel_mute_left");
        f.fm->set_channel_mute(false, true);
        w[2] = static_cast<uint8_t>((w[2] & ~ML) | MR);
        check_true(f.last() == w, "set_channel_mute_right");
        f.fm->set_soft_mute(false);
        w[3] &= static_cast<uint8_t>(~SMUTE);
        check_true(f.last() == w, "set_soft_mute");
        f.fm->set_high_cut_control(false);
        w[3] &= static_cast<uint8_t>(~HCC);
        check_true(f.last() == w, "set_high_cut_control");
        f.fm->set_stereo_noise_cancel(false);
        w[3] &= static_cast<uint8_t>(~SNC);
        check_true(f.last() == w, "set_stereo_noise_cancel");
    }
    {
        Fixture f;
        check_true(f.fm->set_port(1, true), "set_port_1_ok");
        check_true(f.last() == Bytes({0x2F, 0xCA, 0x51, 0x1E, 0x00}), "set_port_1");
        f.fm->set_port(2, true);
        check_true(f.last() == Bytes({0x2F, 0xCA, 0x51, 0x9E, 0x00}), "set_port_2");
        f.fm->set_search_indicator(true);
        check_true(f.last() == Bytes({0x2F, 0xCA, 0x51, 0x9F, 0x00}), "set_search_indicator");
        check_true(!f.fm->set_port(3, true), "set_port_range");
    }
    {
        Fixture f;
        f.fm->standby(true);
        check_true(f.last() == Bytes({0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00}), "standby_on");
        f.conn.queueRead(status(0x2FCA));
        f.fm->standby(false);
        check_true(f.last() == INIT, "standby_off");
    }
    {
        Fixture f;
        f.conn.queueRead(status(0x2FCA, true));
        check_true(f.fm->is_ready(), "is_ready");
        f.conn.queueRead(status(0x2FCA, false));
        check_true(!f.fm->is_ready(), "is_ready_false");
        f.conn.queueRead(status(0x2FCA, true, true));
        check_true(f.fm->band_limit_reached(), "band_limit_reached");
        f.conn.queueRead(status(0x2FCA, true, false, true));
        check_true(f.fm->is_stereo(), "is_stereo");
        f.conn.queueRead(status(0x2FCA, true, false, false, 0x37, 11));
        check_true(f.fm->signal_level() == 11, "signal_level");
        f.conn.queueRead(status(0x2FCA, true, false, false, 0x36));
        check_true(f.fm->if_counter() == 0x36, "if_counter");
        f.conn.queueRead(status(12369, true, false, true, 0x38, 9));
        TEA5767Status s = f.fm->read_status();
        check_true(near(s.frequency_mhz, 101.1f) && s.ready && !s.band_limit && s.stereo &&
                   s.signal_level == 9 && s.if_counter == 0x38, "read_status");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
