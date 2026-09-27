package com.baidu.iov.sal.nlu;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recognized text -> commands. Java port of voice/nlu/nlu.py over the same lexicon JSON;
 * the two must give the same answers (NluTest runs voice/nlu/cases.json against both).
 * Term syntax is documented in nlu.py.
 */
public final class Nlu {

    /** Where lexicon JSON comes from: app assets on the car, files in unit tests. */
    public interface Source {
        String read(String lang) throws Exception;
    }

    // ---- text folding -------------------------------------------------------------

    private static final Map<Character, String> FOLD = new HashMap<>();
    static {
        String[][] pairs = {
            {"ة", "ه"}, {"ى", "ي"}, {"ڨ", "ق"}, {"ظ", "ض"}, {"گ", "ك"}, {"ک", "ك"}, {"پ", "ب"}, {"ڤ", "ف"},
            {"چ", "ج"}, {"ژ", "ز"}, {"ی", "ي"}, {"ـ", ""}, {"ء", ""},
        };
        for (String[] p : pairs) FOLD.put(p[0].charAt(0), p[1]);
        for (int i = 0; i < 10; i++) {
            FOLD.put((char) (0x0660 + i), String.valueOf(i));   // Arabic-Indic digits
            FOLD.put((char) (0x06F0 + i), String.valueOf(i));   // Persian digits
        }
    }
    private static final Pattern MARKS = Pattern.compile("\\p{Mn}+");
    private static final Pattern ARABIC = Pattern.compile("[\\u0600-\\u06ff]");
    private static final Pattern DECIMAL = Pattern.compile("(?<=\\d)[.,](?=\\d)");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}%\\x00]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");

    public static String fold(String s) {
        s = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        s = MARKS.matcher(s).replaceAll("");
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            String r = FOLD.get(c);
            if (r == null) b.append(c); else b.append(r);
        }
        return b.toString();
    }

    public static String normalize(String text) {
        String s = fold(text);
        s = DECIMAL.matcher(s).replaceAll("\u0000");
        s = NON_WORD.matcher(s).replaceAll(" ").replace('\u0000', '.');
        s = s.replace('_', ' ');
        return SPACES.matcher(s).replaceAll(" ").trim();
    }

    static String compileTerm(String term) {
        boolean anchored = term.startsWith("^");
        if (anchored) term = term.replaceFirst("^\\^+", "");
        boolean bare = term.startsWith("=");
        if (bare) term = term.replaceFirst("^=+", "");
        boolean infix = term.startsWith("*");   // matches inside a word too (طفيلكليم)
        if (infix) term = term.replaceFirst("^\\*+", "");
        boolean wordEnd = term.endsWith("_");
        if (wordEnd) term = term.substring(0, term.length() - 1);
        term = fold(term);
        String pre = anchored ? "^" : infix ? "" : "(?:^| )";
        if (ARABIC.matcher(term).find() && !bare && !infix) pre += "(?:[وفبلك])?(?:الا|ال|لا|ل)?";   // لاكليم = la clim
        return pre + "(?:" + term + ")" + (wordEnd ? "(?= |$)" : "");
    }

    /** Any-of list of terms compiled into one regex. */
    static final class Terms {
        final Pattern rx;

        Terms(List<String> terms) {
            if (terms == null || terms.isEmpty()) { rx = null; return; }
            StringBuilder b = new StringBuilder();
            for (String t : terms) {
                if (b.length() > 0) b.append('|');
                b.append(compileTerm(t));
            }
            rx = Pattern.compile(b.toString());
        }

        boolean in(String text) { return rx != null && rx.matcher(text).find(); }

        boolean present() { return rx != null; }
    }

    /** Intent trigger: `any` terms, or every group of one `all` combo. */
    static final class Rule {
        final Terms any;
        final List<List<Terms>> all = new ArrayList<>();

        Rule(Map<String, Object> spec) {
            any = new Terms(strings(spec.get("any")));
            Object combos = spec.get("all");
            if (combos instanceof List) {
                for (Object combo : (List<?>) combos) {
                    List<Terms> groups = new ArrayList<>();
                    for (Object g : (List<?>) combo) groups.add(new Terms(strings(g)));
                    all.add(groups);
                }
            }
        }

        boolean in(String text) {
            if (any.in(text)) return true;
            for (List<Terms> combo : all) {
                boolean ok = true;
                for (Terms g : combo) if (!g.in(text)) { ok = false; break; }
                if (ok) return true;
            }
            return false;
        }
    }

    // ---- lexicon ------------------------------------------------------------------

    public final String lang;
    private final Map<String, Double> numWords = new HashMap<>();
    private final Map<String, Double> numMult = new HashMap<>();
    private final Set<String> numJoiners = new HashSet<>();
    private final List<String> joinerPrefixes = new ArrayList<>();
    private final Set<String> numWeak = new HashSet<>();
    private final Terms half;
    private final List<String> strongSep = new ArrayList<>();
    private final List<String> weakSep = new ArrayList<>();
    private final List<String> order;
    private final Map<String, Rule> intents = new LinkedHashMap<>();
    private final Map<String, Terms> actions = new LinkedHashMap<>();
    private final Map<String, Map<String, Terms>> intentActions = new LinkedHashMap<>();
    private final Map<String, Terms> ent = new LinkedHashMap<>();
    private final Map<String, Map<String, Terms>> slots = new LinkedHashMap<>();
    private final Map<String, Terms> apps = new LinkedHashMap<>();
    private final List<String> speechPrefix = new ArrayList<>();
    private final Map<String, Object> promote;

    public static Nlu load(String lang, Source src) throws Exception {
        return new Nlu(lang, loadRaw(lang, src));
    }

    @SuppressWarnings("unchecked")
    private Nlu(String lang, Map<String, Object> raw) {
        this.lang = lang;
        Map<String, Object> n = map(raw.get("numbers"));
        for (Map.Entry<String, Object> e : map(n.get("words")).entrySet())
            numWords.put(fold(e.getKey()), ((Number) e.getValue()).doubleValue());
        for (Map.Entry<String, Object> e : map(n.get("multipliers")).entrySet())
            numMult.put(fold(e.getKey()), ((Number) e.getValue()).doubleValue());
        for (String j : strings(n.get("joiners"))) numJoiners.add(fold(j));
        for (String p : strings(n.get("joiner_prefixes"))) joinerPrefixes.add(fold(p));
        for (String w : strings(n.get("weak"))) numWeak.add(fold(w));
        half = new Terms(strings(n.get("half_after_number")));
        Map<String, Object> seps = map(raw.get("separators"));
        for (String s : strings(seps.get("strong"))) strongSep.add(fold(s));
        for (String s : strings(seps.get("weak"))) weakSep.add(fold(s));
        order = strings(raw.get("intent_order"));
        for (Map.Entry<String, Object> e : map(raw.get("intents")).entrySet())
            intents.put(e.getKey(), new Rule(map(e.getValue())));
        for (Map.Entry<String, Object> e : map(raw.get("actions")).entrySet())
            actions.put(e.getKey(), new Terms(strings(e.getValue())));
        for (Map.Entry<String, Object> e : map(raw.get("intent_actions")).entrySet()) {
            Map<String, Terms> acts = new LinkedHashMap<>();
            for (Map.Entry<String, Object> a : map(e.getValue()).entrySet())
                acts.put(a.getKey(), new Terms(strings(a.getValue())));
            intentActions.put(e.getKey(), acts);
        }
        for (Map.Entry<String, Object> e : map(raw.get("entities")).entrySet())
            ent.put(e.getKey(), new Terms(strings(e.getValue())));
        for (Map.Entry<String, Object> e : map(raw.get("slots")).entrySet()) {
            Map<String, Terms> s = new LinkedHashMap<>();
            for (Map.Entry<String, Object> k : map(e.getValue()).entrySet())
                s.put(k.getKey(), new Terms(strings(k.getValue())));
            slots.put(e.getKey(), s);
        }
        for (Map.Entry<String, Object> e : map(raw.get("apps")).entrySet())
            apps.put(e.getKey(), new Terms(strings(e.getValue())));
        for (String p : strings(raw.get("speech_prefixes"))) speechPrefix.add(fold(p));
        promote = map(raw.get("promote"));
    }

    static Map<String, Object> loadRaw(String lang, Source src) throws Exception {
        Map<String, Object> raw = map(MiniJson.parse(src.read(lang)));
        for (String inc : strings(raw.get("include"))) {
            Map<String, Object> incRaw = loadRaw(inc, src);
            incRaw.remove("intent_order");      // the including language decides priority
            raw = merge(raw, incRaw);
        }
        return raw;
    }

    /** Lists concatenate (no duplicates), maps merge, scalars keep the base value. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> extra) {
        Map<String, Object> out = new LinkedHashMap<>(base);
        for (Map.Entry<String, Object> e : extra.entrySet()) {
            Object b = out.get(e.getKey());
            Object v = e.getValue();
            if (!out.containsKey(e.getKey())) {
                out.put(e.getKey(), v);
            } else if (b instanceof List && v instanceof List) {
                List<Object> l = new ArrayList<>((List<Object>) b);
                for (Object x : (List<Object>) v) if (!l.contains(x)) l.add(x);
                out.put(e.getKey(), l);
            } else if (b instanceof Map && v instanceof Map) {
                out.put(e.getKey(), merge((Map<String, Object>) b, (Map<String, Object>) v));
            }
        }
        return out;
    }

    // ---- numbers ------------------------------------------------------------------

    String wordsToDigits(String text) {
        String[] toks = text.isEmpty() ? new String[0] : text.split(" ");
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < toks.length) {
            double[] r = readNumber(toks, i);
            int j = (int) r[1];
            if (j == i) { out.add(toks[i]); i++; continue; }
            double val = r[0];
            // '20 و نص', and '20 درجة و نص' / 'vingt et un degrés et demi' with the unit in between
            List<String> unit = new ArrayList<>();
            if (j < toks.length && (ent.get("degree").in(toks[j]) || ent.get("percent").in(toks[j])))
                unit.add(toks[j]);
            String rest = join(toks, j + unit.size(), j + unit.size() + 4);
            Matcher m = half.present() ? half.rx.matcher(rest) : null;
            if (m != null && m.lookingAt()) {
                val += 0.5;
                j += unit.size() + m.group().trim().split(" ").length;
            } else {
                unit.clear();
            }
            out.add(val == Math.rint(val) ? String.valueOf((long) val) : String.valueOf(val));
            out.addAll(unit);
            i = j;
        }
        return String.join(" ", out);
    }

    private Double numToken(String t) {
        if (NUMBER.matcher(t).matches()) return Double.parseDouble(t);
        return numWords.get(t);
    }

    /** A number word, also with a joiner glued on ('وعشرين'). */
    private Double joinedNum(String t) {
        Double v = numToken(t);
        for (String p : joinerPrefixes) {
            if (v == null && t.startsWith(p)) v = numToken(t.substring(p.length()));
        }
        return v;
    }

    /** {value, end index}; end == start when no number starts at toks[i]. See nlu.py. */
    private double[] readNumber(String[] toks, int i) {
        double cur = 0;
        int j = i;
        List<String> used = new ArrayList<>();
        while (j < toks.length) {
            String t = toks[j];
            // 'واحد دو عشرين': دو is the joiner between a unit and a tens word (see nlu.py)
            if (!used.isEmpty() && numJoiners.contains(t) && cur < 10 && j + 1 < toks.length) {
                Double next = joinedNum(toks[j + 1]);
                if (next != null && next >= 10) {
                    j++;
                    continue;
                }
            }
            if (!used.isEmpty() && numMult.containsKey(t) && cur > 1 && cur < 10) {
                cur *= numMult.get(t);
                used.add(t);
                j++;
                continue;
            }
            Double v = numToken(t);
            if (v == null && !used.isEmpty()) {
                for (String p : joinerPrefixes) {
                    if (t.startsWith(p) && numToken(t.substring(p.length())) != null) {
                        v = numToken(t.substring(p.length()));
                        break;
                    }
                }
            }
            if (v != null) {
                cur += v;
                used.add(t);
                j++;
                continue;
            }
            if (!used.isEmpty() && numJoiners.contains(t) && j + 1 < toks.length && numToken(toks[j + 1]) != null) {
                j++;
                continue;
            }
            break;
        }
        boolean allWeak = true;
        for (String u : used) if (!numWeak.contains(u)) { allWeak = false; break; }
        if (used.isEmpty() || allWeak) return new double[]{0, i};
        return new double[]{cur, j};
    }

    // ---- parsing ------------------------------------------------------------------

    String intentOf(String text) {
        for (String name : order) {
            Rule r = intents.get(name);
            if (r != null && r.in(text)) return name;
        }
        return null;
    }

    String actionOf(String text, String intent) {
        Map<String, Terms> per = intent == null ? null : intentActions.get(intent);
        if (per != null) {
            for (Map.Entry<String, Terms> e : per.entrySet()) if (e.getValue().in(text)) return e.getKey();
        }
        for (String act : new String[]{"increase", "decrease", "set", "unset"}) {
            Terms t = actions.get(act);
            if (t != null && t.in(text)) return act;
        }
        return null;
    }

    /** 'وسكر الطاقات' -> 'و سكر الطاقات' when what follows the و is a command word. */
    private String unglue(String text) {
        List<String> glue = new ArrayList<>();
        for (String s : weakSep) if (s.length() == 1) glue.add(s);
        String[] toks = text.split(" ");
        for (int k = 1; k < toks.length; k++) {
            String t = toks[k];
            for (String g : glue) {
                String rest = t.substring(Math.min(g.length(), t.length()));
                if (t.startsWith(g) && rest.length() > 1 && (actionOf(rest, null) != null || intentOf(rest) != null)) {
                    toks[k] = g + " " + rest;
                    break;
                }
            }
        }
        return String.join(" ", toks);
    }

    List<String> split(String text) {
        List<String> parts = new ArrayList<>();
        parts.add(unglue(text));
        for (String sep : strongSep) {
            Pattern p = Pattern.compile("(?:^| )" + Pattern.quote(sep) + "(?= |$)");
            List<String> next = new ArrayList<>();
            for (String part : parts) next.addAll(Arrays.asList(p.split(part, -1)));
            parts = next;
        }
        List<String> pieces = new ArrayList<>();
        for (String part : parts) {
            List<String> chunks = new ArrayList<>();
            chunks.add(part);
            for (String sep : weakSep) {
                Pattern p = Pattern.compile(" " + Pattern.quote(sep) + " ");
                List<String> next = new ArrayList<>();
                for (String ch : chunks) next.addAll(Arrays.asList(p.split(ch, -1)));
                chunks = next;
            }
            // a weak split only stands if the right side can act on its own
            List<String> merged = new ArrayList<>();
            for (String ch : chunks) {
                ch = ch.trim();
                if (!merged.isEmpty() && intentOf(ch) == null && actionOf(ch, null) == null) {
                    merged.set(merged.size() - 1, merged.get(merged.size() - 1) + " " + ch);
                } else {
                    merged.add(ch);
                }
            }
            pieces.addAll(merged);
        }
        List<String> out = new ArrayList<>();
        for (String p : pieces) if (!p.trim().isEmpty()) out.add(p.trim());
        return out;
    }

    Map<String, Object> entities(String text, String intent) {
        Map<String, Object> e = new LinkedHashMap<>();
        Matcher m = NUMBER.matcher(text);
        if (m.find()) {
            e.put("value", Double.parseDouble(m.group()));
            e.put("unit", "number");
        }
        if (ent.get("degree").in(text)) e.put("unit", "degree");
        else if (ent.get("percent").in(text)) e.put("unit", "percent");
        String act = actionOf(text, intent);
        if (act != null) e.put("action", act);
        String[][] special = {{"max", "100"}, {"min", "1"}, {"mid", "50"}};
        for (String[] s : special) {
            if (ent.get(s[0]).in(text)) {
                e.put("value", Double.parseDouble(s[1]));
                e.put("unit", "percent");
                break;
            }
        }
        String pos = null, dir = null;
        if (ent.get("front").in(text)) pos = "front";
        else if (ent.get("rear").in(text)) pos = "rear";
        if (ent.get("right").in(text)) dir = "right";
        else if (ent.get("left").in(text)) dir = "left";
        if (ent.get("all").in(text)) {
            if (pos == null) pos = "both";
            if (dir == null) dir = "both";
        }
        if (pos != null) e.put("position", pos);
        if (dir != null) e.put("direction", dir);
        if (ent.get("abit").in(text) && !e.containsKey("value")) e.put("abit", true);
        Map<String, Terms> s = intent == null ? null : slots.get(intent);
        if (s != null) {
            for (Map.Entry<String, Terms> k : s.entrySet()) if (k.getValue().in(text)) e.put(k.getKey(), true);
        }
        if ("open_app".equals(intent)) {
            for (Map.Entry<String, Terms> a : apps.entrySet()) {
                if (a.getValue().in(text)) { e.put("app", a.getKey()); break; }
            }
        }
        return e;
    }

    public List<Command> parse(String rawText) {
        String text = wordsToDigits(normalize(rawText));
        List<Command> cmds = new ArrayList<>();
        String prev = null;
        for (String part : split(text)) {
            String intent = intentOf(part);
            if (intent == null) intent = prev;
            Map<String, Object> e = entities(part, intent);
            if (!e.containsKey("action") && !cmds.isEmpty() && cmds.get(cmds.size() - 1).entities.containsKey("action"))
                e.put("action", cmds.get(cmds.size() - 1).entities.get("action"));   // 'طفي الريح والكليم'
            intent = promote(intent, e);
            if ("play_text".equals(intent)) e.put("speech", stripPrefix(rawText));
            cmds.add(new Command(part, intent, e));
            prev = intent;
        }
        return cmds;
    }

    private String promote(String intent, Map<String, Object> e) {
        // 'زيد الكليم' / 'more A/C' asks for more air, not for the A/C switch
        Object act = e.get("action");
        if ("ac_control".equals(intent) && ("increase".equals(act) || "decrease".equals(act)) && !e.containsKey("value"))
            return "change_fan_speed";
        // 'turn the A/C to 22' names no temperature word, but 22 can only be a setpoint
        Map<String, Object> rule = intent == null ? null : map(promote.get(intent));
        if (rule != null && !rule.isEmpty() && e.get("value") instanceof Double) {
            double v = (Double) e.get("value");
            Object unit = e.get("unit");
            if (v >= ((Number) rule.get("min")).doubleValue() && v <= ((Number) rule.get("max")).doubleValue()
                    && ("number".equals(unit) || "degree".equals(unit))) {
                e.put("unit", "degree");
                Object a = e.get("action");
                if (!"set".equals(a) && !"increase".equals(a) && !"decrease".equals(a)) e.put("action", "set");
                return (String) rule.get("to");
            }
        }
        return intent;
    }

    private String stripPrefix(String raw) {
        String t = raw.trim();
        String low = fold(t);
        for (String p : speechPrefix) {
            if (low.startsWith(p)) return t.substring(Math.min(p.length(), t.length())).replaceAll("^[ ,:]+|[ ,:]+$", "");
        }
        return t;
    }

    // ---- helpers -------------------------------------------------------------

    private static String join(String[] toks, int from, int to) {
        StringBuilder b = new StringBuilder();
        for (int k = from; k < Math.min(to, toks.length); k++) {
            if (b.length() > 0) b.append(' ');
            b.append(toks[k]);
        }
        return b.toString();
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List) for (Object x : (List<?>) o) out.add(String.valueOf(x));
        return out;
    }
}
