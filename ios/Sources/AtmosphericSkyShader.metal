#include <metal_stdlib>
using namespace metal;

static inline float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

static inline float valueNoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

static inline float softCloudFBM(float2 uv, float time) {
    float v = 0.0;
    float amp = 0.52;
    float2 shift = float2(time * 0.016, time * 0.0035);
    for (int i = 0; i < 3; ++i) {
        v += amp * valueNoise(uv + shift);
        uv = uv * 2.03 + float2(17.1, 31.7);
        shift *= 1.45;
        amp *= 0.5;
    }
    return smoothstep(0.30, 0.84, v);
}

[[ stitchable ]] half4 vernierPhysicalSky(
    float2 position,
    half4 currentColor,
    float2 viewSize,
    float time,
    float2 sunAnchor,
    float3 zenithRGB,
    float3 midRGB,
    float3 horizonRGB,
    float3 sunGlowRGB,
    float cloudCover,
    float hazeIntensity,
    float thunderFlash,
    float dayWeight
) {
    float2 safeSize = max(viewSize, float2(1.0));
    float2 uv = position / safeSize;
    float aspect = safeSize.x / safeSize.y;

    // 1. Non-linear vertical atmospheric sky layers
    float tUpper = smoothstep(0.0, 0.56, uv.y);
    float tLower = smoothstep(0.44, 1.0, uv.y);
    float3 sky = mix(zenithRGB, midRGB, tUpper);
    sky = mix(sky, horizonRGB, pow(tLower, 1.22));

    // 2. Aspect-corrected 3-layer solar Mie forward scatter glow
    if (dayWeight > 0.01) {
        float2 delta = (uv - sunAnchor) * float2(aspect, 1.0);
        float dist = length(delta);
        float clearFactor = (1.0 - cloudCover * 0.62) * dayWeight;
        float coreGlow = exp(-dist * 5.2) * 0.30 * clearFactor;
        float midScatter = exp(-dist * 2.0) * 0.20 * clearFactor;
        float wideWash = exp(-dist * 0.85) * 0.11 * clearFactor;
        sky += sunGlowRGB * (coreGlow + midScatter + wideWash);

        // Directional warm horizon band
        float horizonBand = exp(-pow((uv.y - 0.86) / 0.24, 2.0));
        float horizBias = exp(-abs(uv.x - sunAnchor.x) * 1.35);
        sky += sunGlowRGB * horizonBand * (0.06 + 0.13 * horizBias) * clearFactor;
    }

    // 3. Volumetric soft cloud veil
    if (cloudCover > 0.05) {
        float2 cloudUV = float2(uv.x * aspect * 1.32, uv.y * 2.15);
        float cloud = softCloudFBM(cloudUV, time);
        float verticalMask = smoothstep(0.95, 0.10, uv.y);
        float3 cloudTint = mix(float3(0.95, 0.97, 0.99), midRGB * 0.82, cloudCover * 0.62);
        sky = mix(sky, cloudTint, cloud * cloudCover * verticalMask * 0.34);
    }

    // 4. Dual atmospheric haze strata
    if (hazeIntensity > 0.05) {
        float band1 = exp(-pow((uv.y - 0.62) / 0.16, 2.0));
        float band2 = exp(-pow((uv.y - 0.84) / 0.14, 2.0));
        sky = mix(sky, horizonRGB * 1.04, (band1 * 0.48 + band2 * 0.78) * hazeIntensity * 0.32);
    }

    // 5. High-altitude thunderstorm soft sheet glow
    if (thunderFlash > 0.01) {
        float upperFlash = smoothstep(0.65, 0.0, uv.y);
        sky += float3(0.75, 0.84, 1.0) * thunderFlash * upperFlash * 0.30;
    }

    // 6. 1/255 dithering to eliminate 8-bit color banding on iPadOS displays
    float dither = (hash21(position + fract(time)) - 0.5) / 255.0;
    sky = clamp(sky + dither, 0.0, 1.0);

    return half4(half3(sky), 1.0h);
}
