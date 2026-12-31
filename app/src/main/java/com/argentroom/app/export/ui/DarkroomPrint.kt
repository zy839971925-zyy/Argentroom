/* Argentroom for Android — wet print under a safelight. GPLv3. */
package com.argentroom.app.export

// All distances are in units of the short side of the print. A single texture
// sample per pixel, no frame history. The paper stays still under the liquid.
internal const val DARKROOM_PRINT_AGSL = """
uniform shader image;
uniform float2 size;
uniform float develop;
uniform float time;
uniform float meter;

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
    float settle = 1.0 - smoothstep(0.0, 1.36, time);
    float contact = smoothstep(0.05, 0.48, time);
    float rock = sin(t * 1.48) * (0.42 + 0.58 * exp(-0.16 * t));
    float fixLight = smoothstep(0.55, 0.99, meter);
    float lamp = 1.0 - smoothstep(0.0, 1.28, length(p / size - float2(0.16, 0.04)));
    float3 red = float3(1.0, 0.32, 0.12);
    float3 bath = float3(0.11, 0.026, 0.025) + red * (0.045 + 0.19 * lamp);
    // Reflected safelight along the far wall, with a brief enlarger exposure.
    float exposure = lineAt(time - 0.35, 0.29);
    float wall = -rim;
    float rail = lineAt(xy.x + 0.31 + 0.07 * rock, 0.18);
    bath += red * (0.048 + rail * 0.22) * lineAt(wall - 0.053, 0.035);
    bath += float3(0.18, 0.055, 0.012) * exposure * lamp;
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

    // A finite wave packet propagates away from the corner that touches down.
    // Alternate crests catch the long lamp and compress the reflected image.
    float2 origin = xy + h * float2(0.61, 0.53);
    float distanceFromDrop = length(origin);
    float phase = distanceFromDrop - max(0.0, time - 0.23) * 0.71;
    float envelope = lineAt(phase, 0.235) * contact * (1.0 - smoothstep(1.65, 2.55, time));
    float ripple = sin(phase * 87.0) * envelope;
    float2 normal = origin / max(distanceFromDrop, 0.001);
    float crest = max(0.0, ripple);
    glint += (0.22 * crest * crest + 0.09 * lineAt(phase + 0.062, 0.008) * envelope);
    float streak = uv.y + uv.x * 0.42 + 0.024 * wave + 0.009 * ripple;
    float reflection = lineAt(streak - 0.58 * sin(0.87 * t - 1.32), 0.054);
    float caustic = lineAt(wave + 0.37 * sin(uv.x * 27.0 + uv.y * 22.0 - t), 0.12);
    glint += (0.032 + 0.093 * lamp) * reflection + 0.049 * caustic * lineAt(wall - 0.10, 0.10);
    glint *= 1.0 - 0.59 * fixLight;

    // The sheet settles off-axis. Keep a slightly wider border on the lower edge.
    float2 centre = float2(0.003 * rock, -0.008 + 0.004 * sin(1.21 * t));
    centre += float2(0.022, -0.055) * settle + normal * ripple * 0.002;
    float twist = (0.014 + 0.005 * rock + 0.041 * settle) / max(h.x, h.y);
    float2 q = xy - centre;
    q += twist * float2(-q.y, q.x);
    float2 photo = (0.77 + 0.024 * settle) * h;
    float2 sheet = photo + float2(0.028, 0.036);
    float edge = roundedBox(q - float2(0.0, 0.008), sheet, 0.003);
    float shadow = roundedBox(q - float2(0.008, 0.022 + 0.029 * settle), sheet, 0.006);
    bath += red * lineAt(edge - 0.006, 0.006 + aa) * (0.10 + 0.08 * rock);
    bath *= 0.38 + 0.62 * smoothstep(-0.007, 0.021, shadow);
    float3 col = bath;
    if (edge < aa) {
        float2 pos = 0.5 + q / (2.0 * photo);
        float2 refractOffset = float2(wave, rock) * (0.00075 + glint * 0.014);
        refractOffset += normal * ripple * 0.0042;
        refractOffset *= 1.0 - 0.85 * fixLight;
        half4 src = image.eval(clamp(pos + refractOffset, 0.002, 0.998) * size);
        float3 rgb = float3(src.rgb) / max(float(src.a), 0.001);
        float lum = dot(rgb, float3(0.2126, 0.7152, 0.0722));
        float grain = noiseAt(floor(pos * size)) - 0.5;
        float depth = develop / 0.90;
        // Coarser emulsion clusters trigger first, then fine silver grain.
        float islands = noiseAt(floor(pos * size / 5.0)) - 0.5;
        float flow = 0.15 * front + grain * 0.048 + islands * 0.034 + 0.027 * wave;
        float onset = 0.055 + 0.38 * lum + flow;
        float emulsion = smoothstep(onset, onset + 0.34, depth);
        float fix = smoothstep(0.47, 1.0, depth);
        float3 paper = float3(0.995, 0.962, 0.868);
        float3 silver = float3(lum) * float3(1.02, 0.88, 0.74);
        float3 layers = smoothstep(float3(0.21, 0.29, 0.37), float3(0.68, 0.76, 0.84),
                                    float3(depth - flow * 0.35));
        float3 dye = mix(silver, rgb, layers);
        float silverBloom = lineAt(depth - onset - 0.12, 0.10);
        dye += float3(0.18, 0.105, 0.056) * silverBloom * (1.0 - lum);
        float border = max(abs(q.x) - photo.x, abs(q.y) - photo.y);
        float3 printColor = mix(paper, dye, emulsion * (1.0 - smoothstep(-aa, aa, border)));
        printColor += grain * (0.009 + 0.052 * (1.0 - fix));
        float3 safe = float3(0.92 + lamp * 0.12, 0.22 + lamp * 0.13, 0.105);
        printColor *= mix(safe, float3(1.0, 0.985, 0.962), fix);
        // A soft moving exposure slit follows measured work, never the UI clock.
        float slit = pos.y + 0.046 * (pos.x - 0.5) - (meter * 1.24 - 0.12);
        float scan = lineAt(slit, 0.006 + aa) * 0.11 + lineAt(slit, 0.072) * 0.055;
        float3 strip = float3(1.0, 0.76, 0.46) * scan * (0.75 + 0.25 * rock);
        printColor += (strip + exposure * 0.22 * lamp) * (1.0 - printColor);
        printColor += red * lineAt(edge + 0.003, aa) * 0.15;
        printColor += float3(1.0, 0.63, 0.33) * lineAt(border, aa) * 0.058;
        col = mix(printColor, bath, smoothstep(-aa, aa, edge));
    }
    // Irregular flecks of trapped air cling to the edge, never over the subject.
    if (wall < 0.09) {
        float2 cell = xy * 30.0;
        float r = noiseAt(floor(cell));
        float2 bubble = fract(cell) - 0.5 + 0.09 * float2(rock, wave);
        float radius = 0.086 + 0.152 * fract(r * 19.73);
        float bubbleEdge = length(bubble) - radius;
        float present = step(0.72, r) * smoothstep(0.0, 0.7, time - 0.83 * r);
        float shine = lineAt(length(bubble + float2(0.36, 0.5) * radius), 0.081);
        glint += present * (lineAt(bubbleEdge, 0.069) * (0.18 - 0.42 * bubble.y) + 0.52 * shine);
        col *= 1.0 - 0.21 * present * (1.0 - smoothstep(-0.06, 0.0, bubbleEdge));
    }
    col += wet * glint * float3(1.0, 0.78, 0.61);
    return half4(half3(clamp(col, 0.0, 1.0) * alpha), half(alpha));
}
"""
