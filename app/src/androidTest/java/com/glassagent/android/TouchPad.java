package com.glassagent.android;

import android.app.Activity;
import android.os.Bundle;
import android.view.MotionEvent;
import android.widget.TextView;

/**
 * Bảng đếm số lần chạm thật sự tới được ứng dụng, hiện thành chữ "Đã chạm: N".
 * Viết bằng Java vì tiến trình của gói kiểm thử không có thư viện Kotlin.
 */
public class TouchPad extends Activity {
    /** Dùng chung cho cả tiến trình, vì mở lại từ biểu tượng có thể tạo màn hình mới. */
    private static int count;
    private TextView label;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        label = new TextView(this);
        label.setTextSize(24);
        label.setGravity(android.view.Gravity.CENTER);
        setContentView(label);
        show();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            count++;
            show();
        }
        return true;
    }

    private void show() {
        label.setText("Đã chạm: " + count);
    }
}
