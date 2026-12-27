# llama.cpp calls these methods from native code.
-keepclassmembers class com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine {
    native <methods>;
}
