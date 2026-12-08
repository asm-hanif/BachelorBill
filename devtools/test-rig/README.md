# Test rig (not part of the Android build)

Runs the app's real `Repository`, `SyncEngine` and `FirebaseTransport` on a plain JVM against an in-memory Firestore/Auth
(`cloud/Cloud.kt`: same security rules as `firestore.rules`, pending writes kept per signed-in user like the real SDK).
Each "phone" (`phone/Phone.kt`) is a separate class loader, so several phones with several accounts can run at once.
`test/Main.kt` holds the scenarios (create group, join, approve, logout/login, offline, new phone, several groups ...).

Needs a Kotlin compiler (kotlinc 2.0.x) and its `kotlinx-coroutines-core-jvm.jar` and `kotlin-reflect.jar`.
Compile `cloud/Cloud.kt`; then `shim/*.kt stubs/AuthManager.kt phone/Phone.kt` together with `app/src/main/.../core/*.kt`,
`data/*.kt`, `sync/FirebaseTransport.kt`, `sync/SyncEngine.kt`, `ui/RootScreen.kt`; then `test/Main.kt`; run `MainKt`.
It does not replace testing on real phones with the real Firebase project.
