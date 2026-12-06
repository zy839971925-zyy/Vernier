#!/usr/bin/env bash
# Exports luminance directly from the Android weather engine for native SwiftUI playback.
set -euo pipefail
cd "$(dirname "$0")/../.."
base=app/src/main/java/com/vernierweather/app
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
mkdir -p ios/Resources
sed '/import androidx.compose.runtime.Immutable/d; /@Immutable/d' \
    "$base/core/matrix/DotMatrixWeatherEngine.kt" > "$scratch/Engine.kt"
{
  echo 'package com.vernierweather.app.domain.model'
  sed -n '/^enum class WeatherGlyphType {/,/^}/p' "$base/domain/model/WeatherModels.kt"
} > "$scratch/Types.kt"
cat > "$scratch/Export.kt" <<'KOTLIN'
import com.vernierweather.app.core.matrix.*
import com.vernierweather.app.domain.model.WeatherGlyphType
import java.io.DataOutputStream
import java.io.File
import kotlin.math.roundToInt

fun main(args: Array<String>) {
    val engine = DotMatrixWeatherEngine()
    val samples = 240
    val sampleRate = 24
    DataOutputStream(File(args.single()).outputStream().buffered()).use { out ->
        out.writeBytes("VMA1")
        out.writeShort(engine.count)
        out.writeShort(samples)
        out.writeShort(sampleRate)
        out.writeShort(WeatherGlyphType.entries.size)
        for (dot in 0 until engine.count) {
            out.writeShort((engine.ux[dot] * 10000).roundToInt())
            out.writeShort((engine.vy[dot] * 10000).roundToInt())
        }
        for (type in WeatherGlyphType.entries) {
            out.writeUTF(type.name)
            val intensity = when (type) {
                WeatherGlyphType.HEAVY_RAIN, WeatherGlyphType.THUNDERSTORM -> 10f
                WeatherGlyphType.LIGHT_RAIN, WeatherGlyphType.SLEET, WeatherGlyphType.SNOW -> 2f
                else -> 0f
            }
            val params = WeatherVisualParams(type = type, precipMmHr = intensity,
                windSpeedKmh = if (type == WeatherGlyphType.WINDY_DUST) 42f else 9f,
                precipProb = if (intensity > 0f) .75f else 0f,
                isDust = type == WeatherGlyphType.WINDY_DUST)
            val scene = DotMatrixWeatherEngine()
            scene.setWeatherType(type, 1, false)
            fun writeFrame(time: Float, animate: Boolean) {
                scene.evaluateFrame(params, time, animate)
                for (dot in 0 until scene.count) {
                    out.writeByte((scene.currentL[dot].coerceIn(0f, 1f) * 255).roundToInt())
                }
            }
            writeFrame(0f, false)
            for (frame in 0 until samples) writeFrame(frame.toFloat() / sampleRate, true)
        }
    }
}
KOTLIN
"${KOTLINC:-kotlinc}" "$scratch/Engine.kt" "$scratch/Types.kt" "$scratch/Export.kt" \
    -include-runtime -d "$scratch/export.jar"
java -jar "$scratch/export.jar" ios/Resources/VernierMatrix.vma
