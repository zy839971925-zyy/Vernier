package com.vernierweather.app.core.optics

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.exp
import kotlin.math.pow

/**
 * Android 13+ (API 33+) AGSL Atmosphere Engine 2.0 physical sky shader mirroring iOS
 * `AtmosphericSkyShader.metal`, with linear-light color mixing, Rayleigh/Mie turbidity
 * scattering, 3-layer perspective clouds with directional Beer-Lambert self-shadowing,
 * spectral stars, 3D phased moon with Earthshine, stochastic StormFlashTimeline lighting,
 * display-referred HDR tone mapping (`uHdrHeadroom`), and triangular dithering.
 *
 * Older devices (API 26-32) and Power Save Mode cleanly skip AGSL and use the existing
 * zero-allocation 6-stop vertical gradient path.
 */
object AtmosphericSkyShader {

    private const val AGSL_SOURCE = """
        uniform float2 uResolution;
        uniform float uTime;
        uniform float2 uSunAnchor;
        uniform float3 uZenithRGB;
        uniform float3 uMidRGB;
        uniform float3 uHorizonRGB;
        uniform float3 uSunGlowRGB;
        uniform float uCloudCover;
        uniform float uStratusRatio;
        uniform float uEastTravel;
        uniform float uHaze;
        uniform float uThunder;
        uniform float uDayWeight;
        uniform float uNightWeight;
        uniform float uLunarPhase;
        uniform float uMoonVisibility;
        uniform float uHdrHeadroom;
        uniform float uSeed;
        uniform float uRainIntensity;

        float hash21(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float valueNoise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + float2(1.0, 0.0));
            float c = hash21(i + float2(0.0, 1.0));
            float d = hash21(i + float2(1.0, 1.0));
            return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
        }

        float3 srgbToLinear(float3 c) {
            return pow(max(c, float3(0.0001)), float3(2.2));
        }

        float3 linearToSrgb(float3 c) {
            return pow(max(c, float3(0.0001)), float3(1.0 / 2.2));
        }

        float cloudFBM(float2 uv, float2 vel, float t, float stratus) {
            float v = 0.0;
            float amp = 0.52;
            float2 shift = float2(vel.x, vel.y * t);
            uv.y *= mix(1.0, 1.85, stratus);
            for (int i = 0; i < 4; i++) {
                v += amp * valueNoise(uv + shift);
                uv = uv * 2.02 + float2(17.1, 31.7);
                shift *= 1.38;
                amp *= 0.50;
            }
            float lowEdge = mix(0.38, 0.22, stratus);
            return smoothstep(lowEdge, 0.84, v);
        }

        float3 spectralStarField(float2 uv, float aspect, float t, float seed) {
            float2 grid = float2(uv.x * aspect * 46.0, uv.y * 46.0);
            float2 cell = floor(grid);
            float2 f = fract(grid) - 0.5;
            float rnd = hash21(cell + float2(seed * 11.3, seed * 5.7));
            if (rnd < 0.962) return float3(0.0);

            float2 jitter = float2(hash21(cell + 13.7), hash21(cell + 29.3)) - 0.5;
            float d = length(f - jitter * 0.55);
            float core = 1.0 - smoothstep(0.015, 0.11, d);
            float altScintillation = 0.45 + 0.55 * smoothstep(0.05, 0.70, uv.y);
            float twinkle = 0.58 + 0.42 * sin(t * (1.2 + fract(rnd * 37.0) * 2.0) * altScintillation + rnd * 62.83);
            float horizonFade = 1.0 - smoothstep(0.06, 0.72, uv.y);

            float temp = fract(rnd * 73.1);
            float3 coolStar = float3(0.66, 0.80, 1.0);
            float3 neutralStar = float3(0.95, 0.97, 1.0);
            float3 warmStar = float3(1.0, 0.86, 0.68);
            float3 starColor = temp < 0.45
                ? mix(coolStar, neutralStar, temp / 0.45)
                : mix(neutralStar, warmStar, (temp - 0.45) / 0.55);

            return starColor * core * twinkle * horizonFade * (0.45 + 0.55 * fract(rnd * 91.0));
        }

        float3 softToneMapSky(float3 cLinear, float hdrHeadroom) {
            cLinear = clamp(cLinear, float3(0.0), float3(6.0));
            float l = dot(cLinear, float3(0.2126, 0.7152, 0.0722));
            float linearPeak = pow(max(hdrHeadroom, 1.0), 2.2);
            float knee = 0.68;
            float over = max(l - knee, 0.0);
            float span = max(linearPeak - knee, 0.12);
            float shoulder = knee + (over * span) / (over + span * 1.35);
            float amount = mix(1.0, shoulder / max(l, 0.0001), smoothstep(knee, knee + 0.35, l));
            float3 mapped = linearToSrgb(cLinear * amount);
            return clamp(mapped, float3(0.0), float3(hdrHeadroom));
        }

        half4 main(float2 fragCoord) {
            float2 safeSize = max(uResolution, float2(1.0));
            float2 uv = fragCoord / safeSize;
            float aspect = safeSize.x / safeSize.y;
            float safeHeadroom = clamp(uHdrHeadroom, 1.0, 2.4);
            float safeCloud = clamp(uCloudCover, 0.0, 1.0);
            float safeStratus = clamp(uStratusRatio, 0.0, 1.0);
            float safeHaze = clamp(uHaze, 0.0, 1.0);
            float safeRain = clamp(uRainIntensity, 0.0, 1.0);
            float safeDay = clamp(uDayWeight, 0.0, 1.0);
            float safeNight = clamp(uNightWeight, 0.0, 1.0);

            float3 zenithLin = srgbToLinear(clamp(uZenithRGB, float3(0.0), float3(1.0)));
            float3 midLin = srgbToLinear(clamp(uMidRGB, float3(0.0), float3(1.0)));
            float3 horizonLin = srgbToLinear(clamp(uHorizonRGB, float3(0.0), float3(1.0)));
            float3 sunGlowLin = srgbToLinear(clamp(uSunGlowRGB, float3(0.0), float3(1.0)));

            // 1. Linear-light non-linear optical airmass sky gradient
            float tUpper = smoothstep(0.0, 0.56, uv.y);
            float tLower = smoothstep(0.42, 1.0, uv.y);
            float3 sky = mix(zenithLin, midLin, tUpper);
            sky = mix(sky, horizonLin, pow(max(tLower, 0.0001), 1.20));

            // 2. Analytical Rayleigh/Mie solar scattering scaled by haze/visibility turbidity
            if (safeDay > 0.01) {
                float2 delta = (uv - uSunAnchor) * float2(aspect, 1.0);
                float dist = length(delta);
                float turbidity = 1.0 + safeHaze * 1.45;
                float clearFactor = (1.0 - safeCloud * 0.62) * safeDay;

                float sunCore = exp(-dist * (14.5 / turbidity)) * 0.36 * clearFactor;
                float coreGlow = exp(-dist * (5.2 / turbidity)) * 0.24 * clearFactor;
                float midScatter = exp(-dist * 2.0) * 0.16 * clearFactor;
                float wideWash = exp(-dist * 0.85) * 0.08 * clearFactor;

                // Only localized solar core/aureole expand into HDR headroom; sky wash stays SDR-safe.
                float hdrSunGain = 1.0 + (safeHeadroom - 1.0) * 0.72;
                sky += sunGlowLin * ((sunCore + coreGlow) * hdrSunGain + midScatter + wideWash);

                float horizonBand = exp(-pow(abs(uv.y - 0.86) / 0.23, 2.0));
                float horizBias = exp(-abs(uv.x - uSunAnchor.x) * 1.35);
                sky += sunGlowLin * horizonBand * (0.05 + 0.11 * horizBias) * clearFactor;
            }

            // 3. Spectral twinkling stars + 3D phased moon with Earthshine & soft halo
            float nightClear = safeNight * (1.0 - safeCloud * 0.82) * (1.0 - safeHaze * 0.65);
            if (nightClear > 0.04) {
                float3 stars = spectralStarField(uv, aspect, uTime, uSeed);
                sky += stars * nightClear * 0.65;
            }

            if (uMoonVisibility > 0.05) {
                float2 moonCenter = float2(0.76, 0.18);
                float2 md = (uv - moonCenter) * float2(aspect, 1.0);
                float mDist = length(md);
                float moonR = 0.028;
                float halo = exp(-mDist * (7.5 - safeHaze * 2.4)) * (0.13 + 0.07 * safeHaze) * uMoonVisibility;
                sky += float3(0.54, 0.68, 0.92) * halo;

                float disc = 1.0 - smoothstep(moonR - 0.002, moonR + 0.003, mDist);
                if (disc > 0.001) {
                    float phaseAngle = uLunarPhase * 6.2831853;
                    float2 normP = md / moonR;
                    float zSphere = sqrt(max(0.0, 1.0 - dot(normP, normP)));
                    float3 normal = float3(normP.x, normP.y, zSphere);
                    float3 lightDir = normalize(float3(sin(phaseAngle), 0.12, -cos(phaseAngle)));
                    float lit = smoothstep(-0.08, 0.14, dot(normal, lightDir));
                    float mare = valueNoise(normP * 3.8 + float2(2.4, 5.1));
                    float3 earthshine = zenithLin * 1.45 + float3(0.012, 0.018, 0.032);
                    float3 sunlit = float3(0.88, 0.91, 0.96) * (0.86 + 0.14 * mare) * (1.0 + (safeHeadroom - 1.0) * 0.28);
                    float3 moonColor = mix(earthshine, sunlit, lit);
                    sky = mix(sky, moonColor, disc * uMoonVisibility * 0.92);
                }
            }

            // 4. 3-layer perspective clouds with directional Beer-Lambert self-shadowing & silver lining
            if (safeCloud > 0.05) {
                // Noise is sampled at uv + shift, so the visible cloud moves opposite the lookup.
                float windShift = -uEastTravel * 0.022;
                float persp = 1.0 + smoothstep(0.0, 0.88, uv.y) * 0.85;
                float2 perspUV = float2(
                    (uv.x - 0.5) * aspect * persp + 0.5,
                    uv.y * 2.10 * (0.85 + 0.35 * uv.y)
                ) + float2(uSeed * 13.7, uSeed * 7.3);

                float cirrus = cloudFBM(perspUV * 1.85 + float2(7.3, 4.1), float2(windShift * 1.55, 0.0014), uTime, 0.22);
                float cumulus = cloudFBM(perspUV, float2(windShift, 0.0024), uTime, safeStratus * 0.72);
                float nimbus = cloudFBM(perspUV * 0.78 + float2(3.1, 11.7), float2(windShift * 0.72, 0.0032), uTime, max(safeStratus, 0.75));

                float2 sunDir2D = normalize((uSunAnchor - uv) * float2(aspect, 1.0) + float2(0.0001, -0.0001));
                float cumulusSunSample = cloudFBM(perspUV + sunDir2D * 0.085, float2(windShift, 0.0024), uTime, safeStratus * 0.72);
                float opticalTau = cumulusSunSample * (1.15 + safeCloud * 1.35 + safeRain * 0.85);
                float selfShadow = exp(-opticalTau);
                float powder = 1.0 - exp(-cumulus * 3.0);

                float combinedCloud = clamp(cumulus * 0.62 + cirrus * 0.24 + nimbus * (0.20 + 0.26 * safeStratus), 0.0, 1.0);
                float verticalMask = 1.0 - smoothstep(0.08, 0.96, uv.y);

                float2 sunDelta = (uv - uSunAnchor) * float2(aspect, 1.0);
                float sunSilver = exp(-length(sunDelta) * 2.7) * safeDay * (1.0 - safeStratus * 0.58) * (1.0 + (safeHeadroom - 1.0) * 0.48);

                float3 cloudBaseDay = mix(midLin * 0.58, float3(0.88, 0.92, 0.98), selfShadow * powder);
                cloudBaseDay = mix(cloudBaseDay, midLin * 0.28, safeRain * 0.68);
                cloudBaseDay += sunGlowLin * sunSilver * 0.26 * (1.0 - cumulus * 0.42);
                float3 cloudNight = mix(midLin * 0.86, horizonLin * 0.76, 0.35);
                float3 cloudTint = mix(cloudBaseDay, cloudNight, safeNight);

                sky = mix(sky, cloudTint, combinedCloud * safeCloud * verticalMask * mix(0.28, 0.46, safeStratus));
            }

            // 5. Beer-Lambert fog/haze extinction strata
            if (safeHaze > 0.04) {
                float opticalDepth = safeHaze * (0.25 + 0.75 * smoothstep(0.22, 1.0, uv.y));
                float transmittance = exp(-opticalDepth * 0.82);
                float3 fogColor = mix(horizonLin * 1.04, midLin * 0.94, 0.25);
                sky = mix(fogColor, sky, transmittance);
            }

            // 6. Stochastic StormFlashTimeline cloud-internal illumination
            if (uThunder > 0.01) {
                float upperFlash = 1.0 - smoothstep(0.02, 0.64, uv.y);
                float localCloud = valueNoise(float2(uv.x * aspect * 2.6 + uSeed * 5.3, uv.y * 3.0));
                float flashHdrGain = 1.0 + (safeHeadroom - 1.0) * 0.55;
                sky += float3(0.56, 0.72, 1.0) * uThunder * upperFlash * (0.50 + 0.50 * localCloud) * 0.32 * flashHdrGain;
            }

            // 7. Display-referred HDR-aware soft tone map + triangular dithering
            sky = softToneMapSky(sky, safeHeadroom);
            float d1 = hash21(fragCoord + fract(uTime * 0.25));
            float d2 = hash21(fragCoord + float2(17.3, 41.9) + fract(uTime * 0.37));
            float dither = (d1 + d2 - 1.0) / 255.0;
            sky = clamp(sky + dither, 0.0, safeHeadroom);
            return half4(sky, 1.0);
        }
    """

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createRuntimeShader(): RuntimeShader = RuntimeShader(AGSL_SOURCE)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun updateUniforms(
        shader: RuntimeShader,
        width: Float,
        height: Float,
        timeSec: Float,
        eastTravel: Float,
        skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame,
        state: WeatherRenderState,
        hdrHeadroom: Float = HdrCapabilityResolver.SDR_HEADROOM,
        thunderGlow: Float? = null
    ) {
        val z = skyFrame.stops[0]
        val m = skyFrame.stops[2]
        val h = skyFrame.stops[4]
        val safeTime = if (timeSec.isFinite()) timeSec else 0f
        val safeSeed = if (state.deterministicSeed.isFinite()) state.deterministicSeed else 0f
        val safeHeadroom = if (hdrHeadroom.isFinite()) {
            hdrHeadroom.coerceIn(HdrCapabilityResolver.SDR_HEADROOM, HdrCapabilityResolver.MAX_UI_SAFE_HEADROOM)
        } else {
            HdrCapabilityResolver.SDR_HEADROOM
        }
        val thunder = when {
            state.thunderstormIntensity <= 0.01f -> 0f
            thunderGlow != null && thunderGlow.isFinite() -> thunderGlow.coerceIn(0f, 1f)
            else -> StormFlashTimeline.sample(safeTime.toDouble(), safeSeed.toDouble()).cloudGlow * state.thunderstormIntensity
        }
        val rainIntensity = when (state.precipitationKind) {
            WeatherPrecipitationKind.DRIZZLE,
            WeatherPrecipitationKind.RAIN,
            WeatherPrecipitationKind.HEAVY_RAIN,
            WeatherPrecipitationKind.SLEET -> state.precipitationIntensity.coerceIn(0f, 1f)
            WeatherPrecipitationKind.NONE,
            WeatherPrecipitationKind.SNOW -> 0f
        }

        shader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("uTime", safeTime)
        shader.setFloatUniform("uSunAnchor", state.solarAnchorX, state.solarAnchorY)
        shader.setFloatUniform("uZenithRGB", ((z ushr 16) and 0xFF) / 255f, ((z ushr 8) and 0xFF) / 255f, (z and 0xFF) / 255f)
        shader.setFloatUniform("uMidRGB", ((m ushr 16) and 0xFF) / 255f, ((m ushr 8) and 0xFF) / 255f, (m and 0xFF) / 255f)
        shader.setFloatUniform("uHorizonRGB", ((h ushr 16) and 0xFF) / 255f, ((h ushr 8) and 0xFF) / 255f, (h and 0xFF) / 255f)
        if (skyFrame.isTwilight) {
            shader.setFloatUniform("uSunGlowRGB", 1.0f, 0.78f, 0.56f)
        } else {
            shader.setFloatUniform("uSunGlowRGB", 1.0f, 0.93f, 0.80f)
        }
        shader.setFloatUniform("uCloudCover", state.cloudCover)
        shader.setFloatUniform("uStratusRatio", state.stratusRatio)
        shader.setFloatUniform("uEastTravel", if (eastTravel.isFinite()) eastTravel else 0f)
        shader.setFloatUniform("uHaze", state.hazeExtinction)
        shader.setFloatUniform("uThunder", thunder)
        shader.setFloatUniform("uDayWeight", state.dayWeight)
        shader.setFloatUniform("uNightWeight", state.nightWeight)
        shader.setFloatUniform("uLunarPhase", state.lunarPhase)
        shader.setFloatUniform("uMoonVisibility", state.moonVisibility)
        shader.setFloatUniform("uHdrHeadroom", safeHeadroom)
        shader.setFloatUniform("uSeed", safeSeed)
        shader.setFloatUniform("uRainIntensity", rainIntensity)
    }

    fun restrainedThunderPulse(elapsedSec: Double): Double {
        val cycle = ((elapsedSec % 7.8) + 7.8) % 7.8
        if (cycle < 0.0 || cycle > 0.42) return 0.0
        val primary = exp(-((cycle - 0.11) / 0.06).pow(2.0))
        val echo = 0.48 * exp(-((cycle - 0.28) / 0.07).pow(2.0))
        return (primary + echo).coerceAtMost(0.85)
    }
}
