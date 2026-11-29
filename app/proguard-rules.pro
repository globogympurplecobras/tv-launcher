# R8 rules for the launcher.
# Nothing here uses reflection or serialisation libraries (JSON is read by hand with org.json),
# and the activity and screensaver are kept automatically because the manifest names them.
# Keep line numbers so any crash report still points at the right line.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
