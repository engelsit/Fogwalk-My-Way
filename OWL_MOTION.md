# Owl companion animation (experimental)

The static companion remains available as a fallback. The new atlas has five directions with three poses each: idle, step A, step B; mirroring the three side views yields eight map-relative directions. It uses the existing map repaint and upright drawing path. Frame selection is visual only and uses fresh GPS speed or corroborated displacement; stale/cached/network/vehicle-like fixes remain idle. No exploration or reward rules are changed.

Testing: added JVM tests for eight headings, map rotation, idle, walking frames, stale fixes, unreliable location, and displacement without speed. Local Gradle test execution was blocked because the Gradle distribution and Android SDK are absent and network is unavailable. The atlas dimensions and 15 cells were verified locally. No APK was built, signed, or released. Review the branch and run the Android test suite and device visual test before merging.
