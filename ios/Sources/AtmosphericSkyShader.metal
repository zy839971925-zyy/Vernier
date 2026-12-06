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

static inline float cloudFBM(float2 uv, float2 velocity, float time, float stratusRatio) {
    float v = 0.0;
    float amp = 0.52;
    float2 shift = velocity * time;
    // Domain-stretched stratus vs puffy cumulus
    uv.y *= mix(1.0, 1.85, stratusRatio);
    for (int i = 0; i < 4; ++i) {
        v += amp * valueNoise(uv + shift);
        uv = uv * 2.02 + float2(17.1, 31.7);
        shift *= 1.38;
        amp *= 0.50;
    }
    float lowEdge = mix(0.38, 0.22, stratusRatio);
    return smoothstep(lowEdge, 0.84, v);
}

static inline float starField(float2 uv, float aspect, float time) {
    float2 grid = float2(uv.x * aspect * 46.0, uv.y * 46.0);
    float2 cell = floor(grid);
    float2 f = fract(grid) - 0.5;
    float rnd = hash21(cell);
    if (rnd < 0.965) return 0.0;
    float2 jitter = float2(hash21(cell + 13.7), hash21(cell + 29.3)) - 0.5;
    float d = length(f - jitter * 0.55);
    float core = smoothstep(0.11, 0.015, d);
    float twinkle = 0.58 + 0.42 * sin(time * (1.2 + fract(rnd * 37.0) * 1.8) + rnd * 62.83);
    float horizonFade = smoothstep(0.72, 0.06, uv.y);
    return core * twinkle * horizonFade * (0.45 + 0.55 * fract(rnd * 91.0));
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
    float stratusRatio,
    float windVectorX,
    float hazeIntensity,
    float thunderFlash,
    float dayWeight,
    float nightWeight,
    float lunarPhase,
    float moonVisibility
) {
    float2 safeSize = max(viewSize, float2(1.0));
    float2 uv = position / safeSize;
    float aspect = safeSize.x / safeSize.y;

    // 1. Rayleigh/Mie vertical atmospheric gradient (non-linear optical airmass profile)
    float tUpper = smoothstep(0.0, 0.56, uv.y);
    float tLower = smoothstep(0.42, 1.0, uv.y);
    float3 sky = mix(zenithRGB, midRGB, tUpper);
    sky = mix(sky, horizonRGB, pow(tLower, 1.20));

    // 2. Aspect-corrected 3-layer solar Mie forward scatter + horizon glow
    if (dayWeight > 0.01) {
        float2 delta = (uv - sunAnchor) * float2(aspect, 1.0);
        float dist = length(delta);
        float clearFactor = (1.0 - cloudCover * 0.62) * dayWeight;
        float coreGlow = exp(-dist * 5.6) * 0.28 * clearFactor;
        float midScatter = exp(-dist * 2.1) * 0.19 * clearFactor;
        float wideWash = exp(-dist * 0.85) * 0.10 * clearFactor;
        sky += sunGlowRGB * (coreGlow + midScatter + wideWash);

        float horizonBand = exp(-pow((uv.y - 0.86) / 0.23, 2.0));
        float horizBias = exp(-abs(uv.x - sunAnchor.x) * 1.35);
        sky += sunGlowRGB * horizonBand * (0.06 + 0.13 * horizBias) * clearFactor;
    }

    // 3. Night celestial layer: twinkling starfield + lunar phase disc & halo
    float nightClear = nightWeight * (1.0 - cloudCover * 0.82) * (1.0 - hazeIntensity * 0.65);
    if (nightClear > 0.04) {
        float stars = starField(uv, aspect, time);
        sky += float3(0.86, 0.91, 1.0) * stars * nightClear * 0.62;
    }
    if (moonVisibility > 0.05) {
        float2 moonCenter = float2(0.76, 0.18);
        float2 md = (uv - moonCenter) * float2(aspect, 1.0);
        float mDist = length(md);
        float moonR = 0.028;
        // Soft lunar atmospheric halo
        float halo = exp(-mDist * 7.5) * 0.14 * moonVisibility;
        sky += float3(0.74, 0.82, 0.96) * halo;

        // Disc + approximate phase terminator (0 = new, 0.5 = full)
        float disc = smoothstep(moonR + 0.003, moonR - 0.002, mDist);
        if (disc > 0.001) {
            float phaseAngle = lunarPhase * 6.2831853;
            float2 normP = md / moonR;
            float zSphere = sqrt(max(0.0, 1.0 - dot(normP, normP)));
            float3 normal = float3(normP.x, normP.y, zSphere);
            float3 lightDir = normalize(float3(sin(phaseAngle), 0.12, -cos(phaseAngle)));
            float lit = smoothstep(-0.08, 0.14, dot(normal, lightDir));
            float3 moonColor = mix(zenithRGB * 1.35, float3(0.93, 0.95, 0.98), lit);
            sky = mix(sky, moonColor, disc * moonVisibility * 0.92);
        }
    }

    // 4. Two-layer wind-advected procedural volumetric clouds (high cirrus + main deck)
    if (cloudCover > 0.05) {
        float windVel = clamp(windVectorX, -1.0, 1.0) * 0.022;
        float2 baseUV = float2(uv.x * aspect * 1.28, uv.y * 2.10);
        float mainCloud = cloudFBM(baseUV, float2(windVel, 0.0025), time, stratusRatio);
        float highCloud = cloudFBM(baseUV * 1.75 + float2(7.3, 4.1), float2(windVel * 1.45, 0.0015), time, 0.25);
        float combinedCloud = clamp(mainCloud * 0.78 + highCloud * 0.34, 0.0, 1.0);
        float verticalMask = smoothstep(0.96, 0.08, uv.y);

        // Cloud optical shading: sunlit silver-lining near sun anchor, deeper underside in overcast/night
        float2 sunDelta = (uv - sunAnchor) * float2(aspect, 1.0);
        float sunSilver = exp(-length(sunDelta) * 2.6) * dayWeight * (1.0 - stratusRatio * 0.65);
        float3 cloudDay = mix(float3(0.94, 0.96, 0.99), midRGB * 0.80, cloudCover * 0.60) + sunGlowRGB * sunSilver * 0.22;
        float3 cloudNight = mix(midRGB * 0.92, horizonRGB * 0.85, 0.35);
        float3 cloudTint = mix(cloudDay, cloudNight, nightWeight);
        sky = mix(sky, cloudTint, combinedCloud * cloudCover * verticalMask * mix(0.28, 0.44, stratusRatio));
    }

    // 5. Beer-Lambert atmospheric haze / fog extinction strata
    if (hazeIntensity > 0.04) {
        float opticalDepth = hazeIntensity * (0.25 + 0.75 * smoothstep(0.25, 1.0, uv.y));
        float transmittance = exp(-opticalDepth * 0.78);
        float3 fogColor = mix(horizonRGB * 1.04, midRGB * 0.96, 0.25);
        sky = mix(fogColor, sky, transmittance);
    }

    // 6. Restrained high-altitude thunderstorm cloud-internal illumination (never full-screen strobe)
    if (thunderFlash > 0.01) {
        float upperFlash = smoothstep(0.62, 0.02, uv.y);
        float localCloud = valueNoise(float2(uv.x * aspect * 2.4 + 3.1, uv.y * 2.8));
        sky += float3(0.72, 0.82, 1.0) * thunderFlash * upperFlash * (0.55 + 0.45 * localCloud) * 0.26;
    }

    // 7. 1/255 temporal dithering to eliminate 8-bit banding on wide-gamut iPadOS displays
    float dither = (hash21(position + fract(time * 0.25)) - 0.5) / 255.0;
    sky = clamp(sky + dither, 0.0, 1.0);

    return half4(half3(sky), 1.0h);
}
