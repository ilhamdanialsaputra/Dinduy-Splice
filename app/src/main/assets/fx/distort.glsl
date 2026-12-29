#if VARIANT == 9 || VARIANT == 14
//#include fnl
#endif
vec4 effect(vec2 uv) {
    vec2 c = vec2(0.5);
#if VARIANT == 1   // motion tile
    float n = mix(1.0, P_tiles, P_amt);
    vec2 q = rot(radians(P_angle) * P_amt) * ((uv - 0.5) * asp()) / asp();
    q = q * n + 0.5 + vec2(P_offx, P_offy) * P_amt + vec2(P_scrollx, P_scrolly) * uTime * P_amt;
    if (P_stagger > 0.0) q.x += step(1.0, mod(q.y, 2.0)) * P_stagger;
    return edgeTex(q, P_edge);
#elif VARIANT == 2 // wave warp
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle)));
    float w = sin(dot((uv - 0.5) * asp(), d) * P_freq * 6.2831 - uTime * P_speed * 6.2831 + radians(P_phase));
    if (P_pin > 0.5) { vec2 e = smoothstep(vec2(0.0), vec2(0.18), min(uv, 1.0 - uv)); w *= e.x * e.y; }
    return edgeTex(uv + vec2(-d.y, d.x) * w * P_amt * 0.08 / asp(), P_edge);
#elif VARIANT == 3 // ripple
    vec2 q = (uv - vec2(P_cx, P_cy)) * asp(); float r = length(q);
    float w = sin(r * P_freq * 6.2831 - uTime * P_speed * 6.2831) * exp(-r * P_decay) * (1.0 - smoothstep(P_radius * 0.8, P_radius, r));
    return edgeTex(uv + (r > 0.0 ? q / r : q) * w * P_amt * 0.05 / asp(), P_edge);
#elif VARIANT == 4 // fisheye / lens
    vec2 q = (uv - 0.5) * asp() * 2.0; float r2 = dot(q, q);
    float k = P_amt * P_dir * 0.6;
    q *= (1.0 + k * r2) / (1.0 + max(k, 0.0) * 1.6);
    return edgeTex(q / asp() / 2.0 + 0.5, P_edge);
#elif VARIANT == 5 // bulge / pinch
    vec2 ct = vec2(P_cx, P_cy); vec2 q = (uv - ct) * asp(); float r = length(q) / max(P_radius, 0.01);
    if (r < 1.0) q *= mix(1.0, smoothstep(0.0, 1.0, r), P_amt * P_dir * 0.85);
    return tex(ct + q / asp());
#elif VARIANT == 6 // swirl
    vec2 ct = vec2(P_cx, P_cy); vec2 q = (uv - ct) * asp(); float r = length(q) / max(P_radius, 0.01);
    float a = (r < 1.0 ? (1.0 - r) * (1.0 - r) : 0.0) * (P_amt * 6.0 * P_dir + uTime * P_speed);
    return tex(ct + (rot(a) * q) / asp());
#elif VARIANT == 7 // mirror
    vec2 q = uv; float m = P_mode;
    if (m < 0.5) { if (q.x > P_pos) q.x = 2.0 * P_pos - q.x; }
    else if (m < 1.5) { if (q.x < P_pos) q.x = 2.0 * P_pos - q.x; }
    else if (m < 2.5) { if (q.y > P_pos) q.y = 2.0 * P_pos - q.y; }
    else if (m < 3.5) { if (q.y < P_pos) q.y = 2.0 * P_pos - q.y; }
    else { q = min(q, 2.0 * vec2(P_pos) - q); }
    return mix(tex(uv), texM(q), P_amt);
#elif VARIANT == 8 // kaleidoscope
    vec2 ct = vec2(P_cx, P_cy); vec2 q = (uv - ct) * asp();
    float r = length(q) / max(P_zoom, 0.1); float a = atan(q.y, q.x) + radians(P_angle) + uTime * P_speed;
    float seg = 6.2831 / max(2.0, floor(P_segments)); a = abs(mod(a, seg) - seg * 0.5);
    return mix(tex(uv), texM(ct + vec2(cos(a), sin(a)) * r / asp()), P_amt);
#elif VARIANT == 9 // turbulent displace (FastNoiseLite)
    fnl_state st = fnlCreateState(int(P_seed)); st.noise_type = FNL_NOISE_OPENSIMPLEX2; st.fractal_type = FNL_FRACTAL_FBM; st.octaves = int(clamp(P_oct, 1.0, 5.0)); st.frequency = 1.0;
    vec2 q = (uv * asp() + vec2(P_offx, P_offy)) * P_scale;
    float z = uTime * P_speed + P_evo;
    vec2 d = vec2(fnlGetNoise3D(st, q.x, q.y, z), fnlGetNoise3D(st, q.x + 31.4, q.y + 7.9, z));
    return edgeTex(uv + d * P_amt * 0.12 / asp(), P_edge);
#elif VARIANT == 10 // random displacement (blok)
    vec2 g = floor(uv * uRes / max(P_size, 2.0)); float f = floor(uTime * P_speed * 12.0);
    vec2 h = hash22(g + f * 7.31) - 0.5;
    return edgeTex(uv + h * P_amt * P_size * 2.0 / uRes, P_edge);
#elif VARIANT == 11 // offset / scroll
    vec2 q = uv - vec2(P_offx, P_offy) * P_amt - vec2(P_scrollx, P_scrolly) * uTime * P_amt;
    return edgeTex(q, P_edge);
#elif VARIANT == 12 // cylinder / roll
    float a = (uv.x - 0.5) * 2.0; float k = P_amt * 0.98;
    float x = mix(uv.x, asin(clamp(a * k, -1.0, 1.0)) / asin(max(k, 0.001)) * 0.5 + 0.5, step(0.001, k));
    float y = (uv.y - 0.5) / mix(1.0, sqrt(max(1.0 - a * a * k * k, 0.02)), P_depth) + 0.5;
    vec4 s = edgeTex(vec2(x + uTime * P_speed, y), P_edge);
    return vec4(s.rgb * mix(1.0, sqrt(max(1.0 - a * a * k * k, 0.0)), P_shade), s.a);
#elif VARIANT == 13 // tiny planet / polar
    vec2 q = (uv - 0.5) * asp(); float r = length(q); float a = atan(q.y, q.x) / 6.2831 + 0.5;
    vec2 p = vec2(a + radians(P_angle) / 6.2831 + uTime * P_speed, 1.0 - clamp(r * P_zoom * 1.6, 0.0, 1.0));
    return mix(tex(uv), texM(p), P_amt);
#elif VARIANT == 14 // heat haze (FastNoiseLite)
    fnl_state st = fnlCreateState(7); st.noise_type = FNL_NOISE_PERLIN; st.frequency = 1.0;
    float n = fnlGetNoise2D(st, uv.x * P_scale * asp().x, uv.y * P_scale + uTime * P_speed * 3.0);
    float mask = smoothstep(P_from, P_from + 0.2, uv.y);
    return tex(uv + vec2(n, n * 0.4) * P_amt * 0.025 * mask);
#endif
}
