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

    @Test fun payButtonsAreRed() = listOf("Thanh toán", "THANH TOÁN", "Tiến hành thanh toán", "Pay now", "Lịch sử thanh toán và thanh toán")
        .forEach { assertEquals(it, RiskTier.RED, RiskGuard.classify(it, null, cfg)) }

    @Test fun lookingAtPaymentsIsGreen() = listOf("Lịch sử thanh toán", "Hướng dẫn thanh toán")
        .forEach { assertEquals(it, RiskTier.GREEN, RiskGuard.classify(it, null, cfg)) }

    @Test fun typingAboutPaymentsIsNotRed() {
        assertEquals(RiskTier.GREEN, RiskGuard.classify("Tin nhắn " + RiskGuard.typed("Mình đã thanh toán tiền nhà"), null, cfg))
        assertEquals(RiskTier.RED, RiskGuard.classify("Thanh toán " + RiskGuard.typed("50000"), null, cfg))
        assertEquals(RiskTier.RED, RiskGuard.classify(RiskGuard.typed("Thanh toán ngay"), null, cfg))
    }

    @Test fun postIsOrange() = assertEquals(RiskTier.ORANGE, RiskGuard.classify("Nút Đăng", null, cfg))

    @Test fun sendIsOrange() = assertEquals(RiskTier.ORANGE, RiskGuard.classify("Gửi", null, cfg))

    @Test fun dangIsNotDang() = assertEquals(RiskTier.GREEN, RiskGuard.classify("đang xem video", null, cfg))

    @Test fun plainTextIsGreen() = assertEquals(RiskTier.GREEN, RiskGuard.classify("Cuộn xuống", null, cfg))

    @Test fun pinInsideWordIsGreen() = assertEquals(RiskTier.GREEN, RiskGuard.classify("spinner", null, cfg))

    @Test fun bankPackageIsRed() = assertEquals(RiskTier.RED, RiskGuard.classify("Mở", "com.vnpay.vietcombank", cfg))

    @Test fun orangeCanBeDisabled() =
        assertEquals(RiskTier.GREEN, RiskGuard.classify("Gửi", null, RiskConfig(orangeAsk = false)))

    @Test fun maxPicksHigher() = assertEquals(RiskTier.RED, RiskGuard.max(RiskTier.ORANGE, RiskTier.RED))

    @Test fun redStaysLockedWhateverTheSettings() {
        for (ask in listOf(true, false)) for (text in listOf("Xác nhận thanh toán", "Nhập mã OTP", "Mật khẩu")) {
            assertEquals(text, RiskTier.RED, RiskGuard.classify(text, null, RiskConfig(orangeAsk = ask)))
        }
    }
}
