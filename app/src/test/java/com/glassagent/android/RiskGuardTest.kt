package com.glassagent.android

import com.glassagent.android.agent.RiskConfig
import com.glassagent.android.agent.RiskGuard
import com.glassagent.android.agent.RiskTier
import org.junit.Assert.assertEquals
import org.junit.Test

class RiskGuardTest {
    private val cfg = RiskConfig()

    @Test fun otpIsRed() = assertEquals(RiskTier.RED, RiskGuard.classify("Nhập mã OTP", null, cfg))

    @Test fun passwordVietnameseIsRed() = assertEquals(RiskTier.RED, RiskGuard.classify("Mật khẩu", null, cfg))

    @Test fun postIsOrange() = assertEquals(RiskTier.ORANGE, RiskGuard.classify("Nút Đăng", null, cfg))

    @Test fun sendIsOrange() = assertEquals(RiskTier.ORANGE, RiskGuard.classify("Gửi", null, cfg))

    @Test fun dangIsNotDang() = assertEquals(RiskTier.GREEN, RiskGuard.classify("đang xem video", null, cfg))

    @Test fun plainTextIsGreen() = assertEquals(RiskTier.GREEN, RiskGuard.classify("Cuộn xuống", null, cfg))

    @Test fun pinInsideWordIsGreen() = assertEquals(RiskTier.GREEN, RiskGuard.classify("spinner", null, cfg))

    @Test fun bankPackageIsRed() = assertEquals(RiskTier.RED, RiskGuard.classify("Mở", "com.vnpay.vietcombank", cfg))

    @Test fun orangeCanBeDisabled() =
        assertEquals(RiskTier.GREEN, RiskGuard.classify("Gửi", null, RiskConfig(orangeAsk = false)))

    @Test fun maxPicksHigher() = assertEquals(RiskTier.RED, RiskGuard.max(RiskTier.ORANGE, RiskTier.RED))
}
