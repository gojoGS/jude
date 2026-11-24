# R8 rules for release builds.
#
# kotlinx.serialization is not on the app runtime classpath (only :contracts and :server use it),
# so no serializer keep rules belong here. Manifest-declared components are kept by the rules
# AGP generates from the merged manifest; everything else is reached from code.

# ShizukuAccess invokes this private helper reflectively because the API exposes no public
# equivalent. Without the rule R8 renames or removes it and the in-app READ_SMS grant silently
# falls back to notification capture.
-keepclassmembers class rikka.shizuku.Shizuku {
    private static *** newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}
