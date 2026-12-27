float sob(vec2 uv, vec2 px) {
    float tl = luma(tex(uv + px * vec2(-1, -1)).rgb), t = luma(tex(uv + px * vec2(0, -1)).rgb), tr = luma(tex(uv + px * vec2(1, -1)).rgb);
    float l = luma(tex(uv + px * vec2(-1, 0)).rgb), r = luma(tex(uv + px * vec2(1, 0)).rgb);
    float bl = luma(tex(uv + px * vec2(-1, 1)).rgb), b = luma(tex(uv + px * vec2(0, 1)).rgb), br = luma(tex(uv + px * vec2(1, 1)).rgb);
    float gx = tr + 2.0 * r + br - tl - 2.0 * l - bl; float gy = bl + 2.0 * b + br - tl - 2.0 * t - tr;
    return length(vec2(gx, gy));
}
vec4 effect(vec2 uv) {
    vec4 src = tex(uv); vec3 c = un(src);
#if VARIANT == 1   // pixelate
    float s = max(1.0, P_amt * P_size);
    vec2 g = (floor((uv - 0.5) * uRes / s) + 0.5) * s / uRes + 0.5;
    return tex(g);
#elif VARIANT == 2 // hex mosaic
    float s = max(2.0, P_amt * P_size);
    vec2 p = uv * uRes / s; vec2 r = vec2(1.0, 1.7320508); vec2 h = r * 0.5;
    vec2 a = mod(p, r) - h, b = mod(p - h, r) - h;
    vec2 g = dot(a, a) < dot(b, b) ? a : b;
    return tex((p - g) * s / uRes);
#elif VARIANT == 3 // halftone
    float s = max(3.0, P_size);
    vec2 p = rot(radians(P_angle)) * (uv * uRes);
    vec2 cell = (floor(p / s) + 0.5) * s;
    vec2 back = rot(-radians(P_angle)) * cell / uRes;
    vec4 cs = tex(back); float l = luma(un(cs));
    float rad = sqrt(1.0 - l) * s * 0.72;
    float d = smoothstep(rad + 0.8, rad - 0.8, length(p - cell));
    vec3 o = mix(vec3(0.97), mix(vec3(0.06), un(cs), P_color), d);
    return mix(src, pm(o, src.a), P_amt);
#elif VARIANT == 4 // sketch
    float e = sob(uv, max(P_thick, 0.5) / uRes);
    vec3 ink = mix(vec3(1.0 - clamp(e * P_strength, 0.0, 1.0)), c * (1.0 - clamp(e * P_strength, 0.0, 1.0)) * 0.4 + c * 0.6 * step(e * P_strength, 0.5), P_color);
    return pm(mix(c, ink, P_amt), src.a);
#elif VARIANT == 5 // neon edges
    float e = smoothstep(0.1, 0.9, sob(uv, max(P_thick, 0.5) / uRes) * P_strength);
    vec3 nc = hsv(P_hue / 360.0 + uTime * P_speed + luma(c) * P_rainbow, 0.9, 1.0);
    vec3 o = c * (1.0 - P_dark) + nc * e;
    return pm(mix(c, o, P_amt), src.a);
#elif VARIANT == 6 // emboss
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle))) * max(P_depth, 0.5) / uRes;
    float v = 0.5 + (luma(tex(uv + d).rgb) - luma(tex(uv - d).rgb)) * 1.6;
    return pm(mix(c, mix(vec3(v), c + (v - 0.5), P_color), P_amt), src.a);
#elif VARIANT == 7 // oil paint (kuwahara)
    float r = max(1.0, P_radius) / 3.0; vec2 px = r / uRes;
    vec3 best = c; float bv = 1e9;
    for (int q = 0; q < 4; q++) {
        vec2 dir = vec2(q == 0 || q == 3 ? -1.0 : 1.0, q < 2 ? -1.0 : 1.0);
        vec3 m = vec3(0.0), s = vec3(0.0);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) { vec3 v = un(tex(uv + vec2(float(x), float(y)) * dir * px)); m += v; s += v * v; }
        m /= 16.0; s = abs(s / 16.0 - m * m); float var = s.r + s.g + s.b;
        if (var < bv) { bv = var; best = m; }
    }
    return pm(mix(c, best, P_amt), src.a);
#elif VARIANT == 8 // toon
    float e = sob(uv, max(P_thick, 0.5) / uRes);
    float n = max(2.0, floor(P_levels));
    vec3 o = floor(c * n + 0.5) / n;
    o = mix(vec3(luma(o)), o, 1.25) * (1.0 - smoothstep(0.35, 0.7, e * P_strength));
    return pm(mix(c, o, P_amt), src.a);
#elif VARIANT == 9 // crosshatch
    float l = luma(c); vec2 p = uv * uRes / max(P_size, 3.0);
    float ink = 1.0;
    if (l < 0.85) ink *= smoothstep(0.08, 0.2, abs(fract((p.x + p.y)) - 0.5));
    if (l < 0.62) ink *= smoothstep(0.08, 0.2, abs(fract((p.x - p.y)) - 0.5));
    if (l < 0.42) ink *= smoothstep(0.08, 0.2, abs(fract((p.x + p.y) + 0.5) - 0.5));
    if (l < 0.22) ink *= smoothstep(0.08, 0.2, abs(fract((p.x - p.y) + 0.5) - 0.5));
    vec3 o = mix(mix(vec3(0.08), c * 0.55, P_color), vec3(0.96, 0.95, 0.92), ink);
    return pm(mix(c, o, P_amt), src.a);
#elif VARIANT == 10 // chromatic aberration
    vec2 d = (uv - 0.5) * P_amt * 0.05 * pow(length(uv - 0.5) * 1.6, P_falloff);
    vec4 sum = vec4(0.0); vec3 w = vec3(0.0);
    for (int i = 0; i < 9; i++) {
        float t = float(i) / 4.0 - 1.0;
        vec3 k = clamp(vec3(t, 1.0 - abs(t), -t), 0.0, 1.0) + 0.05;
        vec4 s = tex(uv + d * t); sum += vec4(s.rgb * k, s.a); w += k;
    }
    return vec4(sum.rgb / w, sum.a / 9.0);
#elif VARIANT == 11 // outline / sticker border (dari alpha)
    float w = P_width; float a = 0.0;
    for (int i = 0; i < 32; i++) {
        float an = float(i) * 6.2831 / 32.0;
        vec2 d = vec2(cos(an), sin(an)) / uRes;
        a = max(a, tex(uv + d * w).a); a = max(a, tex(uv + d * w * 0.55).a);
    }
    vec3 col = P_sat < 0.01 ? vec3(P_light) : hsv(P_hue / 360.0, P_sat, P_light);
    float oa = a * P_amt;
    return src + vec4(col * oa, oa) * (1.0 - src.a);
#elif VARIANT == 12 // drop shadow (dari alpha)
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle))) * P_dist / uRes;
    float a = 0.0; float a0 = hash12(uv * uRes) * 6.2831;
    for (int i = 0; i < 24; i++) {
        float fr = sqrt((float(i) + 0.5) / 24.0); float an = a0 + float(i) * 2.39996;
        a += tex(uv - d + vec2(cos(an), sin(an)) * fr * P_soft / uRes).a;
    }
    a = a / 24.0 * P_amt;
    vec3 col = hsv(P_hue / 360.0, P_sat, P_light);
    return src + vec4(col * a, a) * (1.0 - src.a);
#endif
}
