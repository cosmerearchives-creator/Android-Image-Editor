# Android Image Editor

This Android 9+ gallery keeps the application ID `com.cosmerearchives.androidimageeditor`. The standard launcher opens My gallery. Choose **+ Media** to import copies, tap a thumbnail to view or remove it, or choose **Explore** to stand inside the cylinder. Drag to turn or move vertically, pinch to zoom, and tap a photo to open it. **Recenter** restores the initial view.

On a phone, swipe left or right in the full-screen viewer to move through photos and videos in gallery or pool order. In Explore, swipes follow the cylinder order and skip repeated copies. Drag a video's timeline to seek.

Thumbnails and cylinders ignore fully transparent outer margins for display. Explore fits cutouts side by side, upright and in proportion. Quest packs cutouts closer with fly-through off. With fly-through on, each photo keeps its own animation slot. Saved originals and exported cutout PNGs retain their full canvas.

Quest opens the VR gallery menu. Choose **Enter Gallery** to view the same local collection. Click the right thumbstick to return. Phone and headset installations store their own copies. The former creator and project screens have been removed. Previous project files are left untouched.

GitHub's public latest stable release endpoint is checked at launch and through **Check for Updates**. The app downloads the versioned APK, checks its byte count and SHA-256 digest, then checks its package name, version and signing certificate before passing it to Android's installer. Android asks the user to approve installation. The app uses the same package ID and signing certificate to update in place.

## Remove a background

Open a photo and tap **Remove background**. The gallery saves a transparent PNG alongside the untouched original in the same gallery and pools. Use **Show original** and **Show cutout** to compare, **Delete PNG** to remove the result or **Save PNG** to export. Private cutouts are encrypted until explicitly exported. Identical PNGs reuse the existing gallery entry.

For a single photo, tap **Refine** on the result. **Smart select** starts active. Tap a missed area such as a shirt to highlight connected pixels with similar colors and cutout opacity. Leave **Show removed areas faintly** on to see missing parts. Adjust **Range** to expand or narrow the selection, or tap another spot to replace it. Choose **Restore** or **Erase** to apply the highlighted area. **Clear** dismisses it without changing the image. **Undo** reverses the last applied fix. The highlight stays out of the saved PNG.

With no selection, **Restore** and **Erase** work as brushes. Use **Recheck** to tap a problem area. The model analyzes a crop with surrounding context and blends its new mask inside the circle. Up to six local passes can be kept per edit. Adjust **Size**, pinch to zoom and pan with two fingers. Turn off **Show removed areas faintly** to inspect transparency. **Undo** reverses the last change and **Save copy** keeps both the automatic and corrected results. To start over later, open the original and run **Remove background** again.

For a batch, use **Select → Cut out**. Videos are skipped. Cancel stops further processing and keeps finished copies. Refinement is available after a single-photo operation.

The display and mask analysis use smaller images. The saved PNG uses the full dimensions of the available source and lossless 8-bit RGBA encoding. Large photos are processed in strips. If full-size decoding fails the app skips the photo. For legacy preview-only entries, reimport the original first to recover its resolution. HDR, higher bit depth, embedded color profiles and original metadata are not carried into the PNG. Complex backgrounds, overlapping subjects and fine edges can need review.

Processing runs offline using ONNX Runtime. Detected faces use MODNet for portrait matting, with U²-NetP for general subjects. See [model sources and hashes](app/src/main/assets/cutout/NOTICE.txt).

## Create a cylinder

From either library, choose **Cylinders → + Create cylinder**. Enter a name, choose All media or check one or more pools, and adjust spacing, column density, copies, radius and fly-through settings. Preview lets you try the layout before saving. Open **Cylinders** to revisit, edit or delete it.

Use **Explore → Flights** for quick adjustments on a phone. Public and private Explore keep separate timing settings. For a saved cylinder, set the launch interval in its editor. On Quest, use **Gallery Settings → Fly-through every**. Choose Off or 1–120 seconds in one-second steps. Each flight lasts four seconds, so a one-second interval allows four simultaneous flights. A picture leaves its wall position and travels toward your position at launch. Turning or moving afterward changes your view of that path.

