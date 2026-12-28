// From k2-fsa/sherpa-onnx v1.13.8 (sherpa-onnx/kotlin-api/HomophoneReplacerConfig.kt), Apache License 2.0, unchanged.
package com.k2fsa.sherpa.onnx

data class HomophoneReplacerConfig(
    var dictDir: String = "", // unused
    var lexicon: String = "",
    var ruleFsts: String = "",
)
