# Design

Approved direction: **premium** ("Home - premium direction" and "Prism HUD - premium direction" on the
design canvas). Tokens are implemented in `android/.../ui/theme/Theme.kt`.

| Token | Value | Use |
|---|---|---|
| Void | #05070A | background, with cyan (top right) and champagne (left) aurora + fine diagonal texture |
| Glass card | white 5.5% -> 2% gradient, 8% border | cards |
| Cyan | #3CCFE6 / #7FE3F2 | live data, primary actions |
| Champagne | #D9C29A | kickers, secondary accent |
| Amber | #F0B44C | SIMULATED only |
| Red | #F28B8B | overdue / errors |
| Fonts | Instrument Serif (titles), Inter (body), JetBrains Mono (values), Doto (metrics) | all SIL OFL 1.1, bundled in `res/font` |

## Differences from the mockups (deliberate)
- The OLED is 1-bit: lines that were drawn dimmed in the HUD mockups cannot be dimmed on the real panel. The
  teleprompter marks the current line with a triangle marker instead.
- Rotation 90/270 is shown but disabled (landscape-only layouts in V1).
- Fonts on the glasses are the shared 5x7 bitmap font (SMALL 1x, MEDIUM bold, LARGE 2x, dot-matrix 3x),
  identical on phone preview and firmware.

Generated previews of every glasses screen: [oled-screens.md](oled-screens.md).
