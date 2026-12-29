package com.bloodyroar.recomp

object RegionProbe {
    init {
        System.loadLibrary("bloodyroar_probe")
    }

    @JvmStatic external fun nativeDetectRegion(gamePath: String): String
}
