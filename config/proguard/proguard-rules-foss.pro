-dontobfuscate

# Proton engine (gomobile): the Go runtime looks up these classes and methods from native code.
-keep class go.** { *; }
-keep class net.pmclient.pmengine.** { *; }
