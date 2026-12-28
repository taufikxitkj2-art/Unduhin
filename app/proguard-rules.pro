# The zip extractor walks these classes reflectively while unpacking the
# Python runtime. Shrinking/renaming them breaks ZipFile's static initializer.
-keep class org.apache.commons.compress.archivers.zip.** { *; }

# The engine itself and its Jackson JSON mapper are resolved at runtime.
-keep class com.yausername.** { *; }
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**

-keepattributes SourceFile,LineNumberTable
