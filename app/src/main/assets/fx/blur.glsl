vec4 effect(vec2 uv) {
    vec4 sum = vec4(0.0); float w = 0.0;
#if VARIANT == 1   // directional
    vec2 d = vec2(cos(radians(P_angle)), sin(radians(P_angle))) * P_amt * P_len / uRes;
    float j = (hash12(uv * uRes) - 0.5) / 24.0;
    for (int i = 0; i <= 24; i++) { float t = float(i) / 24.0 - 0.5 + j; sum += tex(uv + d * t); }
    return sum / 25.0;
#elif VARIANT == 2 // zoom
    vec2 c = vec2(P_cx, P_cy); vec2 d = uv - c;
    float j = hash12(uv * uRes) / 24.0;
    for (int i = 0; i < 24; i++) { float t = float(i) / 24.0 + j; sum += tex(c + d * (1.0 - P_amt * 0.4 * t)); }
    return sum / 24.0;
#elif VARIANT == 3 // spin
    vec2 c = vec2(P_cx, P_cy); vec2 d = (uv - c) * asp();
    float j = hash12(uv * uRes) / 24.0;
    for (int i = 0; i < 24; i++) { float t = float(i) / 24.0 + j - 0.5; sum += tex(c + (rot(t * P_amt * 0.6) * d) / asp()); }
    return sum / 24.0;
#elif VARIANT == 4 || VARIANT == 5 // tilt shift / lens bokeh
  #if VARIANT == 4
    vec2 n = vec2(-sin(radians(P_angle)), cos(radians(P_angle)));
    float dist = abs(dot((uv - vec2(0.5, P_pos)) * asp(), n));
    float r = P_amt * P_radius * smoothstep(P_width, P_width + 0.25, dist);
  #else
    float r = P_amt * P_radius;
  #endif
    if (r < 0.5) return tex(uv);
    float a0 = hash12(uv * uRes) * 6.2831;
    for (int i = 0; i < 48; i++) {
        float fr = sqrt((float(i) + 0.5) / 48.0); float a = a0 + float(i) * 2.39996;
        vec4 s = tex(uv + vec2(cos(a), sin(a)) * fr * r / uRes);
        float k = 1.0;
      #if VARIANT == 5
        k = 1.0 + pow(luma(s.rgb), 4.0) * P_boost * 8.0;
      #endif
        sum += s * k; w += k;
    }
    return sum / w;
#elif VARIANT == 6 // frosted glass
    vec2 g = floor(uv * uRes / max(P_size, 1.0));
    for (int i = 0; i < 4; i++) { vec2 h = hash22(floor(uv * uRes / 2.0) + float(i) * 17.3) - 0.5; sum += tex(uv + h * P_amt * P_size * 4.0 / uRes); }
    return sum / 4.0;
#elif VARIANT == 7 // glow / bloom
    vec4 base = tex(uv); vec3 g = vec3(0.0);
    float a0 = hash12(uv * uRes) * 6.2831;
    for (int i = 0; i < 40; i++) {
        float fr = sqrt((float(i) + 0.5) / 40.0); float a = a0 + float(i) * 2.39996;
        vec3 s = tex(uv + vec2(cos(a), sin(a)) * fr * P_radius / uRes).rgb;
        float k = (1.0 - fr * 0.7);
        g += max(s - P_thresh, 0.0) / max(1.0 - P_thresh, 0.05) * k; w += k;
    }
    g = g / w * P_amt * 2.2;
    if (P_hue > 0.5) g = vec3(luma(g)) * hsv(P_hue / 360.0, 0.85, 1.6);
    vec3 o = 1.0 - (1.0 - base.rgb) * (1.0 - clamp(g, 0.0, 1.0));
    return vec4(o, max(base.a, luma(g)));
#elif VARIANT == 8 // sharpen
    vec2 px = max(P_radius, 0.5) / uRes; vec4 c = tex(uv);
    vec4 n = tex(uv + vec2(px.x, 0)) + tex(uv - vec2(px.x, 0)) + tex(uv + vec2(0, px.y)) + tex(uv - vec2(0, px.y));
    return vec4(clamp(c.rgb + (c.rgb * 4.0 - n.rgb) * P_amt, 0.0, c.a), c.a);
#endif
}
