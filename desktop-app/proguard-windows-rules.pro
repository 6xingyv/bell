# SPDX-License-Identifier: LicenseRef-Mocha-1.0
# jnidispatch links JNA's core package by name, including Native.dispose().
# JNA loads structures, mapped numbers/pointers, and callbacks reflectively.
-keep class com.sun.jna.* { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public <fields>;
    public <init>(...);
}
-keepclassmembers class * implements com.sun.jna.NativeMapped { public <init>(); }
-keepclassmembers class * implements com.sun.jna.Callback { public <methods>; }
-keepclassmembers interface * extends com.sun.jna.Library { public <methods>; }
