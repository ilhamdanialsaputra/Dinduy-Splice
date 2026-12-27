void main() {
    vec2 uv = (vUv - uBounds.xy) / (uBounds.zw - uBounds.xy);
    if (uv.x < 0.0 || uv.y < 0.0 || uv.x > 1.0 || uv.y > 1.0) { gl_FragColor = vec4(0.0); return; }
    // ujung transisi dijamin persis klip asli (beberapa shader meninggalkan sisa di 0 / 1)
    if (progress <= 0.0001) gl_FragColor = getFromColor(uv);
    else if (progress >= 0.9999) gl_FragColor = getToColor(uv);
    else gl_FragColor = transition(uv);
}
