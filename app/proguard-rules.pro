-keepclassmembers class com.example.feature.editor.CodeMirrorBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.example.feature.preview.PreviewConsoleBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-dontwarn org.eclipse.jgit.**
-dontwarn org.slf4j.**
