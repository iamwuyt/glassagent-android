package com.glassagent.android;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;

/**
 * Dịch vụ nhận diện giọng nói giả, nằm ở một ứng dụng khác như dịch vụ của Google. Hệ thống vẫn tự kiểm quyền micro của
 * ứng dụng gọi, nên bài kiểm thấy được cả lỗi quyền. Viết bằng Java vì tiến trình này không có thư viện Kotlin.
 * Cách cư xử đặt bằng: settings put global glass_ear ...
 */
public class FakeEar extends RecognitionService {
    public static final String TAG = "FakeEar";
    private static final String[] WORDS = {"mot", "hai", "ba", "bon", "nam", "sau"};
    private static int said = 0;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String word = "";

    private String mode() {
        String m = Settings.Global.getString(getContentResolver(), "glass_ear");
        return m == null ? "" : m;
    }

    @Override public void onCreate() {
        super.onCreate();
        said = 0;
        Log.i(TAG, "mo dich vu");
    }

    @Override protected void onStartListening(Intent intent, Callback out) {
        String mode = mode();
        Log.i(TAG, "nghe " + mode);
        try {
            if (mode.equals("deaf")) {
                out.error(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED);
                return;
            }
            word = WORDS[said++ % WORDS.length];
            out.readyForSpeech(new Bundle());
            out.beginningOfSpeech();
            out.partialResults(words(word));
        } catch (RemoteException e) {
            Log.w(TAG, e);
        }
        // Dịch vụ thật tự kết thúc câu khi người nói ngừng một nhịp, dù ngón tay vẫn đang giữ nút.
        if (mode.equals("pause")) main.postDelayed(() -> finish(out), 700);
    }

    private void finish(Callback out) {
        main.removeCallbacksAndMessages(null);
        String w = word;
        word = "";
        try {
            if (w.isEmpty()) out.error(SpeechRecognizer.ERROR_NO_MATCH);
            else out.results(words(w));
        } catch (RemoteException e) {
            Log.w(TAG, e);
        }
    }

    private static Bundle words(String w) {
        Bundle b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(w)));
        return b;
    }

    @Override protected void onStopListening(Callback out) {
        Log.i(TAG, "thoi nghe");
        finish(out);
    }

    @Override protected void onCancel(Callback out) {
        Log.i(TAG, "huy");
        main.removeCallbacksAndMessages(null);
        word = "";
    }
}
