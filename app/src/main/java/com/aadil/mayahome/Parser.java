package com.aadil.mayahome;

import java.util.ArrayList;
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

    private static final String WORDS = "maya|maaya|mayaa|maia|maiya|मया|माया|मायरा";
    private static final Pattern WAKE = Pattern.compile("(" + WORDS + ")", Pattern.CASE_INSENSITIVE);
    private static final Pattern WAKE_STRIP = Pattern.compile(
            "(hello|hallo|helo|hullo|hey|hi|हेलो|हैलो|हेल्लो|हलो|हे)?\\s*(" + WORDS + ")", Pattern.CASE_INSENSITIVE);

    private static final String[][] RULES = {
            {"बल्ब|बल्व|बलब|बल्प", " bulb "},
            {"\\bball\\b|\\bbulp\\b|\\bbub\\b", " bulb "},
            {"फैन|फेन|पंखा|पंखे|पंखें", " fan "},
            {"\\bpankha\\b|\\bpakha\\b", " fan "},
            {"लाइट|लाईट", " light "},
            {"ऑन|आन|चालू|चालु|चला|जला|शुरू|चालो", " on "},
            {"\\bchalu\\b|\\bchalao\\b|\\bchala\\b|\\bjalao\\b|\\bjala\\b|\\bshuru\\b|\\bstart\\b|\\bkhol\\b|\\bkholo\\b", " on "},
            {"ऑफ|बंद|बन्द|बुझा|बंध", " off "},
            {"\\bband\\b|\\bbandh\\b|\\bbujha\\b|\\bbujhao\\b|\\bstop\\b", " off "},
            {"सब|सभी|सारे", " all "},
            {"\\bsab\\b|\\bsabhi\\b|\\bsare\\b|\\bsaare\\b|\\beverything\\b", " all "},
            {"१", " 1 "}, {"२", " 2 "}, {"३", " 3 "}, {"४", " 4 "},
            {"एक", " 1 "}, {"दो", " 2 "}, {"तीन", " 3 "}, {"चार", " 4 "},
            {"(bulb|fan|light)s?\\s*(one|ek|won)\\b", "$1 1"},
            {"(bulb|fan|light)s?\\s*(two|do|to|too)\\b", "$1 2"},
            {"(bulb|fan|light)s?\\s*(three|teen)\\b", "$1 3"},
            {"(bulb|fan|light)s?\\s*(four|for|char)\\b", "$1 4"},
            {"(bulb|fan|light)s?(\\d)", "$1 $2"},
            {"\\band\\b|\\baur\\b|और|\\bthen\\b|,", " | "}
    };

    static boolean hasWake(String s) {
        return s != null && WAKE.matcher(s).find();
    }

    static String stripWake(String s) {
        return WAKE_STRIP.matcher(s == null ? "" : s).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    static String norm(String raw) {
        String t = " " + (raw == null ? "" : raw.toLowerCase(Locale.ROOT)) + " ";
        for (String[] r : RULES) t = t.replaceAll(r[0], r[1]);
        return t.replaceAll("\\s+", " ").trim();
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
