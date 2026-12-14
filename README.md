# TV Hub

A home screen for Fire TV and Android TV that shows your home from [Home Assistant](https://www.home-assistant.io/) as a drawn cross-section of a house: lit rooms, shutters, solar power flowing to the battery, house and car, the heating, the washing machine, cameras. Below it, one row with your streaming apps and HDMI devices.

It runs as an ordinary app on top of the stock system. Nothing is rooted, flashed or disabled, and `adb uninstall home.tvhub` removes it completely.

## Features

- **House view.** Rooms with their lights and shutters, from Home Assistant areas. Select a room to switch lights; hold OK on a light or shutter, then ▲▼ to dim or move it in 5 % steps.
- **Energy.** Solar, home battery, house, wallbox and grid with animated flows; an energy page with today's curve.
- **Car.** Battery, range, charge limit and time to target, doors, climate; a second car without its own integration is recognised on the wallbox through [evcc](https://evcc.io/).
- **Heating, smart meter, appliances.** Boiler and hot water, meter readings with 14 days of import/export, washer, dryer, oven and dishwasher with program and remaining time.
- **Cameras.** Snapshots in the house; OK opens live video (RTSP, or HLS through Home Assistant).
- **Weather, bins, night mode.** Forecast in the top bar, the sky follows the weather, the screen dims after sunset.
- **Launcher row.** Your chosen apps and HDMI devices (HDMI-CEC names; optional wake-up through Home Assistant).
- **Network video.** Browse DLNA media servers and play with Media3.
- **Readable from the sofa.** No text under about 22 px at 1080p; animations stop when "Animator duration scale" is off (Developer options).

Every part is optional: leave a section out of the config and it isn't drawn.

## Screenshots

Taken on a Fire TV at 1080p with live Home Assistant data. Room and car names are from a demo config, and cameras and bins are left out.

![Home screen: the house with rooms, solar, home battery, car on the wallbox and the launcher row](docs/screenshots/home.png)

| Energy | Car |
|---|---|
| ![Energy page with power flows and today's solar and use](docs/screenshots/energy.png) | ![Car page with battery, range, doors, climate and departure time](docs/screenshots/car.png) |

![Room panel: select a room to switch its lights and shutters](docs/screenshots/room-panel.png)

## Requirements

- Fire TV or Android TV with Android 9 (API 28) or newer. Developed on a Fire TV Omni QLED (Fire OS 7.7).
- Home Assistant 2024.4 or newer (floors in the area registry) and a long-lived access token.
- To build: JDK 17 or newer and the Android SDK (platform 36). The Gradle wrapper is included.

## Build

```sh
./gradlew assembleRelease     # app/build/outputs/apk/release/
./gradlew assemblePreview     # same, but installs next to the release as "TV Hub (test)"
./gradlew assembleDebug
```

The preview and debug builds use the package `home.tvhub.debug`, so you can try a change without touching the installed release.

Optional settings go in `local.properties` (never committed):

```properties
# Sign the release build. Without these it comes out as app-release-unsigned.apk, which Android
# won't install; use the preview build (signed with the debug key) or sign it yourself.
release.store=/path/to/release.jks
release.alias=tvhub
release.password=...

# Preset Home Assistant for your own builds. Usually you enter these on the TV instead.
ha.url=http://192.168.1.10:8123
ha.url.fallback=http://homeassistant.local:8123
ha.token=...
cam.garden.entity=camera.garden
cam.garden.rtsp=rtsp://user:password@192.168.1.20:554/stream1
```

## Install

Turn on ADB debugging on the TV (Fire TV: Settings > My Fire TV > Developer options), then:

```sh
adb connect <tv-ip>:5555
adb install -r app/build/outputs/apk/release/app-release.apk     # signed release
adb install -r app/build/outputs/apk/preview/app-preview.apk     # or: test build, no key needed
```

## Set up

On first start TV Hub shows a setup screen with a QR code. Open the link on a phone or computer in the same network (`http://<tv-ip>:8765`) and enter:

- the Home Assistant address and a long-lived access token (HA: your profile > Security),
- optionally camera stream URLs, one per line: `camera.garden = rtsp://...`,
- optionally the configuration (see below).

Nothing changes until you confirm with **Apply** on the TV. The setup page only runs while the setup screen is open; press ☰ (Menu) on the remote to open it again.

## Configuration: `tvhub.yaml`

Everything specific to your home is in one YAML file: which entities to show, rooms, apps and HDMI devices, cars, prices. Start from [`tvhub.example.yaml`](app/src/main/assets/tvhub.example.yaml); every line is commented. The setup page also offers it for download.

Put your file in one of two places:

1. **Paste it on the setup page.** It stays on the TV.
2. **Save it as `config/www/tvhub.yaml` in Home Assistant.** TV Hub loads `http://<home-assistant>:8123/local/tvhub.yaml` each time it connects, and "Reload config" on the setup screen fetches it at once. Files in `www` can be read by anyone on your network without logging in, so put nothing private in it.

The token and camera passwords never go into `tvhub.yaml`; they are entered on the setup page and stored only in the app's private storage.

### Rooms

Leave out `house: rooms:` and TV Hub builds the rooms from your Home Assistant floors and areas:

- floor level below 0 becomes the cellar, 0 the ground floor, 1 the top floor, 2 and up the attic;
- each area with lights or shutters becomes a room; areas named like a staircase become the stairwell;
- the hallway comes first on the ground floor (the fuse box hangs there), the kitchen last.

To control names, order and grouping, list the rooms yourself. They share each floor's width in order; `size: 2` makes a room twice as wide, and `x: [left, right]` fixes a position.

## The Home button

Fire OS doesn't let apps replace Amazon's home screen. TV Hub works around this without touching system components: an optional accessibility service (`HubService`) notices when Amazon's home screen comes to the front, after a reboot, after waking from standby or after the Home button, and opens TV Hub again. It only watches which app is in front; it reads no screen content and no keys. Android 9 delays this by about 5 seconds after the Home button.

Fire OS doesn't list the service in its accessibility settings, so turn it on with ADB:

```sh
adb shell settings get secure enabled_accessibility_services   # note this: other services may be on
adb shell settings put secure enabled_accessibility_services home.tvhub/home.tvhub.HubService
adb shell settings put secure accessibility_enabled 1
```

If the first command printed other services, join them with `:` instead of replacing them. To turn it off, put back the old value (or `settings delete secure enabled_accessibility_services`).

## Privacy and security

- No accounts, no analytics, no internet access beyond the hosts you configure.
- The setup page runs only while the setup screen is open, and every change needs Apply on the TV. It uses plain http: use it only on your home network.
- Plain http is allowed in general (`network_security_config.xml`), because Home Assistant, evcc and media servers usually run without TLS at home.

## Remove

```sh
adb uninstall home.tvhub
```

This removes the app, its settings and the accessibility service. If you changed `enabled_accessibility_services`, set it back as described above.

## Limits

- The house has four floors (attic, top, ground, cellar), three camera places and two car drawings (crossover, hatchback).
- The text is in English.
- Tested mainly on one Fire TV model. Reports from other devices are welcome.

## Licence

MIT, see [LICENSE](LICENSE). TV Hub is not affiliated with Amazon, Google or Home Assistant.
