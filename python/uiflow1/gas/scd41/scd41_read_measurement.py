_periph_scd41_t = _periph_scd41.read_measurement()
_periph_scd41.m = {'co2_ppm': _periph_scd41_t[0], 'temperature_c': _periph_scd41_t[1], 'humidity_rh': _periph_scd41_t[2]}