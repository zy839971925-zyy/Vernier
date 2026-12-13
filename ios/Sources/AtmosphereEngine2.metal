#include <metal_stdlib>
using namespace metal;

// Vernier Atmosphere Engine 2.0 — Physical Sky & Cloud Pipeline
// Renders via full-screen vertex/fragment pass into .rgba16Float (extendedLinearDisplayP3),
// complementing the SwiftUI [[ stitchable ]] shader in AtmosphericSkyShader.metal.

struct VernierSkyUniforms {
    float4 resolutionAndTime; // xy = drawableSize, z = elapsed, w = highlightPeak
    float4 sunAndWind;        // xy = sunAnchor, z = sunElevationDeg, w = integrated eastward travel
    float4 weights;           // x = dayWeight, y = twilightWeight, z = nightWeight, w = deterministicSeed
    float4 weather;           // x = cloudCover, y = stratusRatio, z = hazeIntensity, w = thunderFlash
    float4 celestial;         // x = lunarPhase, y = moonVisibility, z = edrEnabled, w = rainIntensity
    float4 zenithRGB;         // sRGB zenith stop + pad (converted to linear in fragment)
    float4 midRGB;            // sRGB mid stop + pad
    float4 horizonRGB;        // sRGB horizon stop + pad
    float4 sunGlowRGB;        // sRGB sun glow stop + pad
};

struct SkyVertexOut {
    float4 position [[position]];
    float2 uv;
};

static inline float sanitizeScalar(float v, float fallback) {
    return isfinite(v) ? v : fallback;
}

static inline float3 sanitizeRGB(float3 c) {
    return float3(
        clamp(sanitizeScalar(c.r, 0.0), 0.0, 1.0),
        clamp(sanitizeScalar(c.g, 0.0), 0.0, 1.0),
        clamp(sanitizeScalar(c.b, 0.0), 0.0, 1.0)
    );
}

static inline float3 srgbToLinear(float3 c) {
    float3 s = clamp(c, 0.0, 1.0);
    float3 lo = s / 12.92;
    float3 hi = pow((s + 0.055) / 1.055, float3(2.4));
    return select(hi, lo, s <= 0.04045);
}

static inline float linearLuminance(float3 c) {
    return dot(c, float3(0.2126, 0.7152, 0.0722));
}

// D65 Linear sRGB -> Linear Display P3 conversion matrix
static inline float3 linearSRGBToDisplayP3(float3 c) {
    return float3(
        0.822462 * c.r + 0.177538 * c.g,
        0.033194 * c.r + 0.966806 * c.g,
        0.017083 * c.r + 0.072397 * c.g + 0.910520 * c.b
    );
}

static inline float hash21(float2 p) {
    p = fract(p * float2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

static inline float2 hash22(float2 p) {
    float3 p3 = fract(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.xx + p3.yz) * p3.zy);
}

static inline float gradValueNoise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);

    float2 g00 = hash22(i) * 2.0 - 1.0;
    float2 g10 = hash22(i + float2(1.0, 0.0)) * 2.0 - 1.0;
    float2 g01 = hash22(i + float2(0.0, 1.0)) * 2.0 - 1.0;
    float2 g11 = hash22(i + float2(1.0, 1.0)) * 2.0 - 1.0;

    float v00 = dot(g00, f) * 0.5 + 0.5;
    float v10 = dot(g10, f - float2(1.0, 0.0)) * 0.5 + 0.5;
    float v01 = dot(g01, f - float2(0.0, 1.0)) * 0.5 + 0.5;
    float v11 = dot(g11, f - float2(1.0, 1.0)) * 0.5 + 0.5;

    return mix(mix(v00, v10, u.x), mix(v01, v11, u.x), u.y);
}

// Rotated multi-octave FBM to avoid grid-aligned cloud artifacts
static inline float rotatedCloudFBM(float2 uv, float2 velocity, float time, float stratusRatio, int octaves) {
    float sum = 0.0;
    float amp = 0.50;
    float norm = 0.0;
    float2 p = uv;
    p.y *= mix(1.0, 1.85, stratusRatio);
    float2 shift = float2(velocity.x, velocity.y * time);
    const float2x2 rot = float2x2(0.80, -0.60, 0.60, 0.80);

    for (int i = 0; i < octaves; ++i) {
        sum += amp * gradValueNoise(p + shift);
        norm += amp;
        p = rot * (p * 2.03) + float2(13.7, 29.3);
        shift = rot * (shift * 1.24);
        amp *= 0.50;
    }
    return sum / max(0.001, norm);
}

static inline float henyeyGreenstein(float cosTheta, float g) {
    float g2 = g * g;
    float denom = max(0.002, 1.0 + g2 - 2.0 * g * cosTheta);
    return (1.0 - g2) / (4.0 * 3.14159265 * pow(denom, 1.5));
}

// Multi-magnitude spectral starfield with atmospheric scintillation
static inline float3 spectralStars(float2 uv, float aspect, float time, float seed) {
    float3 accum = float3(0.0);
    float horizonFade = (1.0 - smoothstep(0.05, 0.76, uv.y));
    if (horizonFade <= 0.001) return accum;

    float scintillationAmp = mix(0.18, 0.55, smoothstep(0.05, 0.70, uv.y));

    for (int layer = 0; layer < 2; ++layer) {
        float scale = (layer == 0) ? 38.0 : 66.0;
        float threshold = (layer == 0) ? 0.968 : 0.948;
        float2 grid = float2(uv.x * aspect * scale, uv.y * scale) + float2(seed * 19.3, float(layer) * 41.7);
        float2 cell = floor(grid);
        float2 f = fract(grid) - 0.5;
        float rnd = hash21(cell);
        if (rnd > threshold) {
            float2 jitter = hash22(cell + 17.3) - 0.5;
            float d = length(f - jitter * 0.52);
            float mag = fract(rnd * 97.3);
            float radius = mix(0.07, 0.14, mag) * ((layer == 0) ? 1.0 : 0.72);
            float core = (1.0 - smoothstep(radius * 0.12, radius, d));
            float twinkle = 1.0 - scintillationAmp * (0.5 + 0.5 * sin(time * (1.1 + mag * 2.6) + rnd * 62.83));

            // Spectral temperature tint: cool O/B blue-white to warm K/M amber-white
            float temp = fract(rnd * 53.1);
            float3 starTint = mix(float3(0.74, 0.84, 1.00), float3(1.00, 0.89, 0.76), temp);
            float brightness = ((layer == 0) ? 0.70 : 0.34) * (0.45 + 0.55 * mag);
            accum += starTint * core * twinkle * brightness;
        }
    }
    return accum * horizonFade;
}

// EDR knee at 1.0, SDR knee at 0.92. Both branches are continuous and monotonic.
static inline float3 edrToneMap(float3 linearP3, float highlightPeak, bool edrEnabled) {
    float3 c = max(linearP3, float3(0.0));
    float lum = linearLuminance(c);
    if (edrEnabled && highlightPeak > 1.01) {
        if (lum <= 1.0) return c;
        float headroom = max(0.01, highlightPeak - 1.0);
        float excess = lum - 1.0;
        // Smooth asymptotic shoulder from [1.0, 4.0+] -> [1.0, highlightPeak]
        float mappedExcess = headroom * (excess / (excess + headroom * 0.82 + 0.32));
        float mappedLum = 1.0 + mappedExcess;
        return c * (mappedLum / max(0.0001, lum));
    } else {
        // Gentle SDR filmic rolloff above 0.92 so highlights never hard-clip
        float shoulderStart = 0.92;
        if (lum <= shoulderStart) {
            return c;
        }
        float over = lum - shoulderStart;
        float mappedLum = shoulderStart + (1.0 - shoulderStart) * (over / (over + (1.0 - shoulderStart)));
        return c * (mappedLum / max(0.0001, lum));
    }
}

