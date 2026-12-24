# Added to the release build only when it is being tested. The tests share these with the app, so R8
# must not remove or rename them. Do not add anything of Sigstore's: that would hide what we are
# testing for.
-keep class uk.aylett.packslip.** { *; }
-keep class kotlin.** { *; }
-keep class androidx.tracing.** { *; }
