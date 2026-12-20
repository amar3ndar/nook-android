# R8 moved one part of a Kotlin multifile facade (CollectionsKt__MutableCollectionsJVMKt) to another
# package while its package-private superclass part stayed behind -> IllegalAccessError at startup.
# Keeping the part classes' names keeps every part in its own package.
-keepnames class **Kt__*
