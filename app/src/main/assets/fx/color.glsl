vec3 hueCol(float deg) { return hsv(deg / 360.0, 1.0, 1.0); }
vec4 effect(vec2 uv) {
    vec4 s = tex(uv); vec3 c = un(s); vec3 o = c; float l = luma(c);
#if VARIANT == 1   // vignette
    vec2 d = (uv - 0.5) * mix(vec2(1.0), asp() / max(asp().x, 1.0), P_round);
    float v = smoothstep(P_size, P_size + max(P_soft, 0.001), length(d) * 1.414);
    o = mix(c, hsv(P_hue / 360.0, P_sat, P_light), v);
#elif VARIANT == 2 // sepia
    o = vec3(dot(c, vec3(0.393, 0.769, 0.189)), dot(c, vec3(0.349, 0.686, 0.168)), dot(c, vec3(0.272, 0.534, 0.131)));
#elif VARIANT == 3 // duotone
    float t = clamp((l - 0.5) * P_contrast + 0.5, 0.0, 1.0);
    o = mix(hueCol(P_hueA) * 0.35, mix(hueCol(P_hueB), vec3(1.0), 0.35), t);
#elif VARIANT == 4 // split tone
    float m = smoothstep(P_balance - 0.3, P_balance + 0.3, l);
    o = c + (hueCol(P_hueS) - 0.5) * (1.0 - m) * 0.35 + (hueCol(P_hueH) - 0.5) * m * 0.35;
#elif VARIANT == 5 // posterize
    float n = max(2.0, floor(P_levels)); o = floor(c * n) / (n - 1.0);
#elif VARIANT == 6 // invert
    o = 1.0 - c;
#elif VARIANT == 7 // threshold
    o = vec3(smoothstep(P_level - P_soft - 0.001, P_level + P_soft + 0.001, l));
#elif VARIANT == 8 // exposure / gamma
    o = pow(max(c * exp2(P_exposure) + P_offset, 0.0), vec3(1.0 / max(P_gamma, 0.05)));
#elif VARIANT == 9 // faded film
    o = mix(vec3(l), c, P_sat) * (1.0 - P_lift - P_dim) + P_lift;
#elif VARIANT == 10 // channel mixer
    o = c * vec3(P_r, P_g, P_b);
#elif VARIANT == 11 // thermal
    float t = clamp((l - 0.5) * P_contrast + 0.5, 0.0, 1.0);
    o = hsv(0.72 * (1.0 - t), 0.95, mix(0.35, 1.0, smoothstep(0.0, 0.35, t)));
#elif VARIANT == 12 // night vision
    float n = hash12(uv * uRes + fract(uTime * 13.0) * 97.0) - 0.5;
    float g = clamp(l * P_gain + n * P_noise, 0.0, 1.0);
    float sl = 0.85 + 0.15 * sin(uv.y * uRes.y * 1.6);
    float v = 1.0 - smoothstep(0.35, 0.8, length(uv - 0.5));
    o = vec3(0.12, 1.0, 0.25) * g * sl * mix(1.0, v, P_vignette);
#elif VARIANT == 13 // hue cycle
    float a = radians(P_hue + uTime * P_speed * 360.0);
    float co = cos(a), si = sin(a);
    o = vec3(dot(c, vec3(0.213 + co * 0.787 - si * 0.213, 0.715 - co * 0.715 - si * 0.715, 0.072 - co * 0.072 + si * 0.928)),
             dot(c, vec3(0.213 - co * 0.213 + si * 0.143, 0.715 + co * 0.285 + si * 0.140, 0.072 - co * 0.072 - si * 0.283)),
             dot(c, vec3(0.213 - co * 0.213 - si * 0.787, 0.715 - co * 0.715 + si * 0.715, 0.072 + co * 0.928 + si * 0.072)));
#elif VARIANT == 14 // teal & orange
    vec3 teal = vec3(-0.10, 0.04, 0.12), orange = vec3(0.12, 0.02, -0.10);
    o = c + teal * (1.0 - smoothstep(0.0, 0.6, l)) + orange * smoothstep(0.35, 0.9, l);
    o = (o - 0.5) * P_contrast + 0.5;
#elif VARIANT == 15 // bleach bypass
    vec3 g = vec3(l); vec3 ov = mix(2.0 * c * g, 1.0 - 2.0 * (1.0 - c) * (1.0 - g), step(0.5, l));
    o = (ov - 0.5) * P_contrast + 0.5;
#elif VARIANT == 16 // cross process
    o = vec3(smoothstep(0.0, 1.0, c.r), smoothstep(-0.05, 1.05, c.g), c.b * 0.72 + 0.14);
#elif VARIANT == 17 // solarize
    o = mix(c, 1.0 - c, smoothstep(P_level - 0.08, P_level + 0.08, c));
#elif VARIANT == 18 // color isolate (selective color)
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float h = abs(q.z + (q.w - q.y) / (6.0 * d + 1e-5));
    float dh = abs(fract(h - P_hue / 360.0 + 0.5) - 0.5) * 360.0;
    float keep = (1.0 - smoothstep(P_range, P_range + 20.0, dh)) * smoothstep(0.08, 0.2, d);
    o = mix(vec3(l), c, keep);
#endif
    return pm(mix(c, o, clamp(P_amt, 0.0, 1.0)), s.a);
}