Cylinders follow pool membership when reopened. A photo in two selected pools appears once before applying the display multiplier. Deleting a cylinder leaves your media and pools intact. Public designs can be launched from the Quest library through **Quest VR → Enter Gallery** on the same device. Private designs use the touch viewer and are saved with the private pool index.

## Galleries and pools

Open a pool and tap **+ Add**. Select photos or videos and tap **Add** with the selection count. Public pools show only the public gallery. Private pools let you switch between **Private** and **Public** while keeping your selection. **Select all** and **Clear** apply to the current tab. Use **From device** before selecting items to open the Android file picker.

Turn on **Only unpooled** in **+ Add** to hide items already in any pool in their source gallery. The public and private pickers remember separate settings. In the private picker the Public tab checks public pool membership and the Private tab checks private membership. Turning the filter on deselects hidden items.

Open a pool with at least two items and choose **Reorder**. Hold and drag a thumbnail, or tap one and then tap its new position, **First**, or **Last**. **Save** applies the order just to that pool. **Cancel** discards edits. Newly added items follow the saved order. Cylinders using custom orders follow their source pools in sequence and show overlapping items once before applying repeats.

Adding items from the same gallery only changes pool membership. Adding public media to a private pool keeps the public original and stores an independent encrypted copy in the private gallery. Identical files reuse their existing private copy. Deleting the public item later leaves the private copy intact.

Public means accessible without a prompt in this app. Private keeps its files and pools separate. Choose a four-digit PIN or explicitly select **No PIN**. To transfer an older lock, enter the existing four-digit PIN directly or choose **Use previous password or other PIN** and set a new lock. Anyone with app access can open the separate collection without a PIN. Use Gallery lock to change this after opening it. Each gallery has its own All photos collection. Tap **+ Pool** to create an empty pool. Tap **Select**, choose photos, then **Add to pool** to assign photos to an existing or new pool. Use the pool dropdown to switch, rename, or delete pools. Hold a tile or tap **Select** to choose one or more items, then tap **Remove**. In a pool choose whether to remove only the membership or permanently remove the gallery copies. Removing a gallery copy from the full-screen preview removes it from every pool in that gallery.

Private photos and the private pool index are AES-256-GCM encrypted in app-only storage excluded from Android backup. With a four-digit PIN, a randomly salted PBKDF2-HMAC-SHA256 key (600,000 iterations) protects the gallery key. Without a PIN, the gallery key is stored alongside the encrypted files. Older preview galleries require one device unlock to transfer their existing key. Locking the phone or minimizing the app closes the private session and returns to the public screen, including when No PIN is set. Returning directly from the file picker requires unlocking again if a PIN is set. A four-digit PIN is easier to guess than a long password. Private Explore uses the touch viewer only. Quest VR and exports use public media only.

New imports preserve the exact bytes supplied by the picker. Smaller previews are used for display. Open an item and choose Save original to export a copy. A private export is unencrypted. Older preview-only imports need to be imported again from the originals. Tap grid videos to play them. In Explore, visible videos loop muted automatically, prioritizing clips near the center. Two clips play at once by default. The other clips retain their posters. Pinching to zoom loads more photo detail within the memory budget. Public video imports are limited to 256 MiB each. Private copies are lost after uninstall, clearing app data or forgetting the gallery password. There is no password reset. Keep separate backups of originals.

## Build and test

Use JDK 17 or 21, Gradle 8.9, and Android SDK 35. Open the repository in Android Studio or run `gradle :app:assembleRelease` for an unsigned APK. GitHub Actions builds and tests each main push and pull request. The version tests cover numeric ordering and reject prerelease tags. The GitHub build script validates the official Gradle distribution checksum.

## Configure the permanent signing identity

The original release key was provisioned in the maintainer’s Windows profile and is configured in GitHub’s `stable-release` environment. Recover the original key from the maintainer’s backup when moving to a new computer. The commands below document initial provisioning for a new signing identity. Generating a new identity for this application would break updates for existing installations.

