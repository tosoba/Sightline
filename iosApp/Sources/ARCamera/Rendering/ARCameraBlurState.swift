import Shared

/// Owns the `ArBlurAnimator` and the frozen-frame debug state. `ARCameraRenderer` guards every
/// access with its camera lock, so this type itself stays lock-free and Metal-free (and therefore
/// testable without a GPU).
final class ARCameraBlurState {
    private static let blurAnimationFrames: Float = 18

    private let animator = ArBlurAnimator()
    private var frozenFrame: ArBlurFrame?
    private var contrastingColor: (red: Float, green: Float, blue: Float)?

    func setBlurEnabled(_ enabled: Bool, animated: Bool) {
        frozenFrame = nil
        animator.setBlurEnabled(enabled: enabled, animated: animated)
    }

    func setContrastingColor(red: Float, green: Float, blue: Float) {
        contrastingColor = (red: red, green: green, blue: blue)
        animator.setContrastingColor(red: red, green: green, blue: blue)
    }

    /// Debug hook: advance the Android 18-frame ramp to `strength` and stop advancing. `reset()`
    /// clears the animator's colour state, so the stored appearance-derived tint is re-applied.
    func freezeBlur(strength: Float) {
        animator.reset()
        if let contrastingColor {
            animator.setContrastingColor(
                red: contrastingColor.red,
                green: contrastingColor.green,
                blue: contrastingColor.blue
            )
        }
        let clamped = min(max(strength, 0), 1)
        if clamped <= 0 {
            frozenFrame = animator.nextFrame()
            return
        }
        animator.setBlurEnabled(enabled: true, animated: true)
        let targetFrame = max(Int((clamped * Self.blurAnimationFrames).rounded()), 1)
        var frame = animator.nextFrame()
        var frameIndex = 1
        while frameIndex < targetFrame {
            frame = animator.nextFrame()
            frameIndex += 1
        }
        frozenFrame = frame
    }

    func nextFrame() -> ArBlurFrame {
        frozenFrame ?? animator.nextFrame()
    }
}
