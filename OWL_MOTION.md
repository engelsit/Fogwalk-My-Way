# Owl companion animation (experimental)

The static companion remains available as a fallback. The new atlas has five directions with three poses each: idle, step A, step B; mirroring the three side views yields eight map-relative directions. It uses the existing map repaint and upright drawing path. Frame selection is visual only and uses fresh GPS speed or corroborated displacement; stale/cached/network/vehicle-like fixes remain idle. No exploration or reward rules are changed.

Testing: 106 JVM/Robolectric tests passed, including four OwlMotion tests; release assembly completed successfully. The 15-cell atlas was verified. Version 1.18.0-myway.8 (1037) uses the existing app.fogwalk.walkmode package and matching previous release signing certificate, verified with apksigner. The APK and ZIP were delivered privately to the owner; the signing key and build artifacts are not published. Physical device visual testing is still pending; keep this branch experimental until reviewed.

## My Way 1.18.0-myway.10

The owl now interpolates its visual position from the previous displayed location to the latest accepted map position, regardless of location source, speed, or accuracy. Small displacement takes 350 ms–3 seconds, long jumps at most 3 seconds, with 230 ms alternate walking frames and an eight-direction heading based on the actual visual path. Retargets start at the current interpolated position; repeated identical points do not restart motion. The first location is shown immediately. Auto-follow follows the animated owl while manual map browsing is unchanged. No exploration, rewards, raw positions or distance computations reference this animation. The map's existing date-line rendering limits are unchanged.

## My Way 1.18.0-myway.11 (1040)

The fox and cat now share the owl's visual motion and camera follow.
Each 480 × 800 transparent atlas contains five rows (N, NE, E, SE, S)
of three 160 × 160 cells (idle, stride, passing pose). Westward views
mirror eastward ones. The map uses the same 230 ms cadence, 350–3000 ms
interpolation, mid-course retargeting and map rotation as version 10.
Switching between animated companions preserves the current visual path.
The original shop portraits and fallback graphics are unchanged.
Only display and camera code changed. No fixes, rewards, saves or
distance calculations are produced by an animation frame.
The two original sets of poses were generated from the existing companion
art and packed into sprite sheets. No additional runtime library is required.
