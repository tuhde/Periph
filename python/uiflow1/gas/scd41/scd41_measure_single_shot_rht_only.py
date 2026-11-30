_periph_scd41_t = _periph_scd41.measure_single_shot_rht_only()
_periph_scd41.m = {'co2_ppm': 0.0, 'temperature_c': _periph_scd41_t[0], 'humidity_rh': _periph_scd41_t[1]}