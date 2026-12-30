package com.yuanzhe.kotomo.ime

import android.content.ComponentName
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice

/**
 * Selects the IME packaged with the app under test. Its application ID can differ from
 * the Kotlin package, so neither a relative class name nor the test APK's own ID suffices.
 */
internal fun UiDevice.selectTestKeyboard() {
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val ime = ComponentName(target, KotomoService::class.java).flattenToShortString()
    executeShellCommand("ime enable $ime")
    executeShellCommand("ime set $ime")
}
