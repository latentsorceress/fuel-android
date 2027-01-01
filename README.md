# Fuel for Android

The phone app for [Fuel](https://github.com/latentsorceress/fuel-docker), a self-hosted food diary. **It needs a Fuel server**; on its own it does nothing.

![The diary, a scanned product and a second color](docs/hero.png)

*Screenshots show invented data and a made-up product.*

## What it adds to the web page

- **Barcode scanner.** Point the camera at a product, pick the amount and meal, and add it. The barcode is read on the phone.
- **Steps.** Fills in your daily steps from the phone's step counter. Counting all day while the app is closed is optional, and so is its notification.
- **Voice.** Dictate a meal with your phone's own speech input when AI logging is on.
- **Your color.** The app and its icon take the color you picked in Fuel.

The rest is Fuel's own web page inside the app, so new server features show up without an app update.

![Trends, nutrients and the color picker](docs/more.png)

## Install

You need Android 8.0 or later. Download the APK from the [releases page](https://github.com/latentsorceress/fuel-android/releases) on your phone and open it. Versions before 0.4.3 had another signing key, so uninstall those first; your diary is on the server.

On first start, enter your server's address, your username and your password.

Use an `https://` address if you connect from outside your home network. The app also accepts plain `http://` for servers on your own network, and then your password is not encrypted on the way.

**Changing the color:** the icon changes when you leave the app. Some phones then take it off the home screen; add it again from the app list.

## Permissions

All of these are optional and asked for when first needed.

| Permission | Used for |
| --- | --- |
| Camera | Scanning barcodes, and photos of meals or labels |
| Physical activity | Reading the step counter |
| Microphone | Dictation, only if your phone has no speech screen of its own |
| Notifications | The step counting notification |

The app talks only to your server. It has no ads and no analytics of its own. Barcodes are read with Google's ML Kit, which is included in the app and is not open source; Google says it may [send usage and performance data](https://developers.google.com/ml-kit/terms).

## Build

You need JDK 17 or later and the Android SDK.

```bash
./gradlew testDebugUnitTest assembleRelease
```

The APK is `app/build/outputs/apk/release/app-release.apk`. Use this one rather than a debug build, which opens much slower. To sign it with your own key, copy `keystore.properties.example` to `keystore.properties` and fill it in. Otherwise it gets the debug key of your computer. Android only installs an update that is signed with the same key.

A pull request that changes the app has to raise both numbers in [version.properties](app/src/main/assets/version.properties) and describe the change in [CHANGELOG.md](CHANGELOG.md). Merging it publishes a release. This needs the Actions secrets `KEYSTORE_FILE` (the keystore, base64-encoded), `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`.

### Icons

Every color has its own icon, made from the server's color list. After adding a color there, run this and build again:

```bash
./icons.py ../fuel        # the folder of the server repository
```

## License

[MIT](LICENSE). Google's ML Kit, which the app includes, has its own terms.

## Support

If Fuel is useful to you, you can [buy me a coffee on Ko-fi](https://ko-fi.com/latentsorceress).
