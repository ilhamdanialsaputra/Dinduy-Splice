float sdHeart(vec2 p) {
    p.x = abs(p.x); p.y = -p.y + 0.5;
    if (p.y + p.x > 1.0) return sqrt(dot(p - vec2(0.25, 0.75), p - vec2(0.25, 0.75))) - 0.3536;
    return sqrt(min(dot(p - vec2(0.0, 1.0), p - vec2(0.0, 1.0)), dot(p - 0.5 * max(p.x + p.y, 0.0), p - 0.5 * max(p.x + p.y, 0.0)))) * sign(p.x - p.y);
}
// satu partikel di ruang sel: d = offset dari pusatnya, r = jari-jari, h = acak, hasil = (warna, alpha)
vec4 shape(vec2 d, float r, vec4 h, float aa) {
    float t = uTime; float tw = 1.0;
    vec3 tint = P_hue > 0.5 ? hsv(P_hue / 360.0 + (h.w - 0.5) * 0.08, 0.75, 1.0) : vec3(1.0);
#if VARIANT == 1   // salju
    float a = smoothstep(r, r * 0.25, length(d));
    return vec4(tint, a * (0.55 + 0.45 * h.z));
#elif VARIANT == 2 // hujan
    vec2 q = rot(atan(P_wind, P_fall)) * d;
    float a = smoothstep(r * 0.16 + aa, 0.0, abs(q.x)) * smoothstep(r * 3.0, 0.0, abs(q.y));
    return vec4(P_hue > 0.5 ? tint : vec3(0.75, 0.82, 0.95), a * 0.75);
#elif VARIANT == 3 // sparkle
    tw = pow(0.5 + 0.5 * sin(t * (3.0 + h.z * 5.0) + h.w * 30.0), 3.0);
    vec2 q = abs(rot(h.z * 0.6) * d) / r;
    float a = smoothstep(1.0, 0.0, q.x * q.y * 40.0 + (q.x + q.y) * 0.55) + exp(-dot(q, q) * 14.0);
    return vec4(P_hue > 0.5 ? mix(tint, vec3(1.0), 0.45) : vec3(1.0, 0.97, 0.85), clamp(a, 0.0, 1.0) * tw);
#elif VARIANT == 4 // bokeh
    float l = length(d) / r;
    float a = smoothstep(1.0, 0.82, l) * (0.55 + 0.45 * smoothstep(0.55, 0.95, l));
    vec3 col = P_hue > 0.5 ? tint : hsv(h.w * 0.16 + 0.04, 0.55, 1.0);
    return vec4(col, a * (0.22 + 0.3 * h.z) * (0.7 + 0.3 * sin(t * 1.4 + h.w * 20.0)));
#elif VARIANT == 5 // bara api
    float l = length(d * vec2(1.0, 0.7)) / r;
    float a = exp(-l * l * 2.5) * (0.6 + 0.4 * sin(t * 9.0 + h.w * 40.0));
    vec3 col = P_hue > 0.5 ? tint : mix(vec3(1.0, 0.25, 0.02), vec3(1.0, 0.8, 0.25), h.z);
    return vec4(col, a);
#elif VARIANT == 6 // confetti
    vec2 q = rot(t * (h.z - 0.5) * 9.0 + h.w * 6.28) * d;
    q.x /= max(abs(sin(t * (2.0 + h.z * 4.0) + h.w * 9.0)), 0.12);
    float a = smoothstep(aa, -aa, max(abs(q.x) - r * 0.55, abs(q.y) - r * 0.9));
    return vec4(hsv(h.w, 0.75, 1.0), a);
#elif VARIANT == 7 // debu
    float a = smoothstep(r * 0.5, 0.0, length(d));
    return vec4(P_hue > 0.5 ? tint : vec3(1.0, 0.95, 0.85), a * (0.25 + 0.5 * h.z) * (0.6 + 0.4 * sin(t * 2.0 + h.w * 30.0)));
#elif VARIANT == 8 // bintang
    tw = 0.55 + 0.45 * sin(t * (1.0 + h.z * 3.0) + h.w * 30.0);
    float l = length(d) / (r * 0.45);
    return vec4(P_hue > 0.5 ? tint : mix(vec3(0.75, 0.85, 1.0), vec3(1.0, 0.92, 0.8), h.w), clamp(exp(-l * l * 2.0), 0.0, 1.0) * tw);
#elif VARIANT == 9 // gelembung
    float l = length(d) / r;
    float ring = smoothstep(1.0, 0.92, l) * smoothstep(0.72, 0.98, l);
    float hl = smoothstep(0.28, 0.1, length(d / r + vec2(0.38, 0.4)));
    vec3 col = mix(P_hue > 0.5 ? tint : hsv(fract(atan(d.y, d.x) / 6.28 + h.w), 0.35, 1.0), vec3(1.0), hl);
    return vec4(col, clamp(ring * 0.75 + hl * 0.9 + smoothstep(1.0, 0.9, l) * 0.07, 0.0, 1.0));
#elif VARIANT == 10 // hati
    vec2 q = rot(sin(t * 1.5 + h.w * 9.0) * 0.3) * d / (r * 1.7);
    float a = smoothstep(aa / r, -aa / r, sdHeart(q * 1.2));
    return vec4(P_hue > 0.5 ? tint : mix(vec3(1.0, 0.18, 0.35), vec3(1.0, 0.5, 0.68), h.z), a * 0.92);
#elif VARIANT == 11 // kunang-kunang
    tw = 0.5 + 0.5 * sin(t * (1.5 + h.z * 2.0) + h.w * 30.0);
    float l = length(d) / r;
    float a = exp(-l * l * 9.0) + exp(-l * l * 1.4) * 0.35;
    return vec4(P_hue > 0.5 ? tint : vec3(0.83, 1.0, 0.32), clamp(a, 0.0, 1.0) * tw);
#elif VARIANT == 12 // kelopak
    vec2 q = rot(t * (h.z - 0.5) * 3.0 + h.w * 6.28) * d / r;
    q.y *= 1.0 + 0.8 * abs(sin(t * 2.0 + h.w * 7.0));
    float a = smoothstep(1.0, 0.85, length(q * vec2(1.0, 1.7) + vec2(0.0, 0.35 * q.x * q.x)));
    return vec4(P_hue > 0.5 ? tint : mix(vec3(1.0, 0.7, 0.78), vec3(1.0, 0.9, 0.92), h.z), a * 0.95);
#endif
}
vec4 effect(vec2 uv) {
    vec4 src = tex(uv);
    vec2 p = uv * asp(); float aa = 1.2 / uRes.y;
    vec4 acc = vec4(0.0);
    for (int L = 0; L < 3; L++) {
        float fl = float(L);
        float depth = 1.0 - fl * 0.27;
        float cell = 1.0 / (max(P_density, 1.0) * (1.0 + fl * 0.55));
        // arah: fall > 0 turun, < 0 naik
        vec2 vel = vec2(P_wind, P_fall) * P_speed * depth * 0.22;
        vec2 q = p - vel * uTime;
        q.x += sin(uTime * 1.3 + q.y * 7.0 + fl * 2.0) * P_sway * 0.025;
        vec2 id = floor(q / cell);
        for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
            vec2 cid = id + vec2(float(x), float(y));
            vec4 h = vec4(hash22(cid + fl * 71.3 + P_seed), hash22(cid.yx + fl * 19.1 + P_seed + 5.0));
            if (h.z > P_fill) continue;
            vec2 ctr = (cid + 0.15 + h.xy * 0.7) * cell;
            ctr += vec2(sin(uTime * (0.6 + h.w) + h.x * 20.0), cos(uTime * (0.5 + h.x) + h.y * 20.0)) * cell * P_drift * 0.35;
            float r = P_size * 0.012 * depth * (0.55 + 0.9 * h.w);
            r = min(r, cell * 0.8);
            vec4 s = shape(q - ctr, r, h.yzwx, aa);
            float a = s.a * depth;
            acc.rgb = acc.rgb * (1.0 - a) + s.rgb * a; acc.a = acc.a * (1.0 - a) + a;
        }
    }
    acc *= P_amt;
    if (P_add > 0.5) return vec4(min(src.rgb + acc.rgb, vec3(1.0)), max(src.a, acc.a));
    return acc + src * (1.0 - acc.a);
}
