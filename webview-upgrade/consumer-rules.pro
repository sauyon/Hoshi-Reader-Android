# WebViewUpgrade reflectively binds to hidden AOSP classes via runtime
# annotations (@ClassName / @Field / @Method / @ClassType / @ParameterType)
# on interfaces in service.interfaces.* and abstract proxy classes in
# service.proxy.*. Keep the library and runtime annotations intact through R8.
-keep class com.norman.webviewup.lib.** { *; }
-keep class moe.antimony.hoshi.webviewupgrade.HoshiWebViewUpgradeInitializer { *; }
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeVisibleTypeAnnotations,AnnotationDefault
