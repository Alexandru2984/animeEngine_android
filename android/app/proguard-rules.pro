# The native library finds these by name (JNI symbol names and the
# exception class it throws), so R8 must keep and not rename them.
-keep class eu.animaengine.android.engine.NativeEngine { native <methods>; }
-keep class eu.animaengine.android.engine.EngineException { <init>(java.lang.String); }
