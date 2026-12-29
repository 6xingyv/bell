# Windows desktop source build

Normal Windows x64 desktop Gradle run, runRelease, packaging and desktop compile
tasks bootstrap both pinned source builds. There is no manual preparation step and
no published fallback. Use a full JDK 21, the Android SDK required by the upstream
Compose Gradle build, and the existing Windows C++/LLVM toolchain for Skiko.

1. Run git submodule update --init --recursive -- vendor/skiko vendor/androidx.
2. Use the project's normal .\gradlew.bat :desktop-app:run or
   .\gradlew.bat :desktop-app:runRelease. Either uses the same source-build receipts.
   .\gradlew.bat :desktop-app:desktopRuntimeProvenance resolves the precise two
   runtime artifacts without launching the app.

The official upstream Gradle publications run independently before the application's
classpath is resolved. The Gradle-only local repository is keyed by exact source
commits, JDK, target, and build logic. Its receipt validates the resulting artifact
hashes. Stock Android and non-Windows builds are not routed to these dependencies.
