/* Argentroom for Android — wet print under a safelight. GPLv3. */
package com.argentroom.app.export

// All distances are in units of the short side of the print. A single texture
// sample per pixel, no frame history. The paper stays still under the liquid.
internal const val DARKROOM_PRINT_AGSL = """
uniform shader image;
uniform float2 size;
uniform float develop;
uniform float time;

float noiseAt(float2 p) {
    float3 s = fract(p.xyx * float3(0.1031, 0.1030, 0.0973));
    s += dot(s, s.yzx + 33.33);
    return fract((s.x + s.y) * s.z);
}
float roundedBox(float2 p, float2 h, float r) {
    float2 d = abs(p) - h + r;
    return length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - r;
}
float lineAt(float d, float w) {
    return 1.0 - smoothstep(0.0, w, abs(d));
}
half4 main(float2 p) {
    float side = min(size.x, size.y);
    float aa = 1.15 / side;
    float2 xy = (p - size * 0.5) / side;
    float2 h = size * 0.5 / side;
    float rim = roundedBox(xy, h - 0.006, 0.045);
    float alpha = 1.0 - smoothstep(-aa, aa, rim);
    // As the liquid settles, slow the motion with the frame cadence.
    float t = min(time, 5.0) + 0.48 * clamp(time - 5.0, 0.0, 10.0)
            + 0.20 * max(time - 15.0, 0.0);
    float rock = sin(t * 1.48);
    float lamp = 1.0 - smoothstep(0.0, 1.28, length(p / size - float2(0.16, 0.04)));
    float3 red = float3(1.0, 0.32, 0.12);
    float3 bath = float3(0.11, 0.026, 0.025) + red * (0.045 + 0.19 * lamp);
    float wall = -rim;
    // Enamel lip, fine specular edge and the recessed inner wall.
    bath *= 0.44 + 0.56 * smoothstep(0.014, 0.045, wall);
    bath += red * (0.09 + lamp * 0.51) * lineAt(wall - 0.006, 0.005 + aa);
    bath += float3(0.55, 0.24, 0.15) * lineAt(wall - 0.027, 0.0025 + aa);

    float2 uv = xy / (2.0 * h);
    float wave = sin(uv.x * 9.0 + t * 1.9) + 0.45 * sin(uv.y * 13.0 - t * 1.7);
    float front = uv.y + uv.x * 0.14 + wave * 0.019;
    float wake = front - 0.46 * rock;
    float wet = smoothstep(0.023, 0.034, wall);
    float glint = lineAt(wake, 0.014) * 0.08 + lineAt(wake + 0.026, 0.052) * 0.07;
    glint += 0.14 * lineAt(wall - 0.039 - wave * 0.002, 0.002 + aa);

    // The sheet settles off-axis. Keep a slightly wider border on the lower edge.
    float2 centre = float2(0.003 * rock, -0.008 + 0.004 * sin(1.21 * t));
    float twist = (0.015 + 0.005 * rock) / max(h.x, h.y);
    float2 q = xy - centre;
    q += twist * float2(-q.y, q.x);
    float2 photo = 0.762 * h;
    float2 sheet = photo + float2(0.028, 0.036);
    float edge = roundedBox(q - float2(0.0, 0.008), sheet, 0.003);
    float shadow = roundedBox(q - float2(0.008, 0.022), sheet, 0.006);
    bath *= 0.38 + 0.62 * smoothstep(-0.007, 0.021, shadow);
    float3 col = bath;
    if (edge < aa) {
        float2 pos = 0.5 + q / (2.0 * photo);
        float2 refractOffset = float2(wave, rock) * (0.00075 + glint * 0.014);
        half4 src = image.eval(clamp(pos + refractOffset, 0.002, 0.998) * size);
        float3 rgb = float3(src.rgb) / max(float(src.a), 0.001);
        float lum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
        float grain = noiseAt(floor(pos * size)) - 0.5;
        float depth = develop / 0.90;
        float flow = 0.14 * front + grain * 0.054;
        float onset = 0.055 + 0.38 * lum + flow;
        float emulsion = smoothstep(onset, onset + 0.34, depth);
        float fix = smoothstep(0.47, 1.0, depth);
        float3 paper = float3(0.995, 0.962, 0.868);
        float3 dye = mix(float3(lum) * float3(1.02, 0.86, 0.70), rgb, smoothstep(0.17, 0.83, depth));
        float border = max(abs(q.x) - photo.x, abs(q.y) - photo.y);
        float3 printColor = mix(paper, dye, emulsion * (1.0 - smoothstep(-aa, aa, border)));
        printColor += grain * (0.025 + 0.042 * (1.0 - fix));
        float3 safe = float3(0.92 + lamp * 0.12, 0.22 + lamp * 0.13, 0.105);
        printColor *= mix(safe, float3(1.0, 0.985, 0.962), fix);
        printColor += red * lineAt(edge + 0.003, aa) * 0.15;
        col = mix(printColor, bath, smoothstep(-aa, aa, edge));
    }
    // Irregular flecks of trapped air cling to the edge, never over the subject.
    if (wall < 0.09) {
        float2 cell = xy * 30.0;
        float r = noiseAt(floor(cell));
        float2 bubble = fract(cell) - 0.5 + 0.13 * float2(rock, wave);
        glint += step(0.77, r) * lineAt(length(bubble) - r * 0.22, 0.10)
                 * (0.20 - 0.56 * bubble.y);
    }
    col += wet * glint * float3(1.0, 0.78, 0.61);
    return half4(half3(clamp(col, 0.0, 1.0) * alpha), half(alpha));
}
"""
