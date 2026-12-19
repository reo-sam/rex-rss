# R8 shrinks and optimises Rex's code but keeps every name, so a crash log reads as the source does.
# The libraries bring their own rules (kotlinx.serialization, Ktor, OkHttp, WorkManager, Compose).
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
