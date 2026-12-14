# Android gallery releases

For completed app changes, push to main and publish a signed stable APK. Skip preview builds.
Increase version.properties in the same commit as the changes. The version change on main triggers release-on-version.yml. Use a regular commit message to avoid triggering a second release job.
Verify the signing workflow succeeded and the latest stable GitHub release points to the pushed commit with the expected APK.
