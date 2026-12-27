vec4 split3(vec2 uv, vec2 d) {
    vec4 r = tex(uv + d), g = tex(uv), b = tex(uv - d);
    return vec4(r.r, g.g, b.b, max(g.a, max(r.a, b.a)));
}
vec4 effect(vec2 uv) {
    float f = floor(uTime * P_speed * 10.0);
#if VARIANT == 1   // digital glitch
    float n = max(2.0, P_blocks);
    float row = floor(uv.y * n); float h = hash12(vec2(row, f + P_seed));
    float on = step(1.0 - P_amt * 0.55, h);
    vec2 q = uv; q.x = fract(q.x + on * (hash12(vec2(row, f + 3.0)) - 0.5) * P_amt * 0.45);
    vec2 cell = floor(uv * vec2(n * 0.6, n * 1.7)); float bh = hash12(cell + f * 1.7 + P_seed);
    if (bh > 1.0 - P_amt * 0.12) q += (hash22(cell + f) - 0.5) * 0.14;
    vec4 c = split3(q, vec2(P_rgb * P_amt * (on * 0.035 + 0.008), 0.0));
    if (bh > 1.0 - P_amt * 0.035) c.rgb = c.brg;
    return c;
#elif VARIANT == 2 // slice shift
    float n = max(2.0, floor(P_count));
    bool vert = P_vert > 0.5;
    float k = floor((vert ? uv.x : uv.y) * n);
    float h = (hash12(vec2(k, f + P_seed)) - 0.5) * step(1.0 - P_density, hash12(vec2(k + 9.0, f)));
    vec2 q = uv + (vert ? vec2(0.0, h) : vec2(h, 0.0)) * P_amt * 0.5;
    return edgeTex(q, P_edge);
#elif VARIANT == 3 // block corrupt
    vec2 g = floor(uv * uRes / max(P_size, 4.0));
    float h = hash12(g + f * 3.13 + P_seed);
    vec2 q = uv; vec4 c;
    if (h < P_amt * 0.3) {
        q = (floor(uv * uRes / max(P_size, 4.0)) + (hash22(g + f) - 0.5) * 8.0) * max(P_size, 4.0) / uRes + fract(uv * uRes / max(P_size, 4.0)) * vec2(0.1, 1.0) * max(P_size, 4.0) / uRes;
        c = tex(q);
        if (h < P_amt * 0.1) c.rgb = vec3(c.a) - c.rgb;
    } else c = tex(q);
    return c;
#elif VARIANT == 4 // scanline jitter
    float line = floor(uv.y * uRes.y / max(P_thick, 1.0));
    float j = (hash12(vec2(line, f)) - 0.5) * P_amt * 0.06;
    j += sin(uv.y * 12.0 + uTime * P_speed * 9.0) * P_wave * 0.01;
    return split3(uv + vec2(j, 0.0), vec2(P_rgb * P_amt * 0.008, 0.0));
#elif VARIANT == 5 // RGB split
    float a = radians(P_angle) + uTime * P_spin;
    float pulse = P_pulse > 0.0 ? mix(1.0, pow(1.0 - fract(uTime * P_speed), 3.0), P_pulse) : 1.0;
    vec2 d = vec2(cos(a), sin(a)) * P_amt * 30.0 * pulse / uRes;
    return split3(uv, d);
#elif VARIANT == 6 // pixel sort (tiruan)
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle))) / uRes;
    vec4 c = tex(uv); vec4 best = c;
    float len = P_len * P_amt * (0.5 + 0.5 * hash11(floor(dot(uv * uRes, vec2(-d.y, d.x) * uRes.x) / 2.0) + f));
    for (int i = 1; i <= 32; i++) {
        vec4 s = tex(uv - d * len * float(i) / 32.0);
        if (luma(s.rgb) > P_thresh && luma(s.rgb) > luma(best.rgb)) best = s;
    }
    return best;
#elif VARIANT == 7 // datamosh smear
    vec2 g = floor(uv * uRes / max(P_size, 4.0));
    vec2 m = vec2(fbm(g * 0.23 + f * 0.11), fbm(g * 0.23 + 40.0 + f * 0.11)) - 0.47;
    float on = step(1.0 - P_amt, fbm(g * 0.11 + floor(f * 0.3)) * 1.6);
    vec4 c = tex(uv - m * on * P_amt * 0.25);
    return split3(uv - m * on * P_amt * 0.22, vec2(on * P_rgb * 0.006, 0.0)) * 0.6 + c * 0.4;
#elif VARIANT == 8 // signal loss
    vec2 q = uv;
    float band = smoothstep(P_width, 0.0, abs(fract(uv.y - uTime * P_speed * 0.4) - 0.5));
    q.x += band * (hash12(vec2(floor(uv.y * uRes.y / 3.0), f)) - 0.5) * P_amt * 0.2;
    vec4 c = tex(q);
    float n = hash12(floor(uv * uRes / 2.0) + f * 13.0);
    c.rgb = mix(c.rgb, vec3(n) * c.a, band * P_amt * P_noise);
    return c;
#endif
}
