// p = posisi terpusat (satuan tinggi kanvas). Mengembalikan posisi sumber yang dicuplik pada waktu t.
vec2 xf(vec2 p, float t) {
#if VARIANT == 1   // camera shake
    float f = t * P_speed * 14.0; float i = floor(f); float u = smoothstep(0.0, 1.0, fract(f));
    vec2 a = hash22(vec2(i, P_seed)) - 0.5, b = hash22(vec2(i + 1.0, P_seed)) - 0.5; vec2 o = mix(a, b, u);
    float r = mix(hash11(i + P_seed), hash11(i + 1.0 + P_seed), u) - 0.5;
    p = rot(r * P_amt * P_rot * 0.25) * p / (1.0 + P_amt * P_zoom * 0.25);
    return p + o * P_amt * 0.12;
#elif VARIANT == 2 // wiggle halus
    float s = t * P_speed * 2.0;
    vec2 o = vec2(fbm(vec2(s, 3.1)), fbm(vec2(s, 17.7))) - 0.47;
    float r = fbm(vec2(s * 0.8, 41.0)) - 0.47;
    return rot(r * P_amt * P_rot * 0.6) * p / (1.0 + P_amt * 0.08) + o * P_amt * 0.2;
#elif VARIANT == 3 // swing
    vec2 pv = (vec2(P_pivx, P_pivy) - 0.5) * asp();
    float a = sin(t * P_speed * 6.2831) * radians(P_amt * 45.0);
    return rot(a) * (p - pv) + pv;
#elif VARIANT == 4 // oscillate
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle)));
    float w = sin(t * P_speed * 6.2831);
    return (p + d * w * P_amt * 0.2) / (1.0 + w * P_zoom * P_amt * 0.2);
#elif VARIANT == 5 // zoom pulse
    float w = pow(1.0 - fract(t * P_speed), max(P_sharp, 0.5));
    return p / (1.0 + w * P_amt * 0.5);
#elif VARIANT == 6 // bounce
    float w = abs(sin(t * P_speed * 3.14159));
    float sq = (1.0 - smoothstep(0.0, 0.3, w)) * P_squash * P_amt * 0.3;
    vec2 q = p - vec2(0.0, 0.5); q /= vec2(1.0 + sq, 1.0 - sq); q += vec2(0.0, 0.5);
    return q + vec2(0.0, w * P_amt * 0.25);
#elif VARIANT == 7 // spin
    return rot(-radians(t * P_speed * 360.0) * P_amt) * p / (1.0 + P_zoom);
#elif VARIANT == 8 // heartbeat
    float f = fract(t * P_speed);
    float w = exp(-pow((f - 0.12) * 14.0, 2.0)) + 0.7 * exp(-pow((f - 0.34) * 14.0, 2.0));
    return p / (1.0 + w * P_amt * 0.22);
#elif VARIANT == 9 // flip 3D
    float a = sin(t * P_speed * 6.2831) * radians(P_amt * 70.0);
    float c = cos(a), s = sin(a), k = P_persp;
    if (P_axis < 0.5) { float x = p.x / max(c - p.x * s * k, 0.05); return vec2(x, p.y * (1.0 + x * s * k)); }
    float y = p.y / max(c - p.y * s * k, 0.05); return vec2(p.x * (1.0 + y * s * k), y);
#elif VARIANT == 10 // ken burns drift
    float u = clamp(t * P_speed, 0.0, 1.0); u = u * u * (3.0 - 2.0 * u);
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle)));
    return p / (1.0 + P_amt * (P_zoom * u + 0.12)) - d * (u - 0.5) * P_amt * 0.1;
#else
    return p;
#endif
}
vec4 effect(vec2 uv) {
    vec2 p = (uv - 0.5) * asp();
    if (P_blur < 0.01) return edgeTex(xf(p, uTime) / asp() + 0.5, P_edge);
    vec4 sum = vec4(0.0);
    for (int i = 0; i < 14; i++) {
        float t = uTime + (float(i) / 13.0 - 0.5) * P_blur * 0.08;
        sum += edgeTex(xf(p, max(t, 0.0)) / asp() + 0.5, P_edge);
    }
    return sum / 14.0;
}
