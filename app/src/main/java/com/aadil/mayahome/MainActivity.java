package com.aadil.mayahome;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

public class MainActivity extends Activity {
    private WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Esp.init(this);

        getWindow().setStatusBarColor(Color.parseColor("#0A0F1F"));
        getWindow().setNavigationBarColor(Color.parseColor("#0A0F1F"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#0A0F1F"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.addJavascriptInterface(new Bridge(), "Android");
        web.loadUrl("file:///android_asset/index.html");
        setContentView(web);

        askPermissions();
        if (hasMic()) startVoice();
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (!hasMic()) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 7);
            else if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 8);
        } else if (!hasMic()) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (hasMic() && !AppState.listening) startVoice();
    }

    private void startVoice() {
        try {
            Intent i = new Intent(this, VoiceService.class);
            i.setAction("start");
            startForegroundService(i);
        } catch (Exception e) {
            AppState.voiceNote = "Mic service start nahi hui.";
        }
    }

    private void stopVoice() {
        stopService(new Intent(this, VoiceService.class));
        AppState.listening = false;
        AppState.awake = false;
    }

    public final class Bridge {
        @JavascriptInterface public String state() { return AppState.toJson(); }
        @JavascriptInterface public String config() { return Esp.configJson(); }

        @JavascriptInterface public void saveConfig(final String json) {
            Esp.IO.execute(new Runnable() {
                @Override public void run() {
                    Esp.saveConfig(json);
                    Esp.refresh();
                }
            });
        }

        @JavascriptInterface public void toggleVoice() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    if (AppState.listening) stopVoice();
                    else if (!hasMic()) askPermissions();
                    else startVoice();
                }
            });
        }

        @JavascriptInterface public void relay(final int n, final boolean on) {
            Esp.IO.execute(new Runnable() { @Override public void run() { Esp.set(n, on); } });
        }

        @JavascriptInterface public void all(final boolean on) {
            Esp.IO.execute(new Runnable() { @Override public void run() { Esp.setAll(on); } });
        }

        @JavascriptInterface public void detect() {
            Esp.IO.execute(new Runnable() {
                @Override public void run() {
                    Esp.resetDetectTimer();
                    Esp.detect();
                }
            });
        }

        @JavascriptInterface public void llmTest() {
            AppState.llmNote = "Test chal raha hai...";
            Esp.IO.execute(new Runnable() {
                @Override public void run() {
                    try {
                        String a = Llm.ask("Say hello in one short sentence.");
                        Llm.clearHistory();
                        AppState.llmNote = "Chal raha hai: " + a;
                    } catch (Exception e) {
                        AppState.llmNote = Llm.friendlyError(e);
                    }
                }
            });
        }

        @JavascriptInterface public void batterySettings() {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
                        catch (Exception ignored) { }
                    }
                }
            });
        }
    }
}
