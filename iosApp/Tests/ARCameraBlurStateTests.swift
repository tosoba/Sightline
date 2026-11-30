import Shared
@testable import Sightline
import Testing

struct ARCameraBlurStateTests {
    @Test
    func freezeBlurPreservesTheStoredContrastingColor() {
        let state = ARCameraBlurState()
        state.setContrastingColor(red: 0.25, green: 0.5, blue: 0.75)

        state.freezeBlur(strength: 1)
        let frame = state.nextFrame()

        #expect(frame.shouldBlur)
        #expect(frame.usesContrastingColor)
        #expect(frame.contrastingRed == 0.25)
        #expect(frame.contrastingGreen == 0.5)
        #expect(frame.contrastingBlue == 0.75)
    }

    @Test
    func freezeBlurAtZeroKeepsTheColorWithoutBlurring() {
        let state = ARCameraBlurState()
        state.setContrastingColor(red: 0.25, green: 0.5, blue: 0.75)

        state.freezeBlur(strength: 0)
        let frame = state.nextFrame()

        #expect(!frame.shouldBlur)
        #expect(frame.contrastingRed == 0.25)
        #expect(frame.contrastingGreen == 0.5)
        #expect(frame.contrastingBlue == 0.75)
    }

    @Test
    func blurToggleDiscardsTheFrozenFrame() {
        let state = ARCameraBlurState()
        state.freezeBlur(strength: 1)
        #expect(state.nextFrame().shouldBlur)

        state.setBlurEnabled(false, animated: false)
        let frame = state.nextFrame()
        #expect(!frame.shouldBlur)
    }
}