```sh
keytool -genkeypair -storetype PKCS12 -keystore android-image-editor.p12 \
  -alias android-image-editor -keyalg RSA -keysize 3072 -validity 10000 \
  -dname 'CN=Android Image Editor'
keytool -list -v -keystore android-image-editor.p12 -alias android-image-editor
```

Back up the encrypted PKCS#12 file in two owner-controlled locations and save its password in the owner's password manager. Check that a backup opens and reports the same SHA-256 certificate fingerprint. GitHub Actions secrets cannot serve as a recoverable key backup. Keep the key and password out of commits, chat, logs, and release assets.

In the repository's **Settings → Environments**, create `stable-release` and restrict deployment to the `main` branch. Configure its two secrets and the certificate fingerprint variable. The key can be uploaded without putting its encoded contents in a command argument or file. Run these commands from a trusted Bash terminal and paste the password into the GitHub CLI's interactive prompt.

```sh
repo=cosmerearchives-creator/Android-Image-Editor
openssl base64 -A -in android-image-editor.p12 |
  gh secret set ANDROID_KEYSTORE_BASE64 --env stable-release --repo "$repo"
gh secret set ANDROID_KEYSTORE_PASSWORD --env stable-release --repo "$repo"
gh variable set ANDROID_SIGNING_CERT_SHA256 --env stable-release --repo "$repo" \
  --body '<public SHA-256 fingerprint from keytool>'
```

## v0.16.0 Looping MP4 video tiles in the Quest gallery

- Bulk Import now accepts standard photos and MP4 video files together from the Android document picker.
- ZIP gallery import recognizes MP4 files alongside supported images, streams them into app-private storage with per-video and aggregate archive bounds, and opens the viewer when finished.
- Imported MP4s preserve the original video and generate a still thumbnail used for the gallery layout and as a fallback.
- The native OpenXR sphere renders up to **two unique active MP4 videos** simultaneously using Android MediaPlayer looping hardware-backed SurfaceTexture frames and OpenGL ES external textures. Multiple positions created by the gallery multiplier reuse the same active stream.
- Fly-throughs reuse the live video texture for selected active video tiles; photos continue to animate as before.
- Playback is silent for now to avoid overlapping audio. Further videos are imported and displayed as thumbnails but do not play simultaneously until a later performance/decoder scheduling update.
- Video decoders stop when leaving the sphere. If external OES shader support is unavailable, the photo-only sphere remains functional.
- CI verifies JNI, import and GPU playback contracts. Quest headset runtime testing is still required.

## v0.15.9 Adjustable fly-throughs and ZIP gallery import

- Quest-native Gallery Settings now control fly-through frequency (Off or every 12–120 seconds) and fly-through transparency (10–100%), alongside existing spacing/density/multiplier/radius controls.
- The sphere shader applies the selected interval and opacity to **moving** photos, leaving stationary photos unchanged. Settings are saved to the gallery preferences and picked up when reopening the sphere.
- The gallery menu includes **IMPORT ZIP** using Android's system document picker. PNG, JPEG, and WebP files inside the archive join the existing content-addressed working gallery and can be viewed by selecting **VIEW SPHERE**. ZIP entries do not write arbitrary paths; content is decoded with individual-image, total-data and count limits. Existing gallery items remain unless Reset Gallery was used first. Once the archive is imported, the app builds and opens the sphere automatically.
- ZIP import currently supports still images, not playable video files. Video looping remains a separate planned feature.
- CI checks verify ZIP importer wiring and adjustable shader inputs.

## v0.15.8 Gallery controls, reset, and photo fly-through

- Bulk Import now uses the Android system multi-select document picker rather than a custom AlertDialog hidden behind the OpenXR layer.
- Gallery Settings opens an in-headset VR control screen, with spacing, density, repeat multiplier, and radius adjustments. Changes apply when reopening the sphere.
- Reset Gallery is a two-press confirmation directly in the VR gallery. It clears imported working-library media and generated gallery atlases but preserves original device media, independent editor projects, exported files, and separately saved gallery snapshots.
- The photo sphere periodically animates one randomly selected existing gallery tile from the sphere toward and through the gallery center, using a stereo-consistent 3D plane intersection. Initial cadence is once per 24 seconds.
- Automated source checks cover picker wiring, native VR settings, reset confirmation, and fly-through shader behavior.

