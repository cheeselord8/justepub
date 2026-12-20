# JustEpub 2.0

A small, offline EPUB reader for Android 4.4 (API 19) through Android 17 (API 37). It keeps a private library, shows illustrations in reading order and remembers your place in each book. No accounts, ads, analytics or network permission.

**[Download JustEpub 2.0 for Android](https://github.com/cheeselord8/justepub/releases/tag/v2.0)** and select `JustEpub-v2.0.apk` under Assets.

**Upgrading from the v1.3 GitHub release?** The two published APKs use different signing keys, so Android requires a fresh install. Before uninstalling v1.3, make sure you have your original EPUB files and note your reading positions. Uninstalling clears the library and progress. You can then install 2.0 and add the books again.

## See the fix

Both screenshots show the opening of [Night Watch](samples/Night-Watch.epub) on the same Android 6.0 emulator at text size 21. The EPUB places the lighthouse PNG inside an SVG. Version 1.3 removed that wrapper and everything in it.

| Version 1.3 | Version 2.0 |
| --- | --- |
| <img src="docs/images/v1.3.png" width="270" alt="The old reader jumps from the opening paragraph straight to the caption."> | <img src="docs/images/v2.0.png" width="270" alt="The lighthouse illustration appears above its caption in the rebuilt reader."> |

## Reading

1. Tap **Add EPUB** and choose one or more files. Older file pickers may list EPUBs as ordinary files or ZIPs.
2. Open a book and scroll. Tap an illustration to enlarge it. Pinch to zoom, drag to pan, or double-tap near a detail. Use **×** or Android Back to return to the same page.
3. Tap the book title to jump to a section. Use **−** and **+** to adjust the text. Reading positions follow the text through resizing and rotation.
4. Long-press a library entry to remove its private copy and saved position. The original file stays where you selected it.

The included [sample EPUB](samples/Night-Watch.epub) has three short sections with a lighthouse, a sailboat and a compass. It is an optional test book and is never added to your library automatically.

## Supported books

- Reflowable, unencrypted EPUB 2 and EPUB 3. Section names come from EPUB navigation, NCX labels or chapter headings.
- PNG, JPEG, GIF, WebP and BMP through Android's image decoder, plus SVG drawings, SVG-wrapped scans, embedded image data and image-only sections. Animated formats display a still frame.
- The reader presents illustrations between text blocks and keeps captions in order. Image bytes are loaded as needed, with a bounded bitmap cache. Damaged pictures show an unavailable label and any supplied description.
- The dark native layout preserves basic text formatting and recognizes simple CSS background pictures. Exact fixed-page layouts, complex CSS, scripts, DRM and remote resources are outside its scope.

## Storage and upgrades

JustEpub copies selected books into app-private storage so they remain readable after a temporary file grant expires. Allow enough space for each copy. To refresh a changed source, remove its library entry and import it again. Removing it also clears the saved position.

The package ID remains `com.justepub.reader`. A same-key upgrade can open existing grants and retains the library and font preference. An older character position may move slightly as the text reflows. If the file provider no longer grants access, select the original again. Android requires the same signing identity for an in-place update. **Uninstalling deletes the private library and reading positions.** Keep your original EPUBs.

## Build

Use JDK 21, the Android SDK and the checked-in Gradle wrapper. The project pins Gradle 9.3.1 and Android Gradle Plugin 9.1.1. Install the matching [SDK packages](https://developer.android.com/build/releases/agp-9-1-0-release-notes) and set `ANDROID_HOME` or `sdk.dir` in an untracked `local.properties`.

```sh
sdkmanager "platforms;android-37.0" "build-tools;36.0.0"
./gradlew assembleLocal
```

On Windows use `Build-JustEpub.cmd` or `.\gradlew.bat assembleLocal`. The shortcut also recognizes the portable JDK and SDK under `%LOCALAPPDATA%\JustEpubTools`. Android Studio can open this directory directly.

| Task | APK under `app/build/outputs/apk/` | Purpose |
| --- | --- | --- |
| `assembleLocal` | `local/app-local.apk` | Optimized, non-debuggable, signed with the local Android debug key for personal installation |
| `assembleDebug` | `debug/app-debug.apk` | Debuggable build for development |
| `assembleRelease` | `release/app-release-unsigned.apk` | Optimized unsigned build for separately managed release signing |

Run `./gradlew testDebugUnitTest lintDebug` for the default checks. See [testing notes](docs/TESTING.md) for the full version range, limits and manual verification.

## License

[MIT](LICENSE). The sample book and artwork were created for this project. Bundled libraries have their own [license notices](app/src/main/assets/licenses/Components.txt).
