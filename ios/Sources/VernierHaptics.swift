import Foundation
import UIKit

/// Unified dial + chrome haptic/sound dispatcher (iOS parity with Android
/// `KonghouHapticEngine` + `KonghouSoundEngine`).
///
/// Every detent event plays haptic + short synthesized click together, in one
/// place, so all call sites (`WeatherDial`, `TimeTape`, `RadarPage`, …) share
/// the same thresholds:
/// - plain 5° detent ticks cap at ~30 Hz (33 ms minimum gap) during fast spins
/// - sentinel events (now-anchor / midnight-cross) play a stronger double beat
///   and mute plain ticks for 95 ms so the sentinel registers distinctly
///   (Android `anchorProtectedUntilMs` parity)
/// - system haptics are honored automatically by the feedback generators
///   (there is no public iOS query for the Settings > Sounds & Haptics toggle)
/// - the silent switch / silent mode is honored automatically by the system
///   sound service (`DialTickAudio`); no `AVAudioSession` is ever created, so
///   nothing plays in the background and no resident session can lag the UI
/// - `resetThrottle()` clears the throttle/protection windows on grab
///   (Android `beginPress` resets stroke timing the same way), so a drag that
///   starts after a page switch never inherits a stale window and never
///   replays a queued sound
@MainActor
final class VernierHaptics {
    static let shared = VernierHaptics()

    private let selection = UISelectionFeedbackGenerator()
    private let impact = UIImpactFeedbackGenerator(style: .soft)

    /// Plain-tick throttle: ~30 Hz ceiling (33 ms), matching the dial's
    /// fast-spin cap. Android gates its normal tick at 16–24 ms; this lane
    /// intentionally uses the slightly gentler 33 ms gap.
    private var lastTick = TimeInterval.zero
    /// Sentinel protection window (95 ms) after anchor/midnight double beats.
    private var quietUntil = TimeInterval.zero
    /// Generation counter: bumped by `resetThrottle()` so a sentinel's
    /// delayed second beat (asyncAfter) can never fire after a new grab.
    private var generation = 0
    private var pendingSecond: DispatchWorkItem?

    func prepare() { selection.prepare() }

    /// Clear throttle + protection state on grab. Selection persists across
    /// gusts; none is ever scheduled by this class beyond the sentinel
    /// double-beat tail, which is bounded (≤34 ms).
    func resetThrottle() {
        generation += 1
        pendingSecond?.cancel()
        pendingSecond = nil
        lastTick = .zero
        quietUntil = .zero
    }

    /// Haptic-only selection for ordinary buttons/taps: same selection
    /// generator as `tick()` but no synthesized click, so buttons do not
    /// inherit the dial's 16 ms mechanical sound.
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
    /// light selection haptic + 16 ms synthesized click, together.
    func tick() {
        let now = ProcessInfo.processInfo.systemUptime
        guard now >= quietUntil, now - lastTick >= 0.033 else { return }
        lastTick = now
        selection.selectionChanged()
        selection.prepare()
        DialTickAudio.playTick()
    }

    /// "Now" anchor sentinel: double beat (26 ms gap, Android parity) —
    /// lighter than midnight, stronger than a plain tick. Plays haptic +
    /// 32 ms warmer click; then mutes plain ticks for 95 ms.
    func anchor() { sentinel(gap: 0.026, first: 0.80, second: 0.45, play: { DialTickAudio.playNowAnchor() }) }

    /// Midnight-cross sentinel: strongest double beat (34 ms gap, Android
    /// parity) — haptic + 42 ms low thud; then mutes plain ticks for 95 ms.
    func midnight() { sentinel(gap: 0.034, first: 1.0, second: 0.60, play: { DialTickAudio.playMidnight() }) }

    /// Unchanged legacy confirm: soft impact only, no sound, no throttle.
    /// Used by refresh-complete and button taps (`WeatherStore`,
    /// `RadarPage`); kept haptic-only by design.
    func confirm() {
        impact.impactOccurred(intensity: 0.65)
        impact.prepare()
    }

    private func sentinel(gap: TimeInterval, first: Double, second: Double, play: () -> Void) {
        let now = ProcessInfo.processInfo.systemUptime
        guard now >= quietUntil else { return }
        quietUntil = now + 0.095
        lastTick = now
        impact.impactOccurred(intensity: first)
        impact.prepare()
        let generator = impact
        let gen = generation
        let work = DispatchWorkItem {
            guard gen == self.generation else { return }
            generator.impactOccurred(intensity: second)
            generator.prepare()
        }
        pendingSecond?.cancel()
        pendingSecond = work
        DispatchQueue.main.asyncAfter(deadline: .now() + gap, execute: work)
        play()
    }
}
