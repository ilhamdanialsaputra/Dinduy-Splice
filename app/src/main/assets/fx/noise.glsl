//#include fnl
vec4 effect(vec2 uv) {
    vec4 src = tex(uv);
    fnl_state st = fnlCreateState(int(P_seed));
    int t = int(P_type + 0.5);
    st.noise_type = t == 0 ? FNL_NOISE_PERLIN : t == 1 ? FNL_NOISE_OPENSIMPLEX2 : t == 2 ? FNL_NOISE_CELLULAR : FNL_NOISE_VALUE;
    st.fractal_type = FNL_FRACTAL_FBM; st.octaves = int(clamp(P_detail, 1.0, 5.0)); st.frequency = 1.0;
    vec2 q = uv * asp() * P_scale;
    float n = fnlGetNoise3D(st, q.x, q.y, uTime * P_speed);
    n = clamp(n * 0.5 * P_contrast + 0.5, 0.0, 1.0);
    vec3 col = P_hue > 0.5 ? hsv(P_hue / 360.0, 0.7, n) : vec3(n);
#if VARIANT == 1   // noise overlay (soft light)
    vec3 c = un(src);
    vec3 o = mix(2.0 * c * col + c * c * (1.0 - 2.0 * col), sqrt(max(c, 0.0)) * (2.0 * col - 1.0) + 2.0 * c * (1.0 - col), step(0.5, col));
    return pm(mix(c, o, P_amt), src.a);
#elif VARIANT == 2 // fog / clouds
    float m = smoothstep(1.0 - P_cover, 1.0 - P_cover + 0.55, n) * P_amt * mix(1.0, smoothstep(0.0, 1.0, uv.y), P_ground);
    vec3 fc = P_hue > 0.5 ? hsv(P_hue / 360.0, 0.35, 1.0) : vec3(0.92, 0.94, 0.97);
    return vec4(fc * m + src.rgb * (1.0 - m), m + src.a * (1.0 - m));
#endif
}
