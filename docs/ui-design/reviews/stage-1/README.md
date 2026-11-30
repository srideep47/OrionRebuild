# Stage 1 · Orion design system

Open **Projects → Design gallery** in the debug app. The four tabs cover Foundations, Controls, Overlays and Icons. The gallery is a component catalogue. Orion still opens its existing workspace. Home, Overview and the window manager belong to Stage 2.

![The four gallery tabs on the emulator](gallery.png)

## What shipped

| Source | Contents |
| --- | --- |
| [OrionTheme.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionTheme.kt), [fonts](../../../../app/src/main/res/font), [licences](../../../../app/src/main/assets/licenses) | Dark palette, project and syntax colours, shape tokens, Inter and JetBrains Mono. The six bundled weight settings have the same advance widths for printable ASCII as the fonts in the supplied HTML. |
| [OrionIcons.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionIcons.kt), [StatusGlyph.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/StatusGlyph.kt) | 57 named vector icons and variants, plus five accessible job-state glyphs traced from the screen SVGs. |
| [OrionComponents.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionComponents.kt) | Project tiles, agent monograms, seven pill styles, segmented controls, section headings, list cards and rows. |
| [OrionGlass.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionGlass.kt), [OrionOverlays.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionOverlays.kt), [OrionKeyBar.kt](../../../../app/src/main/java/com/legion/orion/rebuild/ui/theme/OrionKeyBar.kt) | Blurred glass, a bottom sheet, touch and desk menus, and agent, terminal and editor key bars. |
| [Debug gallery](../../../../app/src/debug), [Projects entry](../../../../app/src/main/java/com/legion/orion/rebuild/ui/Workspace.kt), [release source set](../../../../app/src/release) | Interactive samples and a debug-only Activity. The examples run locally in the gallery. |

## Visual review

The emulator ran Android 16 (API 36). Captures used 824 × 1830 physical pixels, 320 dpi, 1.0 font scale and a 412 × 915 dp viewport. The supplied PNGs use the same two pixels per design unit. Android draws the system bars. The exported design has no gallery screen, so the comparisons pair individual components at the same scale.

![Emulator and reference job glyphs](status.png)

Running, Needs you, Finished and Failed use 14 dp samples from [Overview.png](../../png/Overview.png). The visible Interrupted sample comes from [Recovery.png](../../png/Recovery.png) at 18 dp. Across the five glyphs, the intersection divided by the union of the foreground masks was **97.9–99.7%**. Both crops used the same colour tolerance, with no translation or phase adjustment. Android and browser edge antialiasing still differs.

![Emulator components alongside the original design crops](components.png)

The primary pill is 36 dp tall in both images. The emulator and reference fills span 202 and 203 physical pixels respectively. Measured relative to the top of the Activity sheet, its grabber and segment track occupy the same pixels in both captures. The selected segment fills 254 pixels on Android and 253 in the reference. The board also shows launcher monograms, terminal keys and both menu formats.

## Build and emulator checks

- `:app:assembleDebug`, `:app:lintDebug` and `:app:compileReleaseKotlin` passed. Lint reported **0 errors and 7 existing warnings** covering dependency versions and ChromeOS x86_64 support. The merged release manifest excludes the gallery Activity.
- Opened the gallery from Projects, inspected all 57 icon entries, switched the selected segment and exercised enabled and disabled pills. Received the correct command from all three key bars. Ctrl and Alt cleared after the next terminal key. The return chip could be removed and restored.
- Tested both menus with touch and hardware keys. Fixed a focus issue found on the emulator and verified that Escape immediately dismisses either menu after opening it by touch. Tested the sheet’s three empty states and dismissal by Back, Escape, outside tap and drag.
- The Controls tab and its selected segment survived portrait → landscape → portrait. With Android animations disabled, the Running glyph at both sizes was pixel-identical across captures 0.8 seconds apart.

## Design decisions for review

- The terminal reference fits ten keys across 412 dp. Ten 44 dp targets, nine 4 dp gaps and the two 6 dp insets require **488 dp**. At smaller widths the key row scrolls horizontally. The editor also scrolls and includes the trailing Hide keyboard action specified in the written brief.
- The compact desk menu uses the reference’s 28 dp pointer rows. The touch menu uses the larger 46–56 dp rows. The gallery exposes both versions for inspection.
- The primary pill uses the supplied white label on `#0A84FF`. Those colours give **3.65:1** contrast, below the spec’s 4.5:1 text target. The pictured colours take precedence for this checkpoint.
- The Activity sheet uses the empty state for its three tabs. Its height follows that content. Sample project letters, shortcuts and commands demonstrate controls in the debug gallery.
- The touch menu is anchored over the gallery controls. In the design it opens over a dimmed workspace and a job preview. Those elements depend on the Stage 2 window model. The menu itself measures 300 × 332 dp in both captures.
- API 31+ blurs the backdrop. API 28–30 uses solid glass. The emulator run covers the API 31+ path. Honor hardware, its system bars, thermals and runtime capacity are outside this emulator review.

The review decisions before Stage 2 are whether to retain horizontal key scrolling on phones and the reference blue under white primary-button labels.
