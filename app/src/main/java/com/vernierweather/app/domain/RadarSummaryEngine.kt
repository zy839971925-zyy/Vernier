package com.vernierweather.app.domain

import com.vernierweather.app.domain.model.RadarFrameSample
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 雷达回波自然语言一句话研判引擎：
 * 把 30×30 矩阵转译为「距离 + 方位 + 强度 + 趋势」，3 秒可读
 */
object RadarSummaryEngine {

    private data class EchoHotspot(
        val peakVal: Float,
        val centerVal: Float,
        val distKm: Float,
        val bearingDeg: Float,
        val coverageRatio: Float
    )

    fun summarize(frames: List<RadarFrameSample>, activeIndex: Int): String {
        if (frames.isEmpty()) return "正在读取周边降水回波"
        val idx = activeIndex.coerceIn(0, frames.lastIndex)
        val cur = frames[idx]
        val hot = analyzeFrame(cur)

        if (hot.peakVal < 0.11f) {
            return if (cur.isForecast) {
                "周边 ${cur.maxRadiusKm.roundToInt()}km 预计无明显降水"
            } else {
                "周边 ${cur.maxRadiusKm.roundToInt()}km 暂无明显降水回波"
            }
        }

        // Probability-weighted Open-Meteo grids are not observed radar reflectivity.
        if (cur.isForecast) {
            return if (hot.centerVal >= 0.18f || hot.distKm <= 14f) "模式预报：城区附近可能有降水"
            else "模式预报：城区" + compassZh(hot.bearingDeg) + "方向可能有降水"
        }

        val intensityLabel = when {
            hot.peakVal >= 0.72f -> "很强回波"
            hot.peakVal >= 0.52f -> "强回波"
            hot.peakVal >= 0.30f -> "中等回波"
            else -> "弱回波"
        }

        val trendText = if (idx > 0) {
            val prevHot = analyzeFrame(frames[idx - 1])
            val distDelta = hot.distKm - prevHot.distKm
            val peakDelta = hot.peakVal - prevHot.peakVal
            when {
                hot.centerVal >= 0.18f && prevHot.centerVal < 0.11f -> "正移入城区"
                hot.centerVal >= 0.18f && peakDelta > 0.08f -> "正在增强"
                hot.centerVal >= 0.18f && peakDelta < -0.08f -> "逐渐减弱"
                distDelta <= -4f && prevHot.peakVal >= 0.11f -> "正靠近市区"
                distDelta >= 4f && prevHot.peakVal >= 0.11f -> "正逐渐移出"
                else -> "移动缓慢"
            }
        } else {
            "实况观测"
        }

        if (hot.centerVal >= 0.18f || hot.distKm <= 14f) {
            return "城区上空有${intensityLabel} · $trendText"
        }

        val dir = compassZh(hot.bearingDeg)
        val distRounded = ((hot.distKm / 5f).roundToInt() * 5).coerceIn(5, cur.maxRadiusKm.roundToInt())
        return "${dir}方向约 ${distRounded}km 处有${intensityLabel} · $trendText"
    }

    private fun analyzeFrame(frame: RadarFrameSample): EchoHotspot {
        val grid = frame.intensities
        if (grid.size < 900) return EchoHotspot(0f, 0f, 999f, 0f, 0f)
        val rMax = frame.maxRadiusKm
        var peakVal = 0f
        var centerMax = 0f
        var activeCount = 0
        var weightedDist = 0f
        var weightedU = 0f
        var weightedV = 0f
        var weightSum = 0f

        for (gy in 0 until 30) {
            val v = (gy - 14.5f) / 14.5f
            for (gx in 0 until 30) {
                val u = (gx - 14.5f) / 14.5f
                val rNorm = hypot(u, v)
                if (rNorm > 0.98f) continue
                val valI = grid[gy * 30 + gx]
                val dKm = rNorm * rMax
                if (dKm <= 14f && valI > centerMax) centerMax = valI
                if (valI >= 0.11f) {
                    activeCount++
                    if (valI > peakVal) peakVal = valI
                    val w = valI * valI
                    weightedDist += dKm * w
                    weightedU += u * w
                    weightedV += v * w
                    weightSum += w
                }
            }
        }

        if (weightSum <= 0f) return EchoHotspot(peakVal, centerMax, 999f, 0f, 0f)
        val avgDist = weightedDist / weightSum
        val bearing = ((atan2(weightedU, -weightedV) * 180.0 / PI) + 360.0) % 360.0
        return EchoHotspot(
            peakVal = peakVal,
            centerVal = centerMax,
            distKm = avgDist,
            bearingDeg = bearing.toFloat(),
            coverageRatio = activeCount / 700f
        )
    }

    private fun compassZh(deg: Float): String {
        val d = ((deg % 360f) + 360f) % 360f
        return when {
            d < 22.5f || d >= 337.5f -> "正北"
            d < 67.5f -> "东北"
            d < 112.5f -> "正东"
            d < 157.5f -> "东南"
            d < 202.5f -> "正南"
            d < 247.5f -> "西南"
            d < 292.5f -> "正西"
            else -> "西北"
        }
    }
}
