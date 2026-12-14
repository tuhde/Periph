#include "UC1701.h"

bool UC1701FullCore::set_resistor_ratio(uint8_t ratio) {
    return _set_ratio_code(ratio);
}

bool UC1701FullCore::set_temp_compensation(float percent_per_c) {
    if (percent_per_c < -0.111f || percent_per_c > -0.049f) return false;
    const bool steep = percent_per_c < -0.109f;
    if (!steep && percent_per_c < -0.051f) return false;
    _apc0 = steep ? 0x90 : 0x10;
    _command2(CMD_APC0, _apc0);
    return true;
}

bool NT7534FullCore::set_resistor_ratio(uint8_t ratio) {
    return _set_ratio_code(ratio);
}

bool NT7534FullCore::set_n_line(uint8_t lines) {
    if (lines > 32) return false;
    _n_line = lines;
    if (lines) _command2(0x85, static_cast<uint8_t>(lines - 1));
    else       _command1(0x84);
    return true;
}
