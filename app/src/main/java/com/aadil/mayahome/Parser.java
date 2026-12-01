package com.aadil.mayahome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Understands Hindi / Hinglish / English voice commands for bulbs and fans. */
final class Parser {

    static final class Cmd {
        String intent;          // status | all | set | ask | noaction
        boolean on;
        String kind;
        final List<int[]> actions = new ArrayList<int[]>();   // {relayIndex, 1|0}
    }

    private static final class Seg {
        Boolean on;
        boolean all;
        final Set<Integer> targets = new LinkedHashSet<Integer>();
        String ask;
    }

    private static final String[][] RULES = {
            {"बल्ब|बल्व|बलब|बल्प", " bulb "},
            {"\\bball\\b|\\bbulp\\b|\\bbub\\b", " bulb "},
            {"फैन|फेन|पंखा|पंखे|पंखें", " fan "},
            {"\\bpankha\\b|\\bpakha\\b|\\bpankhe\\b|\\bpankhaa\\b", " fan "},
            {"\\bbatti\\b|\\bbati\\b|\\bbattee\\b|\\blamp\\b|\\btubelight\\b|\\btube light\\b|\\bled\\b|बत्ती|बती|लैंप", " bulb "},
            {"लाइट|लाईट", " light "},
            {"ऑन|आन|चालू|चालु|चला|जला|शुरू|चालो", " on "},
            {"\\bchaloo\\b|\\bchalaao\\b|\\bchalaoo\\b|\\bchalu\\b|\\bchalao\\b|\\bchala\\b|\\bjalao\\b|\\bjala\\b|\\bshuru\\b|\\bstart\\b|\\bkhol\\b|\\bkholo\\b", " on "},
            {"ऑफ|बंद|बन्द|बुझा|बंध", " off "},
            {"\\bband\\b|\\bbandh\\b|\\bbujha\\b|\\bbujhao\\b|\\bbujhaao\\b|\\bbujhado\\b|\\bstop\\b|\\bbandd\\b", " off "},
            {"सब|सभी|सारे", " all "},
            {"\\bsab\\b|\\bsabhi\\b|\\bsare\\b|\\bsaare\\b|\\beverything\\b", " all "},
            {"१", " 1 "}, {"२", " 2 "}, {"३", " 3 "}, {"४", " 4 "},
            {"एक", " 1 "}, {"दो", " 2 "}, {"तीन", " 3 "}, {"चार", " 4 "},
            {"(bulb|fan|light)s?\\s*(one|ek|won|wan|van|ik)\\b", "$1 1"},
            {"(bulb|fan|light)s?\\s*(two|do|to|too)\\b", "$1 2"},
            {"(bulb|fan|light)s?\\s*(three|teen|tree|free|thri)\\b", "$1 3"},
            {"(bulb|fan|light)s?\\s*(four|for|char)\\b", "$1 4"},
            {"(bulb|fan|light)s?(\\d)", "$1 $2"},
            {"\\band\\b|\\baur\\b|और|\\bthen\\b|,", " | "}
    };

    /* ---------- wake word (fuzzy: jarvis, jarwis, garvis, jar vis ...) ---------- */
    private static final Set<String> DEV_WAKE = new HashSet<String>(Arrays.asList(
            "जार्विस", "जारविस", "जर्विस", "जार्वीस", "जार्विश", "जरविस", "जारवीस", "जार्वी", "जारवि", "जार्विज"));
    private static final Set<String> GREET = new HashSet<String>(Arrays.asList(
            "hello", "hallo", "helo", "hullo", "hey", "hay", "hi", "ok", "okay", "हेलो", "हैलो", "हेल्लो", "हलो", "हे", "हेय", "ओके"));

    static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    private static boolean isWakeTok(String t) {
        if (DEV_WAKE.contains(t)) return true;
        if (!t.matches("[a-z]+")) return false;
        if (t.equals("jarvis")) return true;
        if (t.length() < 5 || t.length() > 8) return false;
        int d = lev(t, "jarvis");
        return d <= 1 || (d == 2 && "jgchyd".indexOf(t.charAt(0)) >= 0);
    }

    private static String[] words(String s) {
        String t = (s == null ? "" : s.toLowerCase(Locale.ROOT)).replaceAll("[.,!?;:\"'।]", " ").trim();
        return t.isEmpty() ? new String[0] : t.split("\\s+");
    }

    static boolean hasWake(String s) {
        String[] w = words(s);
        for (int i = 0; i < w.length; i++) {
            if (isWakeTok(w[i])) return true;
            if (i + 1 < w.length && isWakeTok(w[i] + w[i + 1])) return true;
        }
        return false;
    }

    static String stripWake(String s) {
        String[] w = words(s);
        List<String> out = new ArrayList<String>();
        int skip = -1;
        for (int i = 0; i < w.length; i++) {
            boolean one = isWakeTok(w[i]);
            boolean two = !one && i + 1 < w.length && isWakeTok(w[i] + w[i + 1]);
            if (one || two) {
                if (!out.isEmpty() && GREET.contains(out.get(out.size() - 1))) out.remove(out.size() - 1);
                if (two) i++;
                continue;
            }
            out.add(w[i]);
        }
        StringBuilder b = new StringBuilder();
        for (String x : out) b.append(x).append(' ');
        return b.toString().trim();
    }

