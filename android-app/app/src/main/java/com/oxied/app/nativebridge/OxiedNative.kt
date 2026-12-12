package com.oxied.app.nativebridge

object OxiedNative {
    init {
        System.loadLibrary("oxied_core")
    }

    external fun scanStorage(rootPath: String, largeThresholdMb: Long): String
    external fun deleteFiles(pathsJson: String): String
    external fun getSystemMetrics(): String
    external fun shouldBlockDomain(domain: String): Boolean
    external fun setCustomRules(whitelistJson: String, blocklistJson: String)
    external fun findDuplicates(rootPath: String, minSizeKb: Long): String
    external fun scanSocialMedia(rootPath: String): String
    external fun validateShizukuCommand(action: String, target: String): String
    external fun generateHostsBlocklist(): String
    external fun buildKernelCommand(action: String, param1: String, param2: String): String
    external fun analyzeMlbbCounter(ocrText: String, manualTags: String, role: String): String
}
