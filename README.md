# AURUM

A luxury photo and video editor for iOS. *AURUM* is a working title: every brand string, colour, font and product ID lives in `Brand/brand.json` and `Packages/AurumDesign/Sources/AurumDesign/Brand.swift`, so the app can be renamed in one change.

Product spec, design system and architecture live in the project docs:

- Product spec: https://claude.ai/artifact/6Ros1AyhQYVtGEJGT5mKPZ
- Design system and screens: https://claude.ai/artifact/YB2s7psmxopG3Lob3KKs8n
- Technical architecture: https://claude.ai/artifact/L8wsg7QsdXEAS4n8ECiD7g

## Layout

```
App/                      SwiftUI app target (shell, navigation, environment)
Brand/brand.json          Single source of brand tokens and copy
Looks/catalog.json        The look catalogue (generated, see tools/)
Packages/
  AurumCore/              Pure Swift: edit graph, history, looks, export gate, presets. Builds on Linux.
  AurumDesign/            Tokens, fonts, icons and components
  AurumRender/            Core Image + Metal render pipeline
  AurumServices/          Photos, drafts, purchases, analytics, remote config
  AurumFeatures/          Onboarding, Salon, Vault, Picker, Studio, Export, Paywall
tools/test-local.ps1      Runs the tests that need no Mac
tools/generate_catalog.py Builds Looks/catalog.json: authored film stocks plus parametric families
project.yml               XcodeGen project spec
```

Dependencies only point down: App → Features → Design / Render / Services → Core.

## Building

Requirements: Xcode 16 or newer, iOS 16+ device or simulator, [XcodeGen](https://github.com/yonaskolb/XcodeGen).

```sh
brew install xcodegen
xcodegen generate
open Aurum.xcodeproj
```

## Testing

Tests never run on GitHub: both workflows are switched off. On the Windows PC, from a clone of this repository:

```powershell
powershell -ExecutionPolicy Bypass -File tools\test-local.ps1        # shared Swift and Kotlin tests
powershell -ExecutionPolicy Bypass -File tools\test-local.ps1 -App   # the same, plus the Android app build
```

It needs Swift, JDK 17 or newer and, for `-App`, the Android SDK with platform 36. It ends with PASS or FAIL for each step.

It does not cover:

- **iOS**: the app, its screens and the packages other than `AurumCore` compile and run only on a Mac.
- **Android screens**: `-App` proves that the app builds, not that a screen works. That takes an emulator or a phone.
- **Generated files**: with Python, run `python3 tools/generate_catalog.py --check` and `python3 android/tools/sync_android_assets.py --check`.

Fonts: download Playfair Display and Inter (both SIL Open Font License) from Google Fonts and place the `.ttf` files in `App/Resources/Fonts/`. The app falls back to system serif and SF Pro if they are missing.

## Conventions

- Tools never touch pixels. They change the `EditDocument`; `AurumRender` turns it into an image.
- Every service is a protocol with a live and a preview/test implementation, injected through `AppEnvironment`.
- All look, collection and sticker names are original. `LookCatalogTests` rejects names on the deny-list.
- Film looks (the first collection) carry a `FilmStock` and render through their own pipeline: lens softness, vignette, light leak and halation are added to the light, then grain, then the film's response (a per-layer curve with layer coupling, baked into one lookup table), then dust. The maths lives in `AurumCore/FilmStock.swift` and is mirrored in Android's `FilmStock.kt`; `FilmStockTests` and `FilmStockTest` assert the same reference numbers, so change both together.
- Colour mix, curves and split toning render through one colour cube on both platforms. The maths and the editing rules live in `AurumCore/ColorCube.swift` and `FineColour.swift`, mirrored in Android's `ColorCube.kt` and `FineColour.kt`; `FineColourTests` and `FineColourTest` assert the same reference numbers, so change both together.
- Looks outside the film collection use the same pipeline plus `LookOptics`: glass (split, ghosts, facets), light in the air (mist, bloom, stars, veil, gels), a tape signal and a screen. `LookOptics.swift` and `LookOptics.kt` share their numbers; `LookOpticsTests` and `LookOpticsTest` assert the same values. `NearestFreeLookTest` fails when two of these looks come too close to each other.
- Never delete a look's id: add it to `tools/retired_looks.json` with the look that replaces it, or saved edits lose their look. A name reused for a different picture gets a new id (`REUSED_NAMES`).
- The Studio's suggestions (level the horizon, balance colour, enhance, light on faces, a softer or different background), its eraser and 3D motion run entirely on the device with Apple's Vision detection and classic Core Image processing. There is no generative model, AI provider, image server or credit system; photos never leave the device. Changes to the photo's own pixels are kept in the document as recipes (`PhotoTouch`), so the photo in the library is never written to.
