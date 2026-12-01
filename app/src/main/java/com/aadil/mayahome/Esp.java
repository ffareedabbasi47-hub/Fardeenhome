package com.aadil.mayahome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.URLConnection;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to the ESP32 over Wi-Fi (HTTP). Default address: 192.168.4.1 (ESP32's own Wi-Fi "Maya-Home"). */
final class Esp {
    static final ExecutorService IO = Executors.newFixedThreadPool(6);

    private static Context ctx;
    private static SharedPreferences sp;
    private static ScheduledExecutorService poller;
    private static volatile long lastDetect = 0;

    static synchronized void init(Context c) {
        if (ctx == null) {
            ctx = c.getApplicationContext();
            sp = ctx.getSharedPreferences("maya", Context.MODE_PRIVATE);
            loadNames();
        }
        if (poller == null) {
            poller = Executors.newSingleThreadScheduledExecutor();
            poller.scheduleWithFixedDelay(new Runnable() {
                @Override public void run() {
                    try {
                        if (!refresh()) {
                            long now = System.currentTimeMillis();
                            if (now - lastDetect > 12000) detect();
                        }
                    } catch (Throwable t) { /* keep polling */ }
                }
            }, 1, 2, TimeUnit.SECONDS);
        }
    }

    /* ---------------- config ---------------- */
    static String ip()    { return sp.getString("ip", "192.168.4.1"); }
    static String id()    { return sp.getString("id", "E0:E2:E6:CD:8F:30"); }
    static String pw()    { return sp.getString("pw", "Fardeen@123"); }
    static String lang()  { return sp.getString("lang", "hi-IN"); }
    static boolean needWake()   { return sp.getBoolean("needWake", true); }
    static boolean voiceReply() { return sp.getBoolean("voiceReply", true); }
    static String llmProvider() { return sp.getString("llmProvider", "claude"); }
    static String llmKey()      { return sp.getString("llmKey", ""); }
    static String llmModel()    { return sp.getString("llmModel", ""); }
    static boolean llmOn()      { return sp.getBoolean("llmOn", true) && !llmKey().trim().isEmpty(); }

    private static void loadNames() {
        String[] d = {"Bulb 1", "Bulb 2", "Fan 1", "Fan 2"};
        String[] n = new String[4];
        for (int i = 0; i < 4; i++) n[i] = sp.getString("n" + i, d[i]);
        AppState.names = n;
    }

    static String configJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("ip", ip());
            o.put("id", id());
            o.put("pw", pw());
            o.put("lang", lang());
            o.put("needWake", needWake());
            o.put("voiceReply", voiceReply());
            o.put("llmProvider", llmProvider());
            o.put("llmKey", llmKey());
            o.put("llmModel", llmModel());
            o.put("llmOn", sp.getBoolean("llmOn", true));
            JSONArray a = new JSONArray();
            for (String s : AppState.names) a.put(s);
            o.put("names", a);
            return o.toString();
        } catch (Exception e) { return "{}"; }
    }

    static void saveConfig(String json) {
        try {
            JSONObject o = new JSONObject(json);
            SharedPreferences.Editor e = sp.edit();
            if (o.has("ip")) e.putString("ip", o.getString("ip").trim());
            if (o.has("id")) e.putString("id", o.getString("id").trim());
            if (o.has("pw")) e.putString("pw", o.getString("pw"));
            if (o.has("lang")) e.putString("lang", o.getString("lang"));
            if (o.has("needWake")) e.putBoolean("needWake", o.getBoolean("needWake"));
            if (o.has("voiceReply")) e.putBoolean("voiceReply", o.getBoolean("voiceReply"));
            if (o.has("llmProvider")) e.putString("llmProvider", o.getString("llmProvider"));
            if (o.has("llmKey")) e.putString("llmKey", o.getString("llmKey").trim());
            if (o.has("llmModel")) e.putString("llmModel", o.getString("llmModel").trim());
            if (o.has("llmOn")) e.putBoolean("llmOn", o.getBoolean("llmOn"));
            if (o.has("names")) {
                JSONArray a = o.getJSONArray("names");
                for (int i = 0; i < 4 && i < a.length(); i++) {
                    String s = a.getString(i).trim();
                    if (!s.isEmpty()) e.putString("n" + i, s);
                }
            }
            e.apply();
            loadNames();
        } catch (Exception ignored) { }
    }

    /* ---------------- http ---------------- */
    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String url(String path) {
        return "http://" + ip() + path + "?id=" + enc(id()) + "&key=" + enc(pw());
    }

    /** returns body, "401" for wrong id/password, or null if unreachable */
    private static String http(String urlStr, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            URL u = new URL(urlStr);
            Network wn = wifiNet();
            c = (HttpURLConnection) (wn != null ? wn.openConnection(u) : u.openConnection());
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setUseCaches(false);
            int code = c.getResponseCode();
            if (code == 401) return "401";
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Wi-Fi network (ESP32 ka apna Wi-Fi bina internet ka hota hai, isliye uska Network object seedha use karte hain). */
    @SuppressWarnings("deprecation")
    static Network wifiNet() {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return n;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Internet wala network (mobile data ya Wi-Fi jisme internet ho) - AI ke liye. */
    @SuppressWarnings("deprecation")
    static Network internetNet() {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return n;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private static void applyStatus(String json) {
        for (int i = 1; i <= 4; i++) {
            Matcher m = Pattern.compile("\"bulb" + i + "\"\\s*:\\s*(true|false)").matcher(json);
            if (m.find()) AppState.states[i - 1] = "true".equals(m.group(1));
        }
    }

    static boolean refresh() {
        String r = http(url("/api/status"), 2500);
        if (r == null) {
            AppState.connected = false;
            AppState.espNote = "ESP32 nahi mila. Phone ke Wi-Fi me Maya-Home se judo.";
            return false;
        }
        if (r.equals("401")) {
            AppState.connected = false;
            AppState.espNote = "Box ID ya password galat hai.";
            return false;
        }
        applyStatus(r);
        AppState.connected = true;
        AppState.ip = ip();
        AppState.espNote = "";
        return true;
    }

    static boolean set(int n, boolean on) {
        String r = http(url("/bulb" + n + "/" + (on ? "on" : "off")), 3500);
        if (r == null || r.equals("401")) return false;
        applyStatus(r);
        AppState.connected = true;
        return true;
    }

    static boolean setAll(boolean on) {
        String r = http(url("/all/" + (on ? "on" : "off")), 3500);
        if (r == null || r.equals("401")) return false;
        applyStatus(r);
        AppState.connected = true;
        return true;
    }

    /* ---------------- auto detect ---------------- */
    static void resetDetectTimer() { lastDetect = 0; }

    private static String ping(String host, int ms) {
        String r = http("http://" + host + "/api/ping", ms);
        if (r != null && r.contains("ESP32_MayaHome_Control")) return r;
        return null;
    }

    private static String idFrom(String json) {
        Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static List<String> prefixes() {
        Set<String> set = new LinkedHashSet<String>();
        String[] parts = ip().split("\\.");
        if (parts.length == 4) set.add(parts[0] + "." + parts[1] + "." + parts[2]);
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = ni.getName();
                boolean wifiLike = name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan") || name.startsWith("softap");
                if (!wifiLike) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String h = a.getHostAddress();
                        int k = h.lastIndexOf('.');
                        if (k > 0) set.add(h.substring(0, k));
                    }
                }
            }
        } catch (Exception ignored) { }
        set.add("192.168.4");
        set.add("192.168.43");
        set.add("172.20.10");
        set.add("192.168.1");
        set.add("192.168.0");
        return new ArrayList<String>(set);
    }

    private static String[] scan(String prefix) {
        ExecutorService ex = Executors.newFixedThreadPool(40);
        final String[][] hit = new String[1][];
        List<Future<?>> fs = new ArrayList<Future<?>>();
        for (int i = 1; i <= 254; i++) {
            final String h = prefix + "." + i;
            fs.add(ex.submit(new Runnable() {
                @Override public void run() {
                    if (hit[0] != null) return;
                    String d = ping(h, 600);
                    if (d != null && hit[0] == null) hit[0] = new String[]{h, idFrom(d)};
                }
            }));
        }
        for (Future<?> f : fs) {
            try { f.get(); } catch (Exception ignored) { }
        }
        ex.shutdownNow();
        return hit[0];
    }

    static void detect() {
        if (AppState.detecting) return;
        AppState.detecting = true;
        lastDetect = System.currentTimeMillis();
        try {
                String found = null, foundId = null;
            List<String> quick = new ArrayList<String>();
            quick.add(ip());
            if (!quick.contains("192.168.4.1")) quick.add("192.168.4.1");
            for (String h : quick) {
                String d = ping(h, 1200);
                if (d != null) { found = h; foundId = idFrom(d); break; }
            }
            if (found == null) {
                for (String p : prefixes()) {
                    String[] hit = scan(p);
                    if (hit != null) { found = hit[0]; foundId = hit[1]; break; }
                }
            }
            if (found != null) {
                SharedPreferences.Editor e = sp.edit();
                e.putString("ip", found);
                if (foundId != null && !foundId.equals("00:00:00:00:00:00")) e.putString("id", foundId);
                e.apply();
                refresh();
            }
        } finally {
            AppState.detecting = false;
        }
    }
}
