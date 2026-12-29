# SPDX-License-Identifier: LicenseRef-Mocha-1.0
# Desktop ServiceLoader instantiates these exact META-INF/services providers by name.
-keep,allowoptimization public class io.ktor.serialization.kotlinx.json.KotlinxSerializationJsonExtensionProvider implements io.ktor.serialization.kotlinx.KotlinxSerializationExtensionProvider {
    public <init>();
}
-keep,allowoptimization public class io.ktor.client.engine.cio.CIOEngineContainer implements io.ktor.client.HttpClientEngineContainer {
    public <init>();
}
-keep,allowoptimization public class coil3.network.ktor3.internal.KtorNetworkFetcherServiceLoaderTarget implements coil3.util.FetcherServiceLoaderTarget {
    public <init>();
}

# ProGuard 7.8.0 rewrites the large Compose method into incompatible stack-map frames.
# Disable optimization only for the public Kotlin-mangled GlassSurface entry point.
-keepclassmembers,includecode,allowshrinking,allowobfuscation class io.github.neoruaa.glasmio.glass.GlassSurfaceKt {
    public static void GlassSurface-*(...);
}

# Class.getEnumConstantsShared() calls values() reflectively (e.g. EnumSet in ICU).
# Keep standard lookup methods on retained enums, not the enum classes themselves.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ICU4J LocaleDisplayNames discovers its implementation and CLDR tables reflectively.
# Missing classes silently return raw language, script, region and variant identifiers.
-keep,allowoptimization public class com.ibm.icu.impl.LocaleDisplayNamesImpl {
    public static com.ibm.icu.text.LocaleDisplayNames getInstance(com.ibm.icu.util.ULocale, com.ibm.icu.text.LocaleDisplayNames$DialectHandling);
    public static com.ibm.icu.text.LocaleDisplayNames getInstance(com.ibm.icu.util.ULocale, com.ibm.icu.text.DisplayContext[]);
}
-keep,allowoptimization public class com.ibm.icu.impl.ICULangDataTables {
    public <init>();
}
-keep,allowoptimization public class com.ibm.icu.impl.ICURegionDataTables {
    public <init>();
}

# Match the bundled SQLite artifact's consumer rule on Compose Desktop too.
# Its JNI registration expects the complete declared method table.
-keepclasseswithmembers class androidx.sqlite.driver.bundled.** {
    native <methods>;
}
