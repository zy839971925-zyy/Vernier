import CoreHaptics
import Foundation
import UIKit

/// Unified dial + chrome haptic/sound dispatcher (iOS parity with Android
/// `KonghouHapticEngine` + `KonghouSoundEngine`).
///
/// Uses `CoreHaptics` (`CHHapticEngine`) for crisp transient mechanical ticks
/// (`tick`, `anchor`, `midnight`) on supported hardware, automatically handling
/// `stoppedHandler`/`resetHandler` and falling back to `UISelectionFeedbackGenerator`
/// and `UIImpactFeedbackGenerator` on unsupported devices, simulators, or errors.
///
/// Thresholds & invariants:
/// - plain 5° detent ticks cap at ~30 Hz (33 ms minimum gap) during fast spins
/// - sentinel events (now-anchor / midnight-cross) play a stronger double beat
///   and mute plain ticks for 95 ms so the sentinel registers distinctly
/// - the silent switch / silent mode is honored automatically by `DialTickAudio`
/// - `resetThrottle()` clears throttle/protection windows and invalidates any
///   queued sentinel second beat on grab
@MainActor
final class VernierHaptics {
    static let shared = VernierHaptics()

    private let selection = UISelectionFeedbackGenerator()
    private let impact = UIImpactFeedbackGenerator(style: .soft)
    private let supportsCoreHaptics = CHHapticEngine.capabilitiesForHardware().supportsHaptics

    private var engine: CHHapticEngine?
    private var engineStarted = false

    /// Plain-tick throttle: ~30 Hz ceiling (33 ms), matching the dial's
    /// fast-spin cap.
    private var lastTick = TimeInterval.zero
    /// Sentinel protection window (95 ms) after anchor/midnight double beats.
    private var quietUntil = TimeInterval.zero
    /// Generation counter: bumped by `resetThrottle()` so a sentinel's
    /// delayed second beat (asyncAfter) can never fire after a new grab.
    private var generation = 0
    private var pendingSecond: DispatchWorkItem?

    func prepare() {
        selection.prepare()
        impact.prepare()
        _ = startEngineIfNeeded()
    }

    /// Clear throttle + protection state on grab so a drag starting after a
    /// page switch never inherits a stale window or replays a queued beat.
    func resetThrottle() {
        generation += 1
        pendingSecond?.cancel()
        pendingSecond = nil
        lastTick = .zero
        quietUntil = .zero
    }

    /// Haptic-only selection for ordinary buttons/taps: no synthesized click,
    /// so buttons do not inherit the dial's 16 ms mechanical sound.
    func buttonFeedback() {
        selection.selectionChanged()
        selection.prepare()
    }

    /// Unified hour-crossing classification shared by dial, time tape and
    /// radar: now-anchor beats midnight-cross beats plain tick.
    func hour(isNow: Bool, crossedMidnight: Bool) {
        if isNow { anchor() }
        else if crossedMidnight { midnight() }
        else { tick() }
    }

    /// Ordinary detent tick (5° dial steps and all existing call sites):
    /// crisp CoreHaptics transient (or selection fallback) + 16 ms synthesized click.
    func tick() {
        let now = ProcessInfo.processInfo.systemUptime
        guard now >= quietUntil, now - lastTick >= 0.033 else { return }
        lastTick = now
        if !playCoreTransient(intensity: 0.45, sharpness: 0.85) {
            selection.selectionChanged()
            selection.prepare()
        }
        DialTickAudio.playTick()
    }

    /// "Now" anchor sentinel: double beat (26 ms gap) — lighter than midnight,
    /// stronger than a plain tick. Plays haptic + 32 ms warmer click; mutes
    /// plain ticks for 95 ms.
    func anchor() {
        sentinel(gap: 0.026, first: 0.80, second: 0.45, sharpness: 0.72) {
            DialTickAudio.playNowAnchor()
        }
    }

    /// Midnight-cross sentinel: strongest double beat (34 ms gap) — haptic +
    /// 42 ms low thud; mutes plain ticks for 95 ms.
    func midnight() {
        sentinel(gap: 0.034, first: 1.0, second: 0.60, sharpness: 0.38) {
            DialTickAudio.playMidnight()
        }
    }

    /// Soft impact only, no sound, no throttle (refresh-complete & chrome taps).
    func confirm() {
        impact.impactOccurred(intensity: 0.65)
        impact.prepare()
    }

    private func sentinel(
        gap: TimeInterval,
        first: Double,
        second: Double,
        sharpness: Float,
        play: () -> Void
    ) {
        let now = ProcessInfo.processInfo.systemUptime
        guard now >= quietUntil else { return }
        quietUntil = now + 0.095
        lastTick = now

        if !playCoreTransient(intensity: Float(first), sharpness: sharpness) {
            impact.impactOccurred(intensity: first)
            impact.prepare()
        }

        let generator = impact
        let gen = generation
        let work = DispatchWorkItem { [weak self] in
            guard let self, gen == self.generation else { return }
            if !self.playCoreTransient(intensity: Float(second), sharpness: max(0.2, sharpness * 0.85)) {
                generator.impactOccurred(intensity: second)
                generator.prepare()
            }
        }
        pendingSecond?.cancel()
        pendingSecond = work
        DispatchQueue.main.asyncAfter(deadline: .now() + gap, execute: work)
        play()
    }

    private func startEngineIfNeeded() -> Bool {
        guard supportsCoreHaptics else { return false }
        if engine == nil {
            do {
                let created = try CHHapticEngine()
                created.isAutoShutdownEnabled = true
                created.stoppedHandler = { [weak self] _ in
                    Task { @MainActor [weak self] in
                        self?.engineStarted = false
                    }
                }
                created.resetHandler = { [weak self] in
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        self.engineStarted = false
                        _ = self.startEngineIfNeeded()
                    }
                }
                engine = created
            } catch {
                engine = nil
                engineStarted = false
                return false
            }
        }

        guard let engine else { return false }
        if engineStarted { return true }
        do {
            try engine.start()
            engineStarted = true
            return true
        } catch {
            engineStarted = false
            return false
        }
    }

    private func playCoreTransient(intensity: Float, sharpness: Float) -> Bool {
        guard startEngineIfNeeded(), let engine else { return false }
        let clampedIntensity = min(1.0, max(0.05, intensity))
        let clampedSharpness = min(1.0, max(0.0, sharpness))
        let params = [
            CHHapticEventParameter(parameterID: .hapticIntensity, value: clampedIntensity),
            CHHapticEventParameter(parameterID: .hapticSharpness, value: clampedSharpness)
        ]
        let event = CHHapticEvent(eventType: .hapticTransient, parameters: params, relativeTime: 0)
        do {
            let pattern = try CHHapticPattern(events: [event], parameters: [])
            let player = try engine.makePlayer(with: pattern)
            try player.start(atTime: CHHapticTimeImmediate)
            return true
        } catch {
            engineStarted = false
            return false
        }
    }
}