    /* ---------- auto-correct (fuzzy match for misheard words) ---------- */
    private static final Map<String, String> ALIAS = new HashMap<String, String>();
    static {
        String[][] a = {
                {"blub", "bulb"}, {"bolb", "bulb"}, {"bulv", "bulb"}, {"bulbe", "bulb"}, {"bulbs", "bulb"}, {"bulbb", "bulb"}, {"bub", "bulb"},
                {"fen", "fan"}, {"fun", "fan"}, {"phan", "fan"}, {"faan", "fan"}, {"fans", "fan"}, {"fann", "fan"},
                {"of", "off"}, {"oph", "off"}, {"aff", "off"}, {"ofh", "off"}, {"onn", "on"}, {"oon", "on"}, {"aan", "on"},
                {"tubelight", "bulb"}, {"lite", "light"}, {"lights", "light"}
        };
        for (String[] x : a) ALIAS.put(x[0], x[1]);
    }
    private static final String[][] FUZZ = {
            {"bulb", "bulb"}, {"light", "light"}, {"chalu", "on"}, {"chalao", "on"}, {"jalao", "on"},
            {"band", "off"}, {"bujha", "off"}, {"bujhao", "off"}, {"pankha", "fan"}, {"status", "status"}
    };
    private static final Set<String> CANON = new HashSet<String>(Arrays.asList("bulb", "fan", "light", "on", "off", "all", "status"));

    private static String fix(String tok) {
        String a = ALIAS.get(tok);
        if (a != null) return a;
        if (tok.length() < 4 || CANON.contains(tok) || !tok.matches("[a-z]+")) return tok;
        String best = null;
        int bestD = 99;
        for (String[] f : FUZZ) {
            int d = lev(tok, f[0]);
            int lim = f[0].length() <= 5 ? 1 : 2;
            if (d <= lim && d < bestD) { bestD = d; best = f[1]; }
        }
        return best != null ? best : tok;
    }

    private static String fixAll(String t) {
        String[] toks = t.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String tok : toks) sb.append(fix(tok)).append(' ');
        return sb.toString();
    }

    static String norm(String raw) {
        String t = " " + (raw == null ? "" : raw.toLowerCase(Locale.ROOT)) + " ";
        t = " " + fixAll(t) + " ";                       // pehle galat suna hua word theek karo
        for (String[] r : RULES) t = t.replaceAll(r[0], r[1]);
        return fixAll(t).replaceAll("\\s+", " ").trim();
    }

    private static Cmd mk(String intent) {
        Cmd c = new Cmd();
        c.intent = intent;
        return c;
    }

    /** relay i -> kind (fan|bulb) and number from its name, e.g. "Fan 2" */
    private static String kindOf(String nm) {
        if (nm.contains("fan")) return "fan";
        if (nm.contains("bulb") || nm.contains("light")) return "bulb";
        return null;
    }

    private static int numOf(String nm) {
        Matcher m = Pattern.compile("\\d").matcher(nm);
        return m.find() ? Integer.parseInt(m.group()) : -1;
    }

    private static Seg parseSeg(String seg, String[] names) {
        Seg s = new Seg();
        boolean hasOn = Pattern.compile("\\bon\\b").matcher(seg).find();
        boolean hasOff = Pattern.compile("\\boff\\b").matcher(seg).find();
        s.on = (hasOn && !hasOff) ? Boolean.TRUE : (hasOff ? Boolean.FALSE : null);
        s.all = Pattern.compile("\\ball\\b").matcher(seg).find();

        for (int i = 0; i < 4; i++) {
            String nm = norm(names[i]);
            if (nm.length() > 2 && seg.contains(nm)) s.targets.add(i);
        }

        Matcher m = Pattern.compile("\\b(bulb|fan|light)\\s*(\\d)?\\b").matcher(seg);
        while (m.find()) {
            String kind = m.group(1).equals("light") ? "bulb" : m.group(1);
            int num = m.group(2) != null ? Integer.parseInt(m.group(2)) : -1;
            List<Integer> matches = new ArrayList<Integer>();
            for (int i = 0; i < 4; i++) {
                String nm = norm(names[i]);
                String k = kindOf(nm);
                if (k != null && k.equals(kind) && (num == -1 || numOf(nm) == num)) matches.add(i);
            }
            if (matches.size() == 1 || (num != -1 && matches.size() >= 1)) s.targets.addAll(matches);
            else if (matches.size() > 1) s.ask = kind;
            else if (num != -1) s.targets.add(-1);
        }
        return s;
    }

    static Cmd parse(String raw, String[] names) {
        String t = norm(raw);
        if (t.isEmpty()) return null;

        if (Pattern.compile("status|kya kya|kaun kaun|kon kon|क्या क्या|कौन कौन").matcher(t).find()) return mk("status");
        if (Pattern.compile("batao|bata do").matcher(t).find()
                && !Pattern.compile("\\b(on|off)\\b").matcher(t).find()) return mk("status");

        List<Seg> parsed = new ArrayList<Seg>();
        for (String part : t.split("\\|")) {
            part = part.trim();
            if (!part.isEmpty()) parsed.add(parseSeg(part, names));
        }

        Boolean lastOn = null;
        for (int i = parsed.size() - 1; i >= 0; i--) {
            Seg p = parsed.get(i);
            if (p.on == null) p.on = lastOn; else lastOn = p.on;
        }

        Seg allSeg = null;
        boolean anyTarget = false;
        for (Seg p : parsed) {
            if (p.all && p.on != null && allSeg == null) allSeg = p;
            if (!p.targets.isEmpty()) anyTarget = true;
        }
        if (allSeg != null && !anyTarget) {
            Cmd c = mk("all");
            c.on = allSeg.on;
            return c;
        }

        Cmd out = mk("set");
        for (Seg p : parsed) {
            if (p.ask != null && p.on != null) {
                Cmd c = mk("ask");
                c.kind = p.ask;
                return c;
            }
            if (p.on != null) for (int i : p.targets) out.actions.add(new int[]{i, p.on ? 1 : 0});
        }
        if (!out.actions.isEmpty()) return out;
        if (anyTarget) return mk("noaction");
        return null;
    }
}
