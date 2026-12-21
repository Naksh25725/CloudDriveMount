# Keep SAF DocumentsProvider entrypoint and OkHttp/Google Auth models
-keep class com.clouddrivemount.app.saf.CloudDocumentsProvider { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
