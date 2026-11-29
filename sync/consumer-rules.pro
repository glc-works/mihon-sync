# Keep kotlinx.serialization serializers for :sync models and Navigation 3 sync routes
-keep,includedescriptorclasses class mihon.sync.**$$serializer { *; }
-keepclassmembers class mihon.sync.** {
    *** Companion;
}
-keepclasseswithmembers class mihon.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class mihon.feature.sync.**$$serializer { *; }
-keepclassmembers class mihon.feature.sync.** {
    *** Companion;
}
-keepclasseswithmembers class mihon.feature.sync.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep WorkManager worker constructor instantiated via reflection
-keep class mihon.sync.engine.SyncWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