Video import/playback and looping are not implemented in this release and remain future work; photo fly-through is implemented first.

## v0.15.7 Randomized sphere fill

The sphere layout settings now include a 1×–8× gallery multiplier. It repeats imported photos **visually**, shuffles all displayed tiles into deterministic randomized positions, and uses the same positions for color and depth atlases. Original files and editable projects are not duplicated. To keep Quest texture work bounded without interrupting the user, the multiplier adds up to 96 visual tiles (never dropping original images); the old over-16-images warning and confirmation control are removed. A new source contract check runs during CI.

This increment does not yet add native video playback, looping clips, fly-through animation, or gallery reset; those remain separate functionality work.

## v0.15.6 Photo sphere — no themes

The sphere viewer now displays the user's gallery images around the observer against a subtle, stationary starfield. All theme selection and active museum/club/tiki/fire/dungeon/woods scenery rendering have been removed. Photo atlas gaps reveal the distant stars; opaque pixels remain unchanged by the background. Wall viewing, zoom, radius, layout, large-gallery warning, bulk conversion/export and saved-cylinder access remain available.

The old imported meshes and generated scene assets are legacy code/data and are no longer loaded by the sphere viewer. A later housekeeping change can delete them without involving the visual feature. GitHub Actions verifies the photo-only sphere source contract with `scripts/verify-photo-sphere.py`. Release publishing now uses the GitHub release ID to verify draft APK assets before making the release public. The v0.15.6 publishing workflow also distinguishes abandoned drafts from published releases and bypasses the v0.15.5 draft left by the failed publish attempts. The JNI regression checks also confirm that legacy environment draw methods remain available for compatibility but are not called by the photo sphere. No local PC or Desktop Commander is needed for building.

## Publish and verify

The release job runs only when **Run workflow → publish** is enabled on `main`, or when a push to `main` has a commit message beginning with `release:`. Ordinary pushes validate the build but intentionally skip publishing. The release job builds, signs, verifies, and publishes the APK for the version currently recorded in `version.properties`; do not re-run a build-only workflow expecting it to publish.

1. For a new stable release, increase `version.properties` on main and wait for CI to pass. Open **Actions → Android build and stable release → Run workflow**, select main, and enable **publish**.
2. Confirm the intended version is the latest stable release. Codes are derived from the version components, so `v0.1.0` and `v0.1.1` use 1000 and 1001. The APK filenames include their release tags.
3. Download both published APKs on a computer. Run `apksigner verify --verbose --print-certs` on each and confirm both have one signer with the permanent certificate's SHA-256 fingerprint. The publish job verifies the built APK's package, version and certificate, then compares the staged asset with the signed APK before publishing. The workflow stores no GitHub Actions artifacts. If publishing stops with a draft, inspect the draft and tag before retrying.
4. On the Android device, download and install the APK from the `v0.1.0` release. With the phone offline, open the app and check that it shows installed version 0.1.0 and handles a failed update check.
5. Reconnect and tap **Check for Updates**. Verify that it detects `v0.1.1`, displays download progress, and hands the APK to Android. Allow **Install unknown apps** for Android Image Editor when prompted, then approve the update. Leave v0.1.0 installed throughout.
6. Reopen the app. Verify installed version **0.1.1**, the **Updater test build** label, and the up-to-date message. Record the device model, Android version and result before starting editing features.

## Continue in ChatGPT

In a new regular ChatGPT conversation, connect GitHub and reference `cosmerearchives-creator/Android-Image-Editor`. Ask it to read this README and inspect main and the latest release before opening a pull request. Keep the application ID, release asset naming, version mapping, and permanent signer stable. Keep private signing material in the owner's backup and GitHub environment.
