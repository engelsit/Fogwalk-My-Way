# Owl companion animation (experimental)

The static companion remains available as a fallback. The new atlas has five directions with three poses each: idle, step A, step B; mirroring the three side views yields eight map-relative directions. It uses the existing map repaint and upright drawing path. Frame selection is visual only and uses fresh GPS speed or corroborated displacement; stale/cached/network/vehicle-like fixes remain idle. No exploration or reward rules are changed.

Testing: 106 JVM/Robolectric tests passed, including four OwlMotion tests; release assembly completed successfully. The 15-cell atlas was verified. Version 1.18.0-myway.8 (1037) uses the existing app.fogwalk.walkmode package and matching previous release signing certificate, verified with apksigner. The APK and ZIP were delivered privately to the owner; the signing key and build artifacts are not published. Physical device visual testing is still pending; keep this branch experimental until reviewed.
