# JNI-мост tinyasr (блок 18): класс и методы регистрируются в JNI_OnLoad
# по именам, поэтому их нельзя переименовывать и удалять.
-keep class net.jarvis.agent.voice.tinyasr.TinyAsrNative { *; }
