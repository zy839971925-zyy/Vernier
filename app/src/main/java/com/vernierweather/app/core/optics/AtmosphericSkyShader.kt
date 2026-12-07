package com.vernierweather.app.core.optics

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.ShaderBrush
import kotlin.math.exp
import kotlin.math.pow

/**
 * Android 13+ (API 33+) AGSL physical sky shader mirroring iOS `AtmosphericSkyShader.metal`.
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
        uniform float uWindVectorX;
        uniform float uHaze;
        uniform float uThunder;
        uniform float uDayWeight;
        uniform float uNightWeight;
        uniform float uLunarPhase;
        uniform float uMoonVisibility;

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

        float cloudFBM(float2 uv, float2 vel, float t, float stratus) {
            float v = 0.0;
            float amp = 0.52;
            float2 shift = vel * t;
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

        float starField(float2 uv, float aspect, float t) {
            float2 grid = float2(uv.x * aspect * 44.0, uv.y * 44.0);
            float2 cell = floor(grid);
            float2 f = fract(grid) - 0.5;
            float rnd = hash21(cell);
            if (rnd < 0.966) return 0.0;
            float2 jitter = float2(hash21(cell + 13.7), hash21(cell + 29.3)) - 0.5;
            float d = length(f - jitter * 0.55);
            float core = 1.0 - smoothstep(0.015, 0.11, d);
            float twinkle = 0.58 + 0.42 * sin(t * (1.2 + fract(rnd * 37.0) * 1.8) + rnd * 62.83);
            float horizonFade = 1.0 - smoothstep(0.06, 0.72, uv.y);
            return core * twinkle * horizonFade * (0.45 + 0.55 * fract(rnd * 91.0));
        }

        float3 softToneMapSky(float3 c) {
            c = clamp(c, float3(0.0), float3(4.0));
            float l = dot(c, float3(0.2126, 0.7152, 0.0722));
            float knee = 0.70;
            float over = max(l - knee, 0.0);
            float shoulder = knee + over / (1.0 + over * 1.55);
            float amount = mix(1.0, shoulder / max(l, 0.0001), smoothstep(knee, 1.05, l));
            return c * amount;
        }

        half4 main(float2 fragCoord) {
            float2 safeSize = max(uResolution, float2(1.0));
            float2 uv = fragCoord / safeSize;
            float aspect = safeSize.x / safeSize.y;

            float tUpper = smoothstep(0.0, 0.56, uv.y);
            float tLower = smoothstep(0.42, 1.0, uv.y);
            float3 sky = mix(uZenithRGB, uMidRGB, tUpper);
            sky = mix(sky, uHorizonRGB, pow(tLower, 1.20));

            if (uDayWeight > 0.01) {
                float2 delta = (uv - uSunAnchor) * float2(aspect, 1.0);
                float dist = length(delta);
                float clearFactor = (1.0 - uCloudCover * 0.62) * uDayWeight;
                float coreGlow = exp(-dist * 5.6) * 0.28 * clearFactor;
                float midScatter = exp(-dist * 2.1) * 0.19 * clearFactor;
                float wideWash = exp(-dist * 0.85) * 0.10 * clearFactor;
                sky += uSunGlowRGB * (coreGlow + midScatter + wideWash);

                float horizonBand = exp(-pow((uv.y - 0.86) / 0.23, 2.0));
                float horizBias = exp(-abs(uv.x - uSunAnchor.x) * 1.35);
                sky += uSunGlowRGB * horizonBand * (0.06 + 0.13 * horizBias) * clearFactor;
            }

            float nightClear = uNightWeight * (1.0 - uCloudCover * 0.82) * (1.0 - uHaze * 0.65);
            if (nightClear > 0.04) {
                float stars = starField(uv, aspect, uTime);
                sky += float3(0.86, 0.91, 1.0) * stars * nightClear * 0.62;
            }

            if (uMoonVisibility > 0.05) {
                float2 moonCenter = float2(0.76, 0.18);
                float2 md = (uv - moonCenter) * float2(aspect, 1.0);
                float mDist = length(md);
                float moonR = 0.028;
                float halo = exp(-mDist * 7.5) * 0.14 * uMoonVisibility;
                sky += float3(0.74, 0.82, 0.96) * halo;

                float disc = 1.0 - smoothstep(moonR - 0.002, moonR + 0.003, mDist);
                if (disc > 0.001) {
                    float phaseAngle = uLunarPhase * 6.2831853;
                    float2 normP = md / moonR;
                    float zSphere = sqrt(max(0.0, 1.0 - dot(normP, normP)));
                    float3 normal = float3(normP.x, normP.y, zSphere);
                    float3 lightDir = normalize(float3(sin(phaseAngle), 0.12, -cos(phaseAngle)));
                    float lit = smoothstep(-0.08, 0.14, dot(normal, lightDir));
                    float3 moonColor = mix(uZenithRGB * 1.35, float3(0.93, 0.95, 0.98), lit);
                    sky = mix(sky, moonColor, disc * uMoonVisibility * 0.92);
                }
            }

            if (uCloudCover > 0.05) {
                float windVel = clamp(uWindVectorX, -1.0, 1.0) * 0.022;
                float2 baseUV = float2(uv.x * aspect * 1.28, uv.y * 2.10);
                float mainCloud = cloudFBM(baseUV, float2(windVel, 0.0025), uTime, uStratusRatio);
                float highCloud = cloudFBM(baseUV * 1.75 + float2(7.3, 4.1), float2(windVel * 1.45, 0.0015), uTime, 0.25);
                float combinedCloud = clamp(mainCloud * 0.78 + highCloud * 0.34, 0.0, 1.0);
                float verticalMask = 1.0 - smoothstep(0.08, 0.96, uv.y);
                float2 sunDelta = (uv - uSunAnchor) * float2(aspect, 1.0);
                float sunSilver = exp(-length(sunDelta) * 2.6) * uDayWeight * (1.0 - uStratusRatio * 0.65);
                float3 cloudDay = mix(float3(0.94, 0.96, 0.99), uMidRGB * 0.80, uCloudCover * 0.60) + uSunGlowRGB * sunSilver * 0.22;
                float3 cloudNight = mix(uMidRGB * 0.92, uHorizonRGB * 0.85, 0.35);
                float3 cloudTint = mix(cloudDay, cloudNight, uNightWeight);
                sky = mix(sky, cloudTint, combinedCloud * uCloudCover * verticalMask * mix(0.28, 0.44, uStratusRatio));
            }

            if (uHaze > 0.04) {
                float opticalDepth = uHaze * (0.25 + 0.75 * smoothstep(0.25, 1.0, uv.y));
                float transmittance = exp(-opticalDepth * 0.78);
                float3 fogColor = mix(uHorizonRGB * 1.04, uMidRGB * 0.96, 0.25);
                sky = mix(fogColor, sky, transmittance);
            }

            if (uThunder > 0.01) {
                float upperFlash = 1.0 - smoothstep(0.02, 0.62, uv.y);
                float localCloud = valueNoise(float2(uv.x * aspect * 2.4 + 3.1, uv.y * 2.8));
                sky += float3(0.72, 0.82, 1.0) * uThunder * upperFlash * (0.55 + 0.45 * localCloud) * 0.26;
            }

            sky = softToneMapSky(sky);
            float dither = (hash21(fragCoord + fract(uTime * 0.25)) - 0.5) / 255.0;
            sky = clamp(sky + dither, 0.0, 1.0);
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
        skyFrame: AtmosphericOpticsEngine.SkyOpticalFrame,
        state: WeatherRenderState
    ): Unit {
        val z = skyFrame.stops[0]
        val m = skyFrame.stops[2]
        val h = skyFrame.stops[4]
        val thunder = if (state.thunderstormIntensity > 0.01f) {
            restrainedThunderPulse(timeSec.toDouble()).toFloat() * state.thunderstormIntensity
        } else 0f

        shader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("uTime", timeSec)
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
        shader.setFloatUniform("uWindVectorX", state.windVectorX)
        shader.setFloatUniform("uHaze", state.hazeExtinction)
        shader.setFloatUniform("uThunder", thunder)
        shader.setFloatUniform("uDayWeight", state.dayWeight)
        shader.setFloatUniform("uNightWeight", state.nightWeight)
        shader.setFloatUniform("uLunarPhase", state.lunarPhase)
        shader.setFloatUniform("uMoonVisibility", state.moonVisibility)
    }

    fun restrainedThunderPulse(elapsedSec: Double): Double {
        val cycle = ((elapsedSec % 7.8) + 7.8) % 7.8
        if (cycle < 0.0 || cycle > 0.42) return 0.0
        val primary = exp(-((cycle - 0.11) / 0.06).pow(2.0))
        val echo = 0.48 * exp(-((cycle - 0.28) / 0.07).pow(2.0))
        return (primary + echo).coerceAtMost(0.85)
    }
}
