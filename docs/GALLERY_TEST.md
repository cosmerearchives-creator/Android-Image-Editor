# Gallery device checks

Use the ARM64 preview APK on Android 9 or later. Gallery Preview uses a separate package and starts with an empty library. No migration or uninstall is needed. The release build keeps the existing package and requires the original signing key for in-place updates.

## Phone

1. Launch offline and check for one launcher icon and an empty library. Cancel the system photo picker once.
2. Add portrait and landscape images in one selection. Pick the same images again and verify the count stays the same.
3. Tap Explore. Drag horizontally through a full turn, pinch in and out, then tap an off-center photo. Check that the correct photo opens. Close the preview.
4. Add enough photos for multiple rows. Drag vertically and check that the upper and lower edges contain no extra photos. Rotate the device, then recenter.
5. Remove a photo from its preview. Verify it disappears from the grid and cylinder after relaunch and remains in the system photo app.

## Quest

1. Start the immersive activity. Check that it opens the gallery menu directly and no creator controls appear.
2. Add media, enter the gallery, turn your head, and test both thumbsticks. Click the right thumbstick to return.
3. Change spacing and density, reopen the gallery, then save and reopen a snapshot. Check a looping video and ZIP import.
4. On an upgrade signed with the original key, verify that existing gallery copies and saved cylinders remain available.

## Pools and private storage

1. In Public, import several photos. Use Select, choose two, and tap Add to pool → New pool. Name it Photoshoot 1. Repeat for Photoshoot 2 with one overlapping photo. Verify each Explore view contains its own photos.
2. Remove the shared photo using Select → Remove inside one pool. Verify it remains in the other pool and All photos. Rename and delete a pool. Relaunch and verify persistence.
3. Create a private gallery with no device screen lock. Check mismatched confirmation, a wrong PIN and a correct passphrase. Upgrade a legacy preview, cancel transfer, then authenticate and verify existing photos and pools after transfer.
4. In Private, import photos and authenticate again after returning from the picker. Verify the originals still exist, and private copies never appear in the public grid, VR library, or public exports. Create a private pool with the same name as a public one and verify isolation.
5. Test home, screen off and app switching from the grid, preview, pool dialogs and cylinder. Check that screenshots and recent task previews hide private content and authentication is required to return. Check that removing the app or forgetting the gallery password is explained before import.
6. Open a public pool on Quest through Library and Pools. Switch to a second pool, then All photos. Check video and photo positions and that no previous atlas appears.

## Original files, videos and optional PIN

1. Choose an image larger than 2048 pixels with EXIF data, and an MP4. Add both to a public pool and a private pool. Open from the grid and touch cylinder. Play, pause, seek and close the video.
2. Use Save original for both files in each gallery. Compare SHA-256 hashes with the sources. Verify private exports prompt before writing an unencrypted copy. Check legacy thumbnails do not offer Save original.
3. Start with a one-character PIN. Change it to four digits, verify the old PIN fails, then remove the lock explicitly. Reopen without authentication and verify the public grid is unchanged. Restore a passphrase and verify it protects the same private files.
4. Long-press a tile and select a second item. Cancel Remove, then confirm it in All photos. Check that both disappear after relaunch, originals and the other gallery remain intact, and pool-only removal preserves All photos.

## Cylinder playback and detail

1. Import a mix of portrait and landscape videos with sound and transparent photos into public and private pools. Enter Explore. Confirm visible videos start muted, loop, and track the photo panels while dragging. Confirm offscreen clips yield their player to clips near the center. The default decoder limit is two.
2. Open a playing panel full screen, then dismiss it. Check that the full-screen controls work and that muted playback resumes in Explore. Leave Explore, lock the gallery, or background the app and confirm decoders stop.
3. Test a large pool, pinch to zoom, and check that photos sharpen in place. Check that selecting an image still opens the tapped file at the cylinder seam.
4. On Quest compare a previously saved gallery and a newly generated one. Check transparent gaps, empty caps, fly-throughs, live videos, and the exported 2:1 PNG.

## Named cylinders

1. Open Private, tap + Pool, and create a pool. Return to All photos, select photos, and add them to that pool. Create another pool with overlapping membership.
2. Choose Cylinders → + Create cylinder. Select both pools. Verify that the count excludes duplicates. Adjust the six sliders, preview, edit, save, lock and reopen. Check that the public library does not show the private design.
3. Rename a pool and change its membership. Reopen the cylinder and confirm the changes. Delete both pools. Opening the empty design should offer editing without displaying unrelated files.
4. Create a public cylinder on Quest. Open it from the library and choose Quest VR → Enter Gallery. Verify settings and membership. Delete the design and check the original media and pools remain.
