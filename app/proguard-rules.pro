# llama.cpp calls these methods from native code.
-keep class com.sebinis2011.chaldeatranslator.inference.LlamaCppEngine {
    native <methods>;
}
