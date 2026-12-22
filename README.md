<div align="center">
  <img src="docs/assets/banner.png" alt="Dock — your charging phone, turned into a calm bedside display" width="100%">
</div>

# Dock

<p align="center">
  <img alt="Downloads" src="https://img.shields.io/github/downloads/Mobinshahidi/Dock/total?color=%23d57455&label=Downloads&style=flat-square">
  <img alt="Release" src="https://img.shields.io/github/v/release/Mobinshahidi/Dock?color=%23d57455&label=Release&style=flat-square">
  <img alt="Platform" src="https://img.shields.io/badge/Android-8.0%2B-%23d57455?style=flat-square&logo=android">
  <img alt="License" src="https://img.shields.io/badge/license-Apache%202.0-%23d57455?style=flat-square">
</p>

<p align="center">
  <b>Your charging phone, turned into a calm bedside display.</b><br>
  A native Android screensaver (DreamService) with live widgets, a photo slideshow, six clock styles
  and a dark, quiet look. No ads. No analytics. No account.
</p>

---

## Screenshots

<p align="center">
  <img src="docs/assets/screens/clock.png" width="240" alt="Dock screensaver — bubble clock">
  <img src="docs/assets/screens/home.png" width="240" alt="Dock settings — live preview and quick toggles">
</p>

<div align="center">
  <img src="docs/assets/screens/styles-strip.png" alt="Six clock styles: Bubble, Default, Mono, Neon, Gradient, Outline" width="100%">
</div>

---

## Why Dock

- **It looks like something.** Warm charcoal, one terracotta accent, big quiet digits. Not a stock
  screensaver with a clock slapped on it.
- **It's actually interactive.** Swipe between pages with your finger while the screensaver runs.
  Double-tap to leave it.
- **It shows your widgets.** Real Android widgets — music, calendar, whatever you use — laid out on
  a free canvas you design yourself.
- **It's kind to your battery and your eyes.** Night dim, OLED pure-black, a battery-saver preset,
  minute-only clock updates.
- **It talks to no one.** The app makes exactly one network request in its whole life: checking
  GitHub Releases for an update, when you ask it to.

---

## What's inside

### Clock
- **Six styles** — Bubble, Default, Mono, Neon, Gradient, Outline
- **Per-digit colours** — give every digit and the colon its own colour, or one uniform colour
- **Custom fonts** — import any `.ttf` / `.otf` from your phone
- **Fine controls** — size %, weight, spacing, position, 12h/24h
- **Bubble shuffle** — in Bubble style every digit gets its own random face and geometry, re-rolled
  on every dream start and on charger plug/unplug
- **Shake wobble** — shake the phone and the digits spring, each with its own phase and amplitude
- **Live preview** — every change shows up in settings instantly, no need to start the screensaver

### Widgets
- **Real Android widgets** through `AppWidgetHost` — up to 3 per page
- **Free-form canvas** — drag and resize widgets anywhere, with a placement rule that keeps them
  on-screen and never overlapping
- **Multiple widget pages** — each page has its own widgets and layout
- **Edit dock** — the only place widgets are arranged; the screensaver itself is display-only, so
  widgets inside it are tap-only and locked behind the keyguard
- **Per-widget orientation scope** — show a widget in both orientations, portrait only or landscape
  only; hidden widgets don't take space in the other orientation
- **Portrait and landscape layouts** — designed separately, with "Apply to both orientations"

### Photos
- **System photo picker** — no storage permission ever requested
- **Crossfade slideshow** — smooth transitions between your photos
- **Scrim overlay** — keeps the clock and widgets readable over any image
- **Interval** — 30 seconds, 1 minute or 5 minutes

### Pages
- **Order and visibility** — pick which pages exist (widgets, clock, photos) and in what order
- **Landing page** — choose the screen the screensaver opens on
- **Swipe master switch** — allow page swiping while charging, or lock to the landing page
- **Page-aware everything** — widgets, layout and landing page all follow your page list

### Night & battery
- **Night dim** — a time window (e.g. 22:00 → 07:00) that dims the screen brightness and fades
  every page (clock, widgets, photos) to a calm low light
- **OLED pure black** — true `#000000` background for AMOLED panels
- **Brightness override** — pin the screensaver brightness, or leave it to the system
- **Battery-saver preset** — caps brightness, freezes minute transitions, slows idle animation
- **Battery readout** — percentage and a charging icon in your own colour

### Everywhere
- **Built-in updater** — checks GitHub Releases and installs the APK through the system installer
- **Light / dark / system theme** for the settings app
- **Kotlin + Jetpack Compose** for settings, classic Android views for the dream itself

---

## Requirements

| | |
|---|---|
| **Android** | 8.0+ (API 26) — `minSdk 26` for a stable `AppWidgetHost` |
| **Target** | Android 14 (API 34) |
| **Tested on** | Pixel 8 (GrapheneOS), stock AOSP, most custom ROMs |
| **Permissions** | `INTERNET` (update check only), `REQUEST_INSTALL_PACKAGES` (in-app updater), `POST_NOTIFICATIONS` (optional update notice) |
| **Network** | Only `api.github.com`, only when you check for updates |

---

## Install

1. Download the latest APK from [Releases](https://github.com/Mobinshahidi/Dock/releases).
2. Open it on your phone and tap **Install**.
3. Open **Settings → Display → Screen saver**, pick **Dock**.
4. Set *When to start screen saver* to **While charging**.
5. Plug in and enjoy.

Then open the **Dock** app from your launcher to make it yours: pick a clock style, add photos,
open **Edit dock** to place your widgets, and set the landing page.

---

## A look at the design

Dock uses one small token set everywhere — in the app, in the screensaver and in these docs:

| Token | Value | Role |
|---|---|---|
| Background | `#1e1e1d` | warm charcoal |
| OLED mode | `#000000` | true black |
| Text | `#ece9e2` | warm off-white |
| Accent | `#d57455` | terracotta fills, borders, highlights |
| Accent text | `#e08a6d` | terracotta for small text on dark |

No gradients in the UI, no drop shadows, no second accent hue — depth comes from stepped surfaces
and hairlines.

---

## Project structure

```
Dock/
├── app/src/main/java/com/dock/
│   ├── dream/         # DockDreamService, AnimatedClockView, pages (Clock, Photos, Widgets)
│   ├── slideshow/     # PhotoSlideshowManager — crossfade engine
│   ├── widget/        # WidgetHostManager, WidgetCanvasLayout, Placement
│   ├── ui/            # Compose settings: Home, Pages, Edit dock, Clock, Photos, System
│   ├── settings/      # Classic settings entry + theme
│   └── update/        # GitHub Releases check + in-app install
├── app/src/main/res/  # layouts, drawables (launcher icon, logo), values
├── docs/assets/       # banner + screenshots used by this README
└── .github/workflows/ # CI: builds the debug APK on every push
```

---

## Acknowledgements

The interactive dream and swipeable-pages idea comes from [Perch](https://github.com/sharkusmanch/perch)
— a fork of Dock by [@sharkusmanch](https://github.com/sharkusmanch) that made the charging
screensaver touchable, split it into swipable pages, and added the lock-screen widget guard. Huge
thanks for the inspiration and the reference implementation.

---

## License

Apache 2.0 — see [LICENSE](LICENSE).
