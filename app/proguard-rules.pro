# Room, OkHttp, Coil, Media3 and kotlinx.serialization all ship their own consumer rules.
# Keep line numbers so crash traces from sideloaded builds stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# libtorrent4j calls into Java from native code by name, so its JNI bridge must survive shrinking.
-keep class org.libtorrent4j.swig.libtorrent_jni { *; }
