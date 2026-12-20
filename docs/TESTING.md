# Reader verification

## Try the included book

Copy [Night-Watch.epub](../samples/Night-Watch.epub) to Downloads and select it with **Add EPUB**. The first page must show the lighthouse between “the moon was rising” and “I. The north headland”. Tap it, zoom, drag, then close it. Tap the title and select **A boat**, then **Compass**. The JPEG sailboat and the SVG compass should appear with their surrounding text.

| Android 4.4.2 emulator | Android 5.1.1 emulator | API 37 framework render |
| --- | --- | --- |
| <img src="images/kitkat.png" width="216" alt="The inline sailboat on KitKat."> | <img src="images/compass.png" width="216" alt="The inline vector compass in section 3 of 3."> | <img src="images/api37.png" width="216" alt="The page drawn by Android 17 framework classes under Robolectric."> |

For a position check, scroll halfway into a long paragraph. Change the font size, rotate, return to the library, close the app and reopen the same book. The line containing the saved character should be visible. Long-press the entry to remove it. Its original EPUB should still be in Downloads.

## What was checked for 2.0

- **Android ARM emulators** running 4.4.2, 5.0.2, 5.1.1 and 6.0 installed and launched the optimized APK. The application files pulled back from the four emulators matched the delivered APK byte for byte.
- **Upgrade** on Android 6.0. The comparison in the [README](../README.md) uses the 1.3 application sources from `e5b3f76` compiled with the newer build tools, retaining target API 36. Both builds used the same local signing key. The book opened after the upgrade without re-selection and the font size stayed at 21.
- **Large artwork** on KitKat. A generated 107,951,976-byte test archive contained four 4,800 × 3,600 PNGs and a transparent SVG. The fourth scan displayed inline and enlarged. The expanded drawing retained a white background behind the black lines.
- **Robustness** on Android 5.0. A multi-selection with a duplicate, an invalid file and a valid book with a broken JPEG kept the good book. The damaged image's description, the next paragraph and the next illustration remained visible. Removing a book left the original available for re-import.
- **Robolectric** exercised the import, reading, resizing, reopening and removal flow at every API from 24 to 37. Native graphics tests at APIs 28–37 checked decoded pixels, the fully drawn opening page, zoom and dismissal. The API 37 screenshot is a framework render. The newer OS versions were not exercised on physical devices or in a full system emulator.
- **Additional local books** on API 37. All 43 image references in [Alice's Adventures in Wonderland](https://www.gutenberg.org/ebooks/28885) and all three in [Accessible EPUB 3](https://github.com/IDPF/epub3-samples/releases/tag/20230704) decoded, including Alice's CSS rabbit-hole illustration. These external books and the large test archive are separate from the source distribution.
- **Sample conformance**. [EPUBCheck 5.4.0](https://github.com/w3c/epubcheck/releases/tag/v5.4.0) reported zero errors and zero warnings for Night Watch.

## Reproduce the automated checks

Use the [build prerequisites](../README.md#build) and run the wrapper from the project root. On Windows replace `./gradlew` with `.\gradlew.bat`.

```sh
./gradlew testDebugUnitTest lintDebug assembleLocal
./gradlew testDebugUnitTest -PtestSdks=24,25,26,27,28,29,30,31,32,33,34,35,36,37
```

The default set uses APIs 24, 28, 33 and 37. The first run downloads the matching framework jars. Results are in `app/build/reports/tests/testDebugUnitTest/index.html`. The API 37 render is in `app/build/reports/reader/api37.png`.

The optional `LocalCorpusTest` reads each `.epub` in the folder named by `JUSTEPUB_TEST_BOOKS` and checks every referenced illustration. Leave it unset to skip this one test. No files are uploaded. The other tests create their own fixtures or use Night Watch.

## Scope and limits

The reader uses a private ZIP copy and resolves references relative to the chapter, stylesheet or SVG that contains them. It decodes visible images on a worker thread. Large inline data can be loaded again from its chapter. The original 6 MiB per-picture and 40 MiB cumulative cutoffs have been removed.

To bound work on low-memory devices, the reader limits imports to 1 GiB and 50,000 ZIP entries. A chapter can contain up to 8 MiB of markup, the book up to 96 MiB of markup, and the reading list up to 150,000 rows or about 12 million characters. The resource limits are 64 MiB per raster and 4 MiB per SVG. Bitmap sampling also takes the screen and available heap into account. Very complex images can still be unavailable on older devices.

Positions from older versions with character offsets are approximate after reflow. A legacy entry that only has a pixel position opens at the beginning. Fixed-layout books are reflowed, so exact page geometry, overlays and publisher-specific typography may differ.
