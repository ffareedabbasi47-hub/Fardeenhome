package com.aadil.mayahome;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Bundle;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.ArrayList;
import java.util.Locale;

/** Always-on wake word listener ("Hello Maya") running as a foreground service. */
public class VoiceService extends Service {
    private static final String CH = "maya_voice";

    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private Handler main;
    private AudioManager am;
    private boolean running = false;
    private boolean speaking = false;
    private boolean muted = false;
    private long awakeUntil = 0;
    private int uttr = 0;
    private boolean followUp = false;
    private PowerManager.WakeLock wl;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        Esp.init(this);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:voice");
            wl.setReferenceCounted(false);
            wl.acquire();
        } catch (Exception ignored) { }

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "Jarvis", NotificationManager.IMPORTANCE_LOW));

        tts = new TextToSpeech(getApplicationContext(), new TextToSpeech.OnInitListener() {
            @Override public void onInit(int status) {
                if (status != TextToSpeech.SUCCESS) return;
                try { tts.setLanguage(new Locale("en", "IN")); } catch (Exception ignored) { }
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { afterSpeak(); }
                    @Override public void onError(String id) { afterSpeak(); }
                });
                ttsReady = true;
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Intent open = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(this, CH)
                    .setContentTitle("Jarvis")
                    .setContentText("Hey Jarvis bolo - Jarvis sun raha hai")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            } else {
                startForeground(1, n);
            }
        } catch (Exception e) {
            AppState.voiceNote = "Mic service start nahi hui. Mic permission do.";
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            AppState.listening = true;
            AppState.voiceNote = "";
            main.post(new Runnable() { @Override public void run() { startRec(); } });
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        AppState.listening = false;
        AppState.awake = false;
        killRec();
        unmute();
        main.removeCallbacksAndMessages(null);
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Exception ignored) { }
        try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) { }
        super.onDestroy();
    }

    /* ---------------- recognizer ---------------- */
    private void mute() {
        if (muted) return;
        try {
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0);
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0);
        } catch (Exception ignored) { }
        muted = true;
    }

    private void unmute() {
        if (!muted) return;
        try {
            am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0);
            am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0);
        } catch (Exception ignored) { }
        muted = false;
    }

    private void killRec() {
        if (sr != null) {
            try { sr.cancel(); } catch (Exception ignored) { }
            try { sr.destroy(); } catch (Exception ignored) { }
            sr = null;
        }
    }

    private void restartLater(long ms) {
        if (!running) return;
        main.postDelayed(new Runnable() { @Override public void run() { startRec(); } }, ms);
    }

    private void startRec() {
        if (!running || speaking) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            AppState.voiceNote = "Google Speech service nahi mili. Google app install/update karo.";
            running = false;
            AppState.listening = false;
            stopSelf();
            return;
        }
        try {
            killRec();
            sr = SpeechRecognizer.createSpeechRecognizer(this);
            sr.setRecognitionListener(listener);
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Esp.lang());
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            mute();
            sr.startListening(i);
        } catch (Exception e) {
            restartLater(1500);
        }
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float f) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onPartialResults(Bundle b) {
            ArrayList<String> p = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (p != null && !p.isEmpty() && p.get(0) != null && !p.get(0).isEmpty()) AppState.heard = p.get(0) + " ...";
        }
        @Override public void onEvent(int t, Bundle b) { }

        @Override public void onError(int e) {
            if (!running || speaking) return;
            if (e == 9) {   // ERROR_INSUFFICIENT_PERMISSIONS
                AppState.voiceNote = "Mic permission do.";
                running = false;
                AppState.listening = false;
                stopSelf();
                return;
            }
            if (e == 1 || e == 2 || e == 4) {
                AppState.voiceNote = "Awaaz samajhne ke liye internet ya offline language pack chahiye.";
            } else {
                AppState.voiceNote = "";
            }
            restartLater((e == 6 || e == 7) ? 200 : 1500);
        }

        @Override public void onResults(Bundle b) {
            ArrayList<String> l = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            AppState.voiceNote = "";
            if (l == null || l.isEmpty()) { restartLater(150); return; }
            handle(l);
        }
    };

    /* ---------------- speech out ---------------- */
    private void afterSpeak() {
        main.post(new Runnable() {
            @Override public void run() {
                speaking = false;
                if (followUp) { followUp = false; setAwake(true); }
                if (running) restartLater(250);
            }
        });
    }

    private void say(final String text) {
        AppState.say = text;
        main.post(new Runnable() {
            @Override public void run() {
                if (!Esp.voiceReply() || !ttsReady) {
                    speaking = false;
                    restartLater(300);
                    return;
                }
                speaking = true;
                killRec();
                unmute();
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + (++uttr));
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (speaking) {
                            speaking = false;
                            if (followUp) { followUp = false; setAwake(true); }
                            startRec();
                        }
                    }
                }, Math.max(9000, text.length() * 110L));
            }
        });
    }

    /* ---------------- commands ---------------- */
    private void setAwake(boolean on) {
        awakeUntil = on ? System.currentTimeMillis() + 10000 : 0;
        AppState.awake = on;
        if (on) {
            main.postDelayed(new Runnable() {
                @Override public void run() {
                    if (System.currentTimeMillis() >= awakeUntil) AppState.awake = false;
                }
            }, 10200);
        }
    }

    private void handle(ArrayList<String> alts) {
        String best = alts.get(0);
        AppState.heard = best;
        boolean awake = System.currentTimeMillis() < awakeUntil;

        if (awake) {
            setAwake(false);
            runCommand(Parser.parse(best, AppState.names), true, best);
            return;
        }
        if (!Esp.needWake()) {
            runCommand(Parser.parse(best, AppState.names), false, best);
            return;
        }
        String src = null;
        for (String s : alts) { if (Parser.hasWake(s)) { src = s; break; } }
        if (src == null) { restartLater(100); return; }

        String rest = Parser.stripWake(src);
        Parser.Cmd c = rest.isEmpty() ? null : Parser.parse(rest, AppState.names);
        if (c != null || !rest.isEmpty()) {
            runCommand(c, true, rest);
        } else {
            setAwake(true);
            say("Yes boss.");
        }
    }

    private void askAi(final String text) {
        AppState.thinking = true;
        AppState.question = text;
        AppState.answer = "";
        Esp.IO.execute(new Runnable() {
            @Override public void run() {
                String ans;
                boolean ok = true;
                try {
                    ans = Llm.ask(text);
                    if (ans.isEmpty()) { ans = "Is sawaal ka jawab nahi mila boss."; ok = false; }
                } catch (Exception e) {
                    ans = Llm.friendlyError(e);
                    ok = false;
                }
                AppState.thinking = false;
                AppState.answer = ans;
                followUp = ok;
                say(ans);
            }
        });
    }

    private void runCommand(final Parser.Cmd c, final boolean reportNull, final String text) {
        if (c == null || c.intent.equals("noaction")) {
            if (reportNull && text != null && !text.trim().isEmpty() && Esp.llmOn()) { askAi(text.trim()); return; }
            if (reportNull) say(c == null ? "Samjha nahi boss, dobara bolo." : "On karna hai ya off, boss?");
            else restartLater(100);
            return;
        }
        Esp.IO.execute(new Runnable() {
            @Override public void run() {
                String[] names = AppState.names;
                if (c.intent.equals("status")) {
                    StringBuilder b = new StringBuilder();
                    for (int i = 0; i < 4; i++) {
                        if (AppState.states[i]) { if (b.length() > 0) b.append(" aur "); b.append(names[i]); }
                    }
                    say(b.length() > 0 ? b + " on hai boss." : "Sab kuch off hai boss.");
                    return;
                }
                if (c.intent.equals("ask")) { setAwake(true); say("Kaunsa " + c.kind + " boss? Number bolo."); return; }
                if (c.intent.equals("noaction")) { setAwake(true); say("On karna hai ya off, boss?"); return; }

                if (!AppState.connected) Esp.refresh();
                if (!AppState.connected) { say("ESP32 se connect nahi ho paya boss."); return; }

                if (c.intent.equals("all")) {
                    boolean ok = Esp.setAll(c.on);
                    say(ok ? "Sab " + (c.on ? "on" : "off") + " kar diya boss." : "Command fail ho gaya boss.");
                    return;
                }
                StringBuilder parts = new StringBuilder();
                boolean ok = true, any = false;
                for (int[] a : c.actions) {
                    if (a[0] < 0) continue;
                    any = true;
                    ok = Esp.set(a[0] + 1, a[1] == 1) && ok;
                    if (parts.length() > 0) parts.append(", ");
                    parts.append(names[a[0]]).append(a[1] == 1 ? " on" : " off");
                }
                if (!any) { say("Ye device mujhe nahi mila boss."); return; }
                say(ok ? parts + " kar diya boss." : "Command fail ho gaya boss.");
            }
        });
    }
}
