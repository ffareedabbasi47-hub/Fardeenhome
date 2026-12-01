package com.aadil.mayahome;

/** Shared live state, read by the UI (WebView) and written by Esp / VoiceService. */
final class AppState {
    static volatile boolean connected = false;
    static volatile boolean listening = false;
    static volatile boolean awake = false;
    static volatile boolean detecting = false;
    static volatile boolean thinking = false;
    static volatile String question = "";
    static volatile String answer = "";
    static volatile String llmNote = "";
    static volatile String ip = "";
    static volatile String heard = "";
    static volatile String say = "";
    static volatile String espNote = "";
    static volatile String voiceNote = "";
    static final boolean[] states = new boolean[4];
    static volatile String[] names = {"Bulb 1", "Bulb 2", "Fan 1", "Fan 2"};

    static String q(String s) {
        if (s == null) s = "";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n' || c == '\r') b.append(' ');
            else b.append(c);
        }
        return b.append('"').toString();
    }

    static String toJson() {
        StringBuilder b = new StringBuilder("{");
        b.append("\"connected\":").append(connected);
        b.append(",\"listening\":").append(listening);
        b.append(",\"awake\":").append(awake);
        b.append(",\"detecting\":").append(detecting);
        b.append(",\"thinking\":").append(thinking);
        b.append(",\"question\":").append(q(question));
        b.append(",\"answer\":").append(q(answer));
        b.append(",\"llmNote\":").append(q(llmNote));
        b.append(",\"ip\":").append(q(ip));
        b.append(",\"heard\":").append(q(heard));
        b.append(",\"say\":").append(q(say));
        b.append(",\"espNote\":").append(q(espNote));
        b.append(",\"voiceNote\":").append(q(voiceNote));
        b.append(",\"states\":[");
        for (int i = 0; i < 4; i++) b.append(i > 0 ? "," : "").append(states[i]);
        b.append("],\"names\":[");
        String[] n = names;
        for (int i = 0; i < 4; i++) b.append(i > 0 ? "," : "").append(q(n[i]));
        b.append("]}");
        return b.toString();
    }
}
