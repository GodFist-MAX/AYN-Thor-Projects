# The app's own code stays whole: parts are found by their class names, and a crash report names real lines.
-dontobfuscate
-keepattributes *
-keep class dev.thorfiles.** { *; }
