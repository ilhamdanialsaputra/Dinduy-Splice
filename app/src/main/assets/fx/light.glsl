vec4 screenAdd(vec4 src, vec3 g) { vec3 o = 1.0 - (1.0 - src.rgb) * (1.0 - clamp(g, 0.0, 1.0)); return vec4(o, max(src.a, clamp(luma(g), 0.0, 1.0))); }
vec4 effect(vec2 uv) {
    vec4 src = tex(uv);
#if VARIANT == 1   // light leak
    float t = uTime * P_speed;
    vec2 p = (uv - 0.5) * asp();
    float a = fbm(p * 1.6 + vec2(t * 0.35, t * 0.21) + P_seed);
    float b = fbm(p * 2.3 - vec2(t * 0.28, t * 0.4) + P_seed * 3.0 + 9.0);
    float m1 = smoothstep(0.42, 0.75, a) * (0.35 + 0.65 * smoothstep(0.1, 0.7, abs(p.x)));
    float m2 = smoothstep(0.5, 0.8, b);
    vec3 g = hsv(P_hue / 360.0, 0.85, 1.0) * m1 + hsv((P_hue + 35.0) / 360.0, 0.6, 1.0) * m2 * 0.7;
    return screenAdd(src, g * P_amt * 1.3);
#elif VARIANT == 2 // lens flare
    vec2 lp = vec2(P_x + sin(uTime * P_speed) * 0.08, P_y + cos(uTime * P_speed * 0.7) * 0.04);
    vec2 p = (uv - lp) * asp() / max(P_size, 0.1); float r = length(p);
    vec3 tint = hsv(P_hue / 360.0, 0.55, 1.0);
    vec3 g = tint * (0.012 / (r * r + 0.012)) * 1.1;
    g += tint * pow(max(0.0, 1.0 - abs(p.y) * 30.0), 3.0) * exp(-abs(p.x) * 2.2) * 0.8;
    g += vec3(1.0) * pow(max(0.0, cos(atan(p.y, p.x) * 6.0)), 24.0) * exp(-r * 6.0) * 0.6;
    vec2 axis = (vec2(0.5) - lp);
    for (int i = 0; i < 5; i++) {
        float k = 0.55 + float(i) * 0.38;
        vec2 q = (uv - (lp + axis * k)) * asp() / max(P_size, 0.1);
        float rr = 0.025 + 0.022 * hash11(float(i) + 2.0);
        g += hsv(P_hue / 360.0 + float(i) * 0.11, 0.6, 1.0) * smoothstep(rr, rr * 0.7, length(q)) * 0.13;
    }
    return screenAdd(src, g * P_amt);
#elif VARIANT == 3 // god rays
    vec2 lp = vec2(P_x, P_y); vec2 d = (uv - lp) * P_length / 32.0;
    vec2 p = uv - d * hash12(uv * uRes); float w = 1.0; vec3 g = vec3(0.0);
    for (int i = 0; i < 32; i++) {
        vec3 s = tex(p).rgb; g += max(s - P_thresh, 0.0) / max(1.0 - P_thresh, 0.05) * w; w *= 0.93; p -= d;
    }
    g *= P_amt * 0.16;
    if (P_hue > 0.5) g = vec3(luma(g)) * hsv(P_hue / 360.0, 0.7, 1.5);
    return screenAdd(src, g);
#elif VARIANT == 4 // flash / strobe
    float f = fract(uTime * P_speed);
    float w = P_mode < 0.5 ? pow(1.0 - f, 4.0) : (P_mode < 1.5 ? step(0.5, f) : 0.5 - 0.5 * cos(f * 6.2831));
    vec3 col = P_sat < 0.01 ? vec3(P_light) : hsv(P_hue / 360.0, P_sat, P_light);
    float k = w * P_amt;
    return vec4(mix(src.rgb, col * src.a, k), src.a);
#elif VARIANT == 5 // anamorphic streak
    vec3 g = vec3(0.0); float w = 0.0;
    for (int i = -30; i <= 30; i++) {
        float fi = float(i) / 30.0; float k = 1.0 - abs(fi);
        vec3 s = tex(uv + vec2(fi * P_length * 0.35, 0.0)).rgb;
        g += max(s - P_thresh, 0.0) / max(1.0 - P_thresh, 0.05) * k; w += k;
    }
    g = g / w * P_amt * 3.0;
    return screenAdd(src, vec3(luma(g)) * hsv(P_hue / 360.0, 0.75, 1.4));
#elif VARIANT == 6 // spotlight
    vec2 lp = vec2(P_x + sin(uTime * P_speed * 2.0) * P_move * 0.25, P_y + sin(uTime * P_speed * 3.1) * P_move * 0.15);
    float r = length((uv - lp) * asp());
    float m = smoothstep(P_radius + P_soft, P_radius, r);
    return vec4(src.rgb * mix(1.0 - P_amt, 1.0, m), src.a);
#elif VARIANT == 7 // film burn
    float prog = fract(uTime * P_speed * 0.35);
    vec2 p = uv * asp();
    float n = fbm(p * 3.0 + P_seed) + fbm(p * 9.0 - uTime) * 0.25;
    float e = sin(prog * 3.14159) * 1.25;
    float m = smoothstep(1.12 - e * 0.5, 1.42 - e * 0.5, n * 0.9 + abs(uv.x - 0.5) * 0.9);
    float hot = smoothstep(0.55, 1.0, m);
    vec3 g = mix(vec3(1.0, 0.33, 0.03), vec3(1.0, 0.95, 0.75), hot) * m;
    return screenAdd(src, g * P_amt * 1.4);
#endif
}
