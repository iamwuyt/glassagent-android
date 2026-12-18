package com.glassagent.android

import com.glassagent.android.agent.DeviceSnapshot
import com.glassagent.android.agent.SmartStopMonitor
import com.glassagent.android.agent.StopConfig
import com.glassagent.android.agent.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartStopMonitorTest {
    private fun snap(batt: Int = 80, charging: Boolean = false, wifi: Boolean = true, text: String = "", done: Int = 0) =
        DeviceSnapshot(batt, charging, wifi, text, done)

    @Test fun healthyDeviceKeepsRunning() = assertNull(SmartStopMonitor.evaluate(StopConfig(), snap()))

    @Test fun lowBatteryStops() = assertEquals(StopReason.LOW_BATTERY, SmartStopMonitor.evaluate(StopConfig(), snap(batt = 15)))

    @Test fun lowBatteryWhileChargingContinues() = assertNull(SmartStopMonitor.evaluate(StopConfig(), snap(batt = 15, charging = true)))

    @Test fun wifiLostStops() = assertEquals(StopReason.WIFI_LOST, SmartStopMonitor.evaluate(StopConfig(), snap(wifi = false)))

    @Test fun captchaStops() =
        assertEquals(StopReason.CAPTCHA, SmartStopMonitor.evaluate(StopConfig(), snap(text = "Please complete the security check")))

    @Test fun targetReachedStops() =
        assertEquals(StopReason.TARGET_REACHED, SmartStopMonitor.evaluate(StopConfig(targetLimit = 5), snap(done = 5)))

    @Test fun disabledRulesAreIgnored() =
        assertNull(SmartStopMonitor.evaluate(StopConfig(lowBattery = false, wifiLost = false, targetLimit = null), snap(batt = 5, wifi = false, done = 99)))
}
