package com.vernierweather.app.core.optics

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.PowerManager
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.function.Consumer

/**
 * Pure, JVM-testable HDR headroom resolver matching Vernier's UI-safe contrast policy.
 *
 * Ensures SDR text contrast never degrades by falling back to 1.0f under Power Save,
 * non-HDR panels, pre-API-34 devices, insufficient real headroom (< 1.15f), or critical
 * thermal throttling, while capping UI-safe headroom to 2.4f (and 1.5f on severe thermal).
 */
object HdrCapabilityResolver {
    const val SDR_HEADROOM = 1.0f
    const val MIN_VALID_HDR_RATIO = 1.15f
    const val SEVERE_THERMAL_CAP = 1.5f
    const val MAX_UI_SAFE_HEADROOM = 2.4f
    const val MAX_WINDOW_DESIRED_HEADROOM = 2.2f

    // Mirror PowerManager.THERMAL_STATUS_* constants so pure JVM tests work cleanly
    // without touching Android runtime stubs.
    private const val THERMAL_STATUS_SEVERE = 3
    private const val THERMAL_STATUS_CRITICAL = 4

    fun resolveHdrHeadroom(
        sdkInt: Int,
        isHdrDisplay: Boolean,
        reportedRatio: Float,
        isPowerSave: Boolean,
        thermalStatus: Int
    ): Float {
        if (isPowerSave || !isHdrDisplay || sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return SDR_HEADROOM
        }
        if (!reportedRatio.isFinite() || reportedRatio < MIN_VALID_HDR_RATIO) {
            return SDR_HEADROOM
        }
        if (thermalStatus >= THERMAL_STATUS_CRITICAL) {
            return SDR_HEADROOM
        }
        val cap = if (thermalStatus >= THERMAL_STATUS_SEVERE) {
            SEVERE_THERMAL_CAP
        } else {
            MAX_UI_SAFE_HEADROOM
        }
        return reportedRatio.coerceIn(SDR_HEADROOM, minOf(MAX_UI_SAFE_HEADROOM, cap))
    }
}

/**
 * Bridges Android Display HDR capability queries (API 26+ `Display.isHdr`, API 34+
 * `Display.hdrSdrRatio` + listener, API 35+ `Window.desiredHdrHeadroom`) and thermal
 * state (`PowerManager` API 29+) to Vernier's window color mode and shader headroom.
 */
class AndroidDisplayHdrHelper(
    private val activity: Activity,
    private val onHeadroomChanged: (Float) -> Unit
) {
    private val powerManager: PowerManager? =
        activity.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainExecutor = ContextCompat.getMainExecutor(activity)

    private var physicalSkyActive: Boolean = false
    private var isPowerSave: Boolean = powerManager?.isPowerSaveMode == true

    private var registeredDisplay: Display? = null
    private var hdrRatioListener: Consumer<Display>? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    var currentHeadroom: Float = HdrCapabilityResolver.SDR_HEADROOM
        private set

    fun updatePolicy(physicalSkyActive: Boolean, isPowerSaveMode: Boolean) {
        this.physicalSkyActive = physicalSkyActive
        this.isPowerSave = isPowerSaveMode
        refresh()
    }

    fun startListening() {
        val display = currentDisplay()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            display != null &&
            hdrRatioListener == null
        ) {
            val listener = Consumer<Display> { refresh() }
            runCatching {
                display.registerHdrSdrRatioChangedListener(mainExecutor, listener)
                registeredDisplay = display
                hdrRatioListener = listener
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && thermalListener == null) {
            val listener = PowerManager.OnThermalStatusChangedListener { refresh() }
            runCatching {
                powerManager?.addThermalStatusListener(mainExecutor, listener)
                thermalListener = listener
            }
        }
        refresh()
    }

    fun stopListening() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val listener = hdrRatioListener
            val display = registeredDisplay
            if (listener != null && display != null) {
                runCatching { display.unregisterHdrSdrRatioChangedListener(listener) }
            }
            hdrRatioListener = null
            registeredDisplay = null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener
            if (listener != null) {
                runCatching { powerManager?.removeThermalStatusListener(listener) }
            }
            thermalListener = null
        }
    }

    fun refresh() {
        val display = currentDisplay()
        val isHdrDisplay = display?.isHdr == true
        val reportedRatio = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            display != null &&
            display.isHdrSdrRatioAvailable
        ) {
            display.hdrSdrRatio
        } else {
            HdrCapabilityResolver.SDR_HEADROOM
        }
        val thermalStatus = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }
        val powerSave = isPowerSave || (powerManager?.isPowerSaveMode == true)

        val resolvedHeadroom = HdrCapabilityResolver.resolveHdrHeadroom(
            sdkInt = Build.VERSION.SDK_INT,
            isHdrDisplay = isHdrDisplay,
            reportedRatio = reportedRatio,
            isPowerSave = powerSave,
            thermalStatus = thermalStatus
        )

        val wantsHdrWindow = physicalSkyActive && isHdrDisplay && !powerSave
        val targetColorMode = if (wantsHdrWindow) {
            ActivityInfo.COLOR_MODE_HDR
        } else {
            ActivityInfo.COLOR_MODE_DEFAULT
        }
        val window = activity.window
        if (window != null) {
            if (window.colorMode != targetColorMode) {
                window.colorMode = targetColorMode
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val desired = if (wantsHdrWindow) {
                    resolvedHeadroom.coerceIn(
                        HdrCapabilityResolver.SDR_HEADROOM,
                        HdrCapabilityResolver.MAX_WINDOW_DESIRED_HEADROOM
                    )
                } else {
                    0.0f
                }
                if (window.desiredHdrHeadroom != desired) {
                    window.desiredHdrHeadroom = desired
                }
            }
        }

        val effectiveHeadroom = if (physicalSkyActive) {
            resolvedHeadroom
        } else {
            HdrCapabilityResolver.SDR_HEADROOM
        }
        if (currentHeadroom != effectiveHeadroom) {
            currentHeadroom = effectiveHeadroom
            onHeadroomChanged(effectiveHeadroom)
        }
    }

    private fun currentDisplay(): Display? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager?.defaultDisplay
        }
    }
}

@Composable
fun rememberDisplayHdrHeadroom(
    activity: Activity,
    physicalSkyActive: Boolean,
    isPowerSaveMode: Boolean
): Float {
    var hdrHeadroom by remember { mutableFloatStateOf(HdrCapabilityResolver.SDR_HEADROOM) }
    val helper = remember(activity) {
        AndroidDisplayHdrHelper(activity) { updated ->
            hdrHeadroom = updated
        }
    }
    LaunchedEffect(helper, physicalSkyActive, isPowerSaveMode) {
        helper.updatePolicy(physicalSkyActive = physicalSkyActive, isPowerSaveMode = isPowerSaveMode)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, helper) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> helper.startListening()
                Lifecycle.Event.ON_STOP -> helper.stopListening()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            helper.startListening()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            helper.stopListening()
        }
    }
    return hdrHeadroom
}
