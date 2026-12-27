precision highp float;
precision highp int;
uniform sampler2D uFrom;
uniform sampler2D uTo;
uniform float progress;
uniform float ratio;
uniform vec4 uBounds;
uniform vec4 uClamp;
varying vec2 vUv;
vec4 getFromColor(vec2 p) { return texture2D(uFrom, clamp(uBounds.xy + clamp(p, 0.0, 1.0) * (uBounds.zw - uBounds.xy), uClamp.xy, uClamp.zw)); }
vec4 getToColor(vec2 p) { return texture2D(uTo, clamp(uBounds.xy + clamp(p, 0.0, 1.0) * (uBounds.zw - uBounds.xy), uClamp.xy, uClamp.zw)); }
