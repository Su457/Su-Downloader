# Keep metadata used by Kotlin, Jackson and library reflection while allowing
# R8 to shrink and obfuscate ordinary implementation classes.
-keepattributes RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,AnnotationDefault,Signature,InnerClasses,EnclosingMethod

# Android framework entry points declared in AndroidManifest.xml. AGP also
# generates manifest keep rules; these explicit rules document and protect the
# app's three process entry points without keeping the rest of the app package.
-keep class com.su.downloader.SuApp {
    public <init>();
}
-keep class com.su.downloader.MainActivity {
    public <init>();
}
-keep class com.su.downloader.service.DownloadService {
    public <init>();
}

# youtubedl-android 0.18.1 ships no consumer ProGuard rules. Its API includes
# Jackson-mapped model objects and initializes/extracts native Python/FFmpeg
# payloads by fixed integration classes, so keep these small Java/Kotlin APIs.
# The large native payloads are unaffected by these rules.
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.youtubedl_common.** { *; }
-keep class com.yausername.ffmpeg.** { *; }

# Commons Compress registers ZIP extra-field implementations through constructor
# suppliers/reflection. R8 optimization can make those implementation classes
# abstract, causing YoutubeDL.initPython() to fail while unpacking Python.
-keep class org.apache.commons.compress.archivers.zip.** { *; }