vertex SkyVertexOut vernierSkyVertex(uint vid [[vertex_id]]) {
    float2 pos;
    if (vid == 0) {
        pos = float2(-1.0, -1.0);
    } else if (vid == 1) {
        pos = float2(3.0, -1.0);
    } else {
        pos = float2(-1.0, 3.0);
    }

    SkyVertexOut out;
    out.position = float4(pos, 0.0, 1.0);
    out.uv = float2((pos.x + 1.0) * 0.5, (1.0 - pos.y) * 0.5);
    return out;
}

fragment float4 vernierSkyFragment(
    SkyVertexOut in [[stage_in]],
    constant VernierSkyUniforms& u [[buffer(0)]]
) {
    float2 drawableSize = max(float2(1.0), float2(
        sanitizeScalar(u.resolutionAndTime.x, 1.0),
        sanitizeScalar(u.resolutionAndTime.y, 1.0)
    ));
    float time = max(0.0, sanitizeScalar(u.resolutionAndTime.z, 0.0));
    float safePeak = clamp(sanitizeScalar(u.resolutionAndTime.w, 1.0), 1.0, 4.0);

    float2 sunAnchor = float2(
        clamp(sanitizeScalar(u.sunAndWind.x, 0.72), 0.0, 1.0),
        clamp(sanitizeScalar(u.sunAndWind.y, 0.30), 0.0, 1.0)
    );
    float sunElevationDeg = clamp(sanitizeScalar(u.sunAndWind.z, 20.0), -90.0, 90.0);
    float eastTravel = sanitizeScalar(u.sunAndWind.w, 0.0);

    float dayWeight = clamp(sanitizeScalar(u.weights.x, 0.0), 0.0, 1.0);
    float twilightWeight = clamp(sanitizeScalar(u.weights.y, 0.0), 0.0, 1.0);
    float nightWeight = clamp(sanitizeScalar(u.weights.z, 0.0), 0.0, 1.0);
    float detSeed = fract(sanitizeScalar(u.weights.w, 0.0));

    float cloudCover = clamp(sanitizeScalar(u.weather.x, 0.0), 0.0, 1.0);
    float stratusRatio = clamp(sanitizeScalar(u.weather.y, 0.5), 0.0, 1.0);
    float hazeIntensity = clamp(sanitizeScalar(u.weather.z, 0.0), 0.0, 1.0);
    float thunderFlash = clamp(sanitizeScalar(u.weather.w, 0.0), 0.0, 1.0);

    float lunarPhase = fract(sanitizeScalar(u.celestial.x, 0.5));
    float moonVisibility = clamp(sanitizeScalar(u.celestial.y, 0.0), 0.0, 1.0);
    bool edrEnabled = sanitizeScalar(u.celestial.z, 0.0) > 0.5 && safePeak > 1.01;
    float rainIntensity = clamp(sanitizeScalar(u.celestial.w, 0.0), 0.0, 1.0);

    // Convert calibrated sRGB stops into linear light before all physical lighting math
    float3 zenithLin = srgbToLinear(sanitizeRGB(u.zenithRGB.xyz));
    float3 midLin = srgbToLinear(sanitizeRGB(u.midRGB.xyz));
    float3 horizonLin = srgbToLinear(sanitizeRGB(u.horizonRGB.xyz));
    float3 sunGlowLin = srgbToLinear(sanitizeRGB(u.sunGlowRGB.xyz));

    float2 uv = in.uv;
    float aspect = drawableSize.x / drawableSize.y;

    // 1. Calibrated Rayleigh airmass vertical gradient (keeps text-zone luminance safe)
    float tUpper = smoothstep(0.0, 0.56, uv.y);
    float tLower = smoothstep(0.42, 1.0, uv.y);
    float3 sky = mix(zenithLin, midLin, tUpper);
    sky = mix(sky, horizonLin, pow(tLower, 1.18));

    // 2. Analytical Rayleigh + Henyey-Greenstein Mie forward scattering around sunAnchor
    float2 sunDelta = (uv - sunAnchor) * float2(aspect, 1.0);
    float sunDist = length(sunDelta);
    float cosTheta = cos(min(3.14159265, sunDist * 1.65));

    float scatterWeight = max(dayWeight, twilightWeight * 0.75);
    float clearSunFactor = (1.0 - cloudCover * 0.68) * (1.0 - rainIntensity * 0.45) * scatterWeight;
    float sunAboveHorizon = smoothstep(-6.0, 4.0, sunElevationDeg);

    if (scatterWeight > 0.01) {
        float rayleighPhase = 0.75 * (1.0 + cosTheta * cosTheta);
        float turbidity = 0.35 + hazeIntensity * 0.85;
        float mieForward = henyeyGreenstein(cosTheta, mix(0.74, 0.56, hazeIntensity));
        float softAureole = clamp(mieForward * 0.14 * turbidity, 0.0, 0.22);

        // Restrained wide wash preserves >= 4.5:1 white-ink contrast across text zones
        float wideWash = exp(-sunDist * 1.15) * 0.065 * rayleighPhase;
        float midScatter = exp(-sunDist * 2.8) * 0.11;
        sky += sunGlowLin * (wideWash + midScatter + softAureole * 0.38) * clearSunFactor * sunAboveHorizon;

        // Twilight / low-sun horizon scattering band
        float horizonHeight = (uv.y - 0.86) / 0.22;
        float horizonBand = exp(-horizonHeight * horizonHeight);
        float horizAzimuth = exp(-abs(uv.x - sunAnchor.x) * 1.45);
        float twilightBoost = mix(0.035, 0.14, twilightWeight);
        sky += sunGlowLin * horizonBand * (0.04 + twilightBoost * horizAzimuth) * clearSunFactor;
    }

    // 3. Night celestial layer: multi-magnitude spectral stars + 3D spherical moon
    float nightClear = nightWeight * (1.0 - cloudCover * 0.84) * (1.0 - hazeIntensity * 0.65);
    if (nightClear > 0.03) {
        float3 stars = spectralStars(uv, aspect, time, detSeed);
        sky += stars * nightClear * 0.72;
    }

    if (moonVisibility > 0.04) {
        float2 moonCenter = float2(0.76, 0.18);
        float2 md = (uv - moonCenter) * float2(aspect, 1.0);
        float mDist = length(md);
        float moonR = 0.028;

        // Soft atmospheric lunar halo
        float halo = exp(-mDist * 7.8) * 0.095 * moonVisibility;
        sky += float3(0.56, 0.68, 0.90) * halo;

        float disc = (1.0 - smoothstep(moonR - 0.0018, moonR + 0.0025, mDist));
        if (disc > 0.001) {
            float phaseAngle = lunarPhase * 6.2831853;
            float2 normP = md / moonR;
            float zSphere = sqrt(max(0.0, 1.0 - dot(normP, normP)));
            float3 normal = normalize(float3(normP.x, normP.y, zSphere));
            float3 lightDir = normalize(float3(sin(phaseAngle), 0.12, -cos(phaseAngle)));
            float ndotl = dot(normal, lightDir);
            float lit = smoothstep(-0.07, 0.12, ndotl);
            // Subtle mare albedo variation + Earthshine on shadowed side
            float mare = 0.86 + 0.14 * gradValueNoise(normP * 3.4 + detSeed * 7.0);
            float3 sunlitMoon = float3(0.86, 0.89, 0.94) * mare;
            float3 earthshine = zenithLin * 1.45 + float3(0.018, 0.024, 0.036);
            float3 moonColor = mix(earthshine, sunlitMoon, lit);
            sky = mix(sky, moonColor, disc * moonVisibility * 0.94);
        }
    }

    // 4. 3-layer perspective volumetric clouds with Beer-Lambert self-shadowing
    float cloudOcclusion = 0.0;
    float sunRimHighlight = 0.0;
    float upperFlashMask = 0.0;

    if (cloudCover > 0.04) {
        // Sample upstream so the visible cloud moves downwind with the particle layer.
        float windShift = -eastTravel * 0.020;
        float2 seedOffset = float2(detSeed * 23.7, detSeed * 11.3);

        // Perspective foreshortening toward horizon
        float horizonProj = mix(1.0, 2.35, smoothstep(0.05, 0.96, uv.y));
        float2 baseUV = float2(uv.x * aspect * 1.25 * mix(1.0, 1.25, smoothstep(0.2, 0.95, uv.y)), uv.y * 1.85 * horizonProj) + seedOffset;

        // Layer A: High wispy cirrus
        float cirrusRaw = rotatedCloudFBM(baseUV * 1.85 + float2(7.3, 4.1), float2(windShift * 1.45, 0.0018), time, 0.72, 3);
        float cirrus = smoothstep(0.50, 0.84, cirrusRaw) * (1.0 - smoothstep(0.05, 0.75, uv.y)) * (1.0 - stratusRatio * 0.55);

        // Layer B: Mid cumulus / altocumulus
        float cumRaw = rotatedCloudFBM(baseUV, float2(windShift, 0.0024), time, stratusRatio * 0.45, 4);
        float cumLow = mix(0.46, 0.28, cloudCover);
        float cumulus = smoothstep(cumLow, 0.86, cumRaw) * (1.0 - stratusRatio * 0.45);

        // Layer C: Low stratus / nimbus deck
        float stratRaw = rotatedCloudFBM(baseUV * 0.72 + float2(3.1, 8.9), float2(windShift * 0.72, 0.0012), time, max(0.65, stratusRatio), 3);
        float stratus = smoothstep(mix(0.48, 0.22, stratusRatio), 0.82, stratRaw) * (0.35 + 0.65 * stratusRatio);

        float verticalMask = (1.0 - smoothstep(0.08, 0.97, uv.y));
        float combinedDensity = clamp((cumulus * 0.68 + stratus * 0.56 + cirrus * 0.28) * verticalMask, 0.0, 1.0);
        upperFlashMask = clamp(cumulus * 0.7 + stratus * 0.6, 0.0, 1.0);

        // Directional sun-towards optical thickness sample for Beer-Lambert self-shadowing
        float2 sunStep = normalize(sunAnchor - uv + float2(1e-4, -1e-4)) * float2(0.032 * aspect, 0.032);
        float shadowSample = rotatedCloudFBM(baseUV + sunStep * 2.2, float2(windShift, 0.0024), time, stratusRatio * 0.55, 3);
        float tau = max(0.0, (shadowSample - 0.32) * 2.4) * (0.5 + 0.8 * cloudCover);
        float beerTransmittance = exp(-tau * mix(1.25, 2.35, stratusRatio));
        float powder = 1.0 - exp(-combinedDensity * 2.6);

        // Lit cloud body vs shadowed base
        float3 cloudLitDay = mix(float3(0.58, 0.64, 0.72), float3(0.84, 0.88, 0.94), powder);
        float3 cloudShadowDay = mix(midLin * 0.48, zenithLin * 0.55, 0.35);
        float3 cloudDay = mix(cloudShadowDay, cloudLitDay, beerTransmittance * (1.0 - rainIntensity * 0.52));

        // Henyey-Greenstein sunlit silver lining near solar direction
        float silverPhase = clamp(henyeyGreenstein(cosTheta, 0.68) * 0.16, 0.0, 0.85);
        float edgeMask = combinedDensity * (1.0 - combinedDensity * 0.65) * exp(-tau * 0.75);
        float silverAmount = silverPhase * edgeMask * scatterWeight * sunAboveHorizon * (1.0 - stratusRatio * 0.60);
        cloudDay += sunGlowLin * silverAmount * 0.55;

        float3 cloudNight = mix(midLin * 0.82, horizonLin * 0.72, 0.35);
        float3 cloudColor = mix(cloudDay, cloudNight, nightWeight);

        float cloudAlpha = clamp(combinedDensity * cloudCover * mix(0.32, 0.54, stratusRatio), 0.0, 0.72);
        cloudOcclusion = clamp(combinedDensity * (0.35 + 0.65 * cloudCover), 0.0, 1.0);
        sunRimHighlight = silverAmount * cloudCover;

        sky = mix(sky, cloudColor, cloudAlpha);
    }

    // 5. Localized EDR Highlights (strictly localized; SDR backdrop behind text stays <= 1.0)
    if (dayWeight + twilightWeight > 0.02 && sunAboveHorizon > 0.02) {
        float sunVis = (1.0 - cloudOcclusion * 0.82) * (1.0 - hazeIntensity * 0.55) * (1.0 - rainIntensity * 0.75) * sunAboveHorizon;
        // Solar disc + tight inner corona
        float disc = (1.0 - smoothstep(0.008, 0.026, sunDist));
        float innerCorona = exp(-sunDist * 16.0) * 0.48;
        float edrBoost = edrEnabled ? mix(0.35, safePeak - 0.65, 0.85) : 0.28;
        float solarEmission = (disc * 1.45 + innerCorona) * sunVis * scatterWeight * (1.0 + edrBoost);
        sky += sunGlowLin * solarEmission;
    }

    if (edrEnabled && sunRimHighlight > 0.01) {
        float rimPower = min(1.8, (safePeak - 1.0) * 0.55);
        sky += sunGlowLin * sunRimHighlight * rimPower;
    }

    // 6. Beer-Lambert distance / altitude haze & fog extinction
    float effectiveHaze = clamp(hazeIntensity + rainIntensity * 0.22, 0.0, 1.0);
    if (effectiveHaze > 0.03) {
        float opticalDepth = effectiveHaze * (0.22 + 0.78 * smoothstep(0.22, 1.0, uv.y));
        float transmittance = exp(-opticalDepth * 0.82);
        float3 fogColor = mix(horizonLin * 0.96, midLin * 0.90, 0.28);
        sky = mix(fogColor, sky, transmittance);
    }

    // 7. Storm cloud-internal lightning core (non-periodic timeline from CPU)
    if (thunderFlash > 0.005) {
        float upperArc = (1.0 - smoothstep(0.02, 0.68, uv.y));
        float cellStructure = gradValueNoise(float2(uv.x * aspect * 2.6 + detSeed * 13.0, uv.y * 3.1));
        float coreBoost = edrEnabled ? mix(0.45, min(2.2, safePeak * 0.75), thunderFlash) : 0.32;
        float3 flashTint = float3(0.68, 0.80, 1.0);
        sky += flashTint * thunderFlash * upperArc * (0.35 + 0.65 * upperFlashMask) * (0.55 + 0.45 * cellStructure) * coreBoost;
    }

    // 8. Convert linear sRGB lighting result to linear Display P3
    float3 p3Linear = linearSRGBToDisplayP3(sky);

    // 9. Display-referred tone mapping (SDR <= 0.92 untouched; EDR maps smoothly up to safePeak)
    p3Linear = edrToneMap(p3Linear, safePeak, edrEnabled);

    // 10. Triangular temporal dithering (1/1023 on 10-bit+ EDR, 1/255 on 8-bit SDR)
    float n1 = hash21(in.position.xy + fract(time * 0.37));
    float n2 = hash21(in.position.xy + float2(19.31, 7.13) + fract(time * 0.53));
    float triDither = (n1 + n2 - 1.0) * (edrEnabled ? (1.0 / 1023.0) : (1.0 / 255.0));

    float maxBound = edrEnabled ? safePeak : 1.0;
    p3Linear = clamp(p3Linear + triDither, float3(0.0), float3(maxBound));

    return float4(p3Linear, 1.0);
}
