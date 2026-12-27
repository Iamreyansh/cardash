# CarDash

A small, fast, CarPlay-style home screen for Android car displays. No account, no ads, no tracking.

- Dashboard with a live street map, now playing, weather, air quality, speed and trip
- Real Google Maps full screen, with a small bar for home and music on top
- YouTube and YouTube Music from their own websites. If you installed the apps made with Morphe, CarDash uses those (they are not included)
- Fuel log with range and mileage, trips, parked car, and reminders for insurance, service and tax
- Dock with the apps you opened last, and swipeable pages of apps
- Android Auto button, using the separate app Open Headunit or one your display already has
- Your car on the dashboard: shape and colour, or your own picture
- Optional greeting when the car starts, spoken or your own recording
- Light by day, dark by night. Wide, square and upright screens
- Video apps don't open from CarDash while the car is moving
- Android 5.0 and newer

![The CarDash dashboard at night](docs/dashboard.png)

Status: early test version, checked on emulators only, not yet on real car displays. Please report what doesn't work.

## Install

1. On the display, download the `.apk` file from [Releases](https://github.com/Iamreyansh/cardash/releases/latest), or copy it to a USB stick.
2. Open it and allow installing from that source when asked. Do this while parked.
3. Open CarDash. **Settings** shows what to allow: location, now playing, and using it as the home screen.

Speed and distance come from GPS. Trust your car's own instruments.

## Build

JDK 17 or newer and the Android SDK (platform 36):

    ./gradlew :home:assembleRelease :home:testReleaseUnitTest

The app lands in `home/build/outputs/apk/release`. It is signed with a test key, so it can't be installed over a downloaded release.

## Release

1. Sign with one release key, set in `.cardash/signing.properties` in your home folder (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), and keep it safe: displays only accept updates signed with the same key.
2. Set `cardash.releases` in `gradle.properties` to the project's GitHub releases address, and raise the version in `home/build.gradle.kts`.
3. Tag the release `v1.2.3` and attach the app as `CarDash-1.2.3.apk`. **Update CarDash** in Settings then finds it.

## Licence

[MIT](LICENSE). Some parts come from other projects, see [NOTICE](NOTICE). Not made or approved by Apple or Google.
