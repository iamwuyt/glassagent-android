package com.glassagent.android.bridge

import com.journeyapps.barcodescanner.ScanOptions

object QrPairingScanner {
    fun options(): ScanOptions = ScanOptions()
        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
        .setPrompt("Quét mã QR trên GlassAgent Desktop")
        .setBeepEnabled(false)
        .setOrientationLocked(false)
}
