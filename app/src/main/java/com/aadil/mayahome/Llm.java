package com.aadil.mayahome;

import android.net.Network;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** AI assistant: answers questions using the user's own API key (Claude, OpenAI or Gemini). */
final class Llm {
    private static final List<String[]> history = new ArrayList<String[]>();   // {role, text}

    static String defaultModel(String provider) {
        if ("openai".equals(provider)) return "gpt-4o-mini";
        if ("gemini".equals(provider)) return "gemini-2.0-flash";
        return "claude-haiku-5-5";
    }

    private static String systemPrompt() {
        StringBuilder st = new StringBuilder();
        String[] names = AppState.names;
        for (int i = 0; i < 4; i++) {
            if (i > 0) st.append(", ");
            st.append(names[i]).append(": ").append(AppState.states[i] ? "on" : "off");
        }
        return "You are Jarvis, a friendly voice assistant of a smart home in India. "
                + "The user speaks Hindi, Hinglish or English. Reply in the same style: if the user used Hindi or Hinglish, "
                + "answer in Hinglish written in Roman letters; if English, answer in English. "
                + "Keep answers short: at most 2 or 3 spoken sentences. No markdown, no lists, no emojis. "
                + "You can only answer questions; light and fan control is handled by the app itself. "
                + "Current devices: " + st + ".";
    }

    static synchronized String ask(String question) throws Exception {
        String provider = Esp.llmProvider();
        String key = Esp.llmKey().trim();
        String model = Esp.llmModel().trim();
        if (model.isEmpty()) model = defaultModel(provider);
        if (key.isEmpty()) throw new Exception("API key nahi hai");

        history.add(new String[]{"user", question});
        while (history.size() > 8) history.remove(0);
        // history must start with a user turn
        while (!history.isEmpty() && !"user".equals(history.get(0)[0])) history.remove(0);

        String answer;
        try {
            if ("openai".equals(provider)) answer = openai(key, model);
            else if ("gemini".equals(provider)) answer = gemini(key, model);
            else answer = claude(key, model);
        } catch (Exception e) {
            history.remove(history.size() - 1);
            throw e;
        }
        answer = clean(answer);
        history.add(new String[]{"assistant", answer});
        return answer;
    }

    static String clean(String s) {
        if (s == null) return "";
        return s.replaceAll("[*#`_>]", "").replaceAll("\\s*\\n+\\s*", ". ").replaceAll("\\s+", " ").trim();
    }

    static void clearHistory() { synchronized (Llm.class) { history.clear(); } }

    /* ---------------- providers ---------------- */
    private static String claude(String key, String model) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("max_tokens", 300);
        body.put("system", systemPrompt());
        JSONArray msgs = new JSONArray();
        for (String[] h : history) msgs.put(new JSONObject().put("role", h[0]).put("content", h[1]));
        body.put("messages", msgs);
        String r = post("https://api.anthropic.com/v1/messages", body.toString(),
                new String[][]{{"x-api-key", key}, {"anthropic-version", "2023-06-01"}});
        JSONArray c = new JSONObject(r).getJSONArray("content");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < c.length(); i++) {
            JSONObject b = c.getJSONObject(i);
            if ("text".equals(b.optString("type"))) sb.append(b.optString("text"));
        }
        return sb.toString();
    }

    private static String openai(String key, String model) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("max_tokens", 300);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt()));
        for (String[] h : history) msgs.put(new JSONObject().put("role", h[0]).put("content", h[1]));
        body.put("messages", msgs);
        String r = post("https://api.openai.com/v1/chat/completions", body.toString(),
                new String[][]{{"Authorization", "Bearer " + key}});
        return new JSONObject(r).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content");
    }

    private static String gemini(String key, String model) throws Exception {
        JSONObject body = new JSONObject();
        body.put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", systemPrompt()))));
        JSONArray contents = new JSONArray();
        for (String[] h : history) {
            String role = "assistant".equals(h[0]) ? "model" : "user";
            contents.put(new JSONObject().put("role", role).put("parts", new JSONArray().put(new JSONObject().put("text", h[1]))));
        }
        body.put("contents", contents);
        body.put("generationConfig", new JSONObject().put("maxOutputTokens", 300));
        String r = post("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent", body.toString(),
                new String[][]{{"x-goog-api-key", key}});
        JSONArray parts = new JSONObject(r).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text"));
        return sb.toString();
    }

    private static String post(String urlStr, String body, String[][] headers) throws Exception {
        URL u = new URL(urlStr);
        Network n = Esp.internetNet();
        HttpURLConnection c = (HttpURLConnection) (n != null ? n.openConnection(u) : u.openConnection());
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(12000);
            c.setReadTimeout(30000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            for (String[] h : headers) c.setRequestProperty(h[0], h[1]);
            OutputStream os = c.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
            int code = c.getResponseCode();
            InputStream is = code < 400 ? c.getInputStream() : c.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
            }
            if (code >= 400) throw new Exception("HTTP " + code);
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }

    /** friendly Hinglish message for an error */
    static String friendlyError(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (m.contains("HTTP 401") || m.contains("HTTP 403")) return "API key galat lagti hai boss. Settings me check karo.";
        if (m.contains("HTTP 404")) return "Model ka naam galat hai boss. Settings me model theek karo.";
        if (m.contains("HTTP 429")) return "AI ki limit khatam ho gayi boss. Thodi der baad try karo.";
        if (m.contains("API key nahi")) return "Pehle settings me API key daalo boss.";
        return "AI se jawab nahi aaya boss. Internet check karo.";
    }
}
