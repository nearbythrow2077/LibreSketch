# LibreSketch

LibreSketch is an offline drawing studio for Android. Its Material 3 interface uses Everforest Light and Tokyo Night, with an appearance setting for either palette or the system preference.

- Tap **+** in the gallery to start a new drawing, choose a photo or take one with the system camera. Crop a photo before drawing on it. Swap the canvas dimensions in the size picker. LibreSketch assigns a name automatically, and wide canvases request landscape on phones.
- Tap the active pen, marker or eraser again to preview the stroke and adjust size and opacity. Tap the color circle for swatches and recent colors. Use the eyedropper to sample the canvas or **Spectrum & RGB** for precise color and alpha values. Compatible styluses supply pressure.
- Pinch to zoom from 25% to 600% of the fitted size, drag with two fingers to pan, or twist to rotate. Tap the **Fit canvas** icon midway along the side edge (bottom edge when tools are on the sides) to restore the original size, position and orientation. Under **Canvas gestures**, enable two- and three-finger taps for undo and redo or turn off canvas rotation.
- The editor moves its tool rails to the sides in landscape. Rails can slide away as a stroke approaches them on a zoomed canvas. Use the focus icon to hide both rails.
- Add layers above the current layer. Use the lock beside the opacity slider to protect the selected layer. Drag a layer handle to reorder, or open the layer’s options to duplicate, lock, rename or change the blend mode. Opacity previews live and changes are undoable. Multiply blending requires Android 10 or later.
- Tap **T** to add multiline text. Choose a font, size (4–512 px), color and alignment. Combine bold, italic, underline and strikethrough. Tap **Place**, then drag, pinch, rotate or flip the text and tap **Apply**.
- To change the words or formatting, select the text layer and tap **T → Edit text** or use **Edit text** in the layer menu. **T → Add text** creates another layer. Text stays editable after reopening the drawing. Merging layers or moving or clearing selected pixels turns affected text into pixels. Older LibreSketch versions cannot open drawings containing editable text.
- Tap the four-arrow icon in the tool rail to transform the active layer. Drag to move, pinch to scale and rotate, or use the corner handles. **Apply** records a single undoable edit. Strokes stay editable.
- Use the image icon to place a new layer. Tap **Apply** to add it or **Cancel** to discard it. Drag, pinch, twist, use a corner handle, or rotate in 90° steps. Tap an image to switch layers in Transform, or use its name to open the layer picker. Transform also lets you change the selected layer’s position in the stack.
- Reopen a crop to adjust its edges or move its freeform outline. Image crops keep the source bitmap for later edits and support inversion and feathering. The gallery’s photo crop can also rotate in 90° steps.
- Merge Down combines a visible Normal-blend layer and the next visible unlocked Normal-blend layer underneath it. Merge uses the canvas resolution and can be undone during the editing session.
- Use **Select area** to trace a lasso, drag a rectangle or ellipse, or use Magic to select a connected color. Add or subtract from the selection, or move its outline. **Move to layer** and **Duplicate** open placement, and Apply records one undoable edit. Moving or clearing pixels rasterizes the source layer. Undo restores its editable strokes.
- Tap a library drawing to preview it. Swipe through projects and use **Edit drawing** to reopen one. The editor’s checkmark opens a fitted review with an export action.
- Undo and redo edits in the current editing session. Drawings autosave to a private local library. Choose **Export PNG** from the editor or from a drawing's three-dot menu to save to Pictures. The library's Settings gear lets you select another default folder and change the theme.

The app has no account requirement or internet permission. This initial version focuses on drawing and local files. It does not open Sony Sketch project containers or implement cloud sync and community features.

## Back up and recover drawings

For a single project, open its three-dot menu in the gallery and choose **Export project (.lsk)**. Use **Files → Import project (.lsk)** to add a copy. PNG exports flatten layers. An editable project includes the original images behind crops and any hidden layers.

For the whole library, choose **Files → Back up library (.zip)**. Save the ZIP outside the app. To restore it, choose **Files → Restore as copies (.zip)**. Existing projects stay intact, and repeating a restore adds more copies. Check the restored and skipped counts before deleting a backup. A restore interrupted midway can leave completed copies in the gallery.

Backups contain current project files only. They exclude preferences, undo history and recovery snapshots. Files are unencrypted. Transfers support up to 4,096 entries, 512 MiB per project and 8 GiB of project data per archive. Large imports can also exceed the device’s image memory budget.

Before the first save over an existing drawing in each editing session, LibreSketch keeps one previous version. Renaming in the gallery also replaces the snapshot. Open the drawing’s menu and choose **Recover previous version as copy** when available. If the file is unreadable, choose **Save original file** to keep its bytes. Deleting the drawing removes its snapshot.

LibreSketch 0.7.0 opens file versions 1 through 7. Earlier versions cannot read projects with transformed brush widths below 1 px or above 200 px. Use 0.7.0 or later on the receiving device.

## Build

Use Android Studio with its bundled JDK 25, Android SDK Platform 37.0 and Build Tools 37.0.0. Open this repository as a project, or set `JAVA_HOME` to the Android Studio JDK and run:

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

The JVM tests use Robolectric with Android 9 and Android 15 and native graphics. The first run downloads the test runtime. For cache and rendering measurements, run `./gradlew :app:testDebugUnitTest --tests org.libresketch.PerformanceTest --rerun-tasks --info`. Compare the medians on the same machine.

The debug APK is in `app/build/outputs/apk/debug/app-debug.apk`. LibreSketch requires Android 9 (API 28) or later.

### Optimized release

Run `./gradlew :app:assembleRelease :app:lintRelease` to build and check the universal APK. R8 removes unused code and resources in release builds. Debug builds keep their normal debugging support.

Sign `app/build/outputs/apk/release/app-release-unsigned.apk` with the existing release key before distribution. Archive `app/build/outputs/mapping/release/mapping.txt` with each build so you can retrace obfuscated stack traces.

## License

LibreSketch is licensed under the [GNU Affero General Public License, version 3 or later](LICENSE), SPDX `AGPL-3.0-or-later`.

## Project provenance

LibreSketch implements its editor in Kotlin, Compose and Android Canvas. Sony Sketch served as a reference for editor behavior and control sizes. LibreSketch's source, icons and project format were written independently. Keep reference APKs, decompiled files and extracted assets outside this repository.

Color palettes are inspired by [Everforest](https://github.com/sainnhe/everforest) and [Tokyo Night](https://github.com/folke/tokyonight.nvim).

The Gradle wrapper is distributed under the [Apache License 2.0](gradle/wrapper/LICENSE).
