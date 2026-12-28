// From k2-fsa/sherpa-onnx v1.13.8 (sherpa-onnx/kotlin-api/QnnConfig.kt), Apache License 2.0, unchanged.
package com.k2fsa.sherpa.onnx

data class QnnConfig(
    var backendLib: String = "",
    var contextBinary: String = "",
    var systemLib: String = "",
)
