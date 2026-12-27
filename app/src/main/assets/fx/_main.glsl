void main() {
    vec2 uv = (vUv - uBounds.xy) / (uBounds.zw - uBounds.xy);
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) { oColor = texture(uTex, vUv); return; }
    oColor = effect(vec2(uv.x, 1.0 - uv.y));
}
