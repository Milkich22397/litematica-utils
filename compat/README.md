# Compatibility builds

The maintained implementation is `src/client/java`. Compatibility builds generate their Java sources under `build/compat-*/generated`; do not edit those generated files.

Minecraft 26.1.x and 26.2 use separate binaries because their GPU preview APIs differ:

```powershell
.\gradlew.bat build '-Ptarget=26.1' --no-daemon
.\gradlew.bat build '-Ptarget=26.2' --no-daemon
```

Outputs:

- `build/compat-26.1/libs/litematica-utils-2.2.2+mc26.1.jar` for 26.1, 26.1.1 and 26.1.2.
- `build/compat-26.2/libs/litematica-utils-2.2.2+mc26.2.jar` for 26.2.

The normal build without `target` produces the Minecraft 26.3 variant. All variants use the same mod ID, settings, storage schema, logo and translations. Install only the variant matching the Minecraft version. Exact data-version checks still protect saved observations from being interpreted with a different game's registries.

## Minecraft 26.4

The 26.4 profile uses JDK 25, Gradle 9.9.3, Loom 1.19.7, Fabric Loader 0.20.1 and Fabric API 0.169.2+26.4. Run it with Gradle 9.9.3 installed separately. The repository wrapper still targets the older profiles.

Put the Fabric API JAR for 26.4 in `libs/26.4/`, and extract the JARs inside its `META-INF/jars/` to `libs/26.4/fabric-api-modules-0.169.2+26.4/`.

Download [Litematica 0.30.0](https://modrinth.com/mod/litematica/version/HY9kZb7x) and [MaLiLib 0.31.0](https://modrinth.com/mod/malilib/version/gWgYWYFw) into `libs/26.4/`. Keep the original filenames listed in `compat/26.4.properties`.

```powershell
gradle build '-Ptarget=26.4' --no-daemon
gradle '-Ptarget=26.4' '-PbinaryUnderTest=build/compat-26.4/libs/litematica-utils-2.2.2+mc26.4.jar' -PintegrationTests runSmoke --no-daemon
```

The test uses generated worlds under `run-smoke/26.4/`. The dependency JARs are installed separately alongside the add-on.

## Adaptation

`sources.gradle` adapts the shared GPU preview to each client's Blaze3D API. It also adapts keyboard names, GLFW key polling, container-content stream names and the GUI blit constructor descriptors. `ClientScreenAccess` resolves the current-screen accessor once with a method handle, covering the move from `Minecraft.screen` to `Minecraft.gui.screen()`.

This avoids separate maintained copies of the mod. The test-only adapters under `compat/smoke` are not included in the distributable JAR.

## Binary integration tests

Run these sequentially against the two built JARs. They use generated test worlds in `run-smoke`.

```powershell
.\gradlew.bat '-Ptarget=26.1' '-PtestMinecraft=26.1' '-PbinaryUnderTest=build/compat-26.1/libs/litematica-utils-2.2.2+mc26.1.jar' -PintegrationTests -PwithModMenu runSmoke --no-daemon
.\gradlew.bat '-Ptarget=26.1' '-PtestMinecraft=26.1.1' '-PbinaryUnderTest=build/compat-26.1/libs/litematica-utils-2.2.2+mc26.1.jar' -PintegrationTests -PwithModMenu runSmoke --no-daemon
.\gradlew.bat '-Ptarget=26.1' '-PtestMinecraft=26.1.2' '-PbinaryUnderTest=build/compat-26.1/libs/litematica-utils-2.2.2+mc26.1.jar' -PintegrationTests -PwithModMenu runSmoke --no-daemon
.\gradlew.bat '-Ptarget=26.2' '-PbinaryUnderTest=build/compat-26.2/libs/litematica-utils-2.2.2+mc26.2.jar' -PintegrationTests -PwithModMenu runSmoke --no-daemon
```

`binaryUnderTest` removes development client output from the runtime classpath so the test can assert that production classes came from the specified JAR. The preview check reads back the GPU framebuffer and verifies that it contains visible geometry.

| Minecraft | Fabric API | Litematica | MaLiLib | Mod Menu (optional) |
| --- | --- | --- | --- | --- |
| 26.1 / 26.1.1 / 26.1.2 | 0.155.3+26.1.2 | 0.27.14 | 0.28.12 | 18.0.2 |
| 26.2 | 0.161.0+26.2 | 0.28.8 | 0.29.6 | 20.0.3 |

Java 25 and Fabric Loader 0.19.5 are used by the test profiles. Dependencies were obtained from their authors' [Modrinth projects](https://modrinth.com/mod/litematica/versions). Minecraft 26.3's input backend differs; see the [Fabric 26.3 migration notes](https://fabricmc.net/2026/09/15/263.html).
