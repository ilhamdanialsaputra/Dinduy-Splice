vec4 effect(vec2 uv) {
    vec4 src = tex(uv);
    vec2 d = (uv - vec2(P_cx, P_cy)) * asp(); float r = length(d); float a = atan(d.y, d.x);
    float f = floor(uTime * 14.0 * P_speed);
    float n = max(20.0, P_count); float k = floor((a / 6.2831 + 0.5) * n);
    float h = hash12(vec2(k, f + 1.0));
    float inner = P_inner + hash12(vec2(k, f + 7.0)) * 0.25;
    float line = smoothstep(0.5, 0.0, abs(fract((a / 6.2831 + 0.5) * n) - 0.5) * 2.2 - 0.25) * step(0.45, h) * smoothstep(inner, inner + 0.3, r);
    float l = line * P_amt;
    vec3 col = vec3(P_light);
    return vec4(col * l + src.rgb * (1.0 - l), l + src.a * (1.0 - l));
}
