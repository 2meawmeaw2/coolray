package com.baidu.iov.sal.nlu;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Runs voice/nlu/cases.json, the list the Python reference parser passes, against the Java port,
 * and checks voice/nlu/examples.json, the command list on the app's screen.
 */
public class NluTest {
    private static final File NLU_DIR = new File("../nlu");

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static boolean same(Object got, Object want) {
        if (got instanceof Number && want instanceof Number)
            return ((Number) got).doubleValue() == ((Number) want).doubleValue();
        return want.equals(got);
    }

    @Test
    public void casesMatchPythonReference() throws Exception {
        Nlu.Source src = lang -> read(new File(NLU_DIR, "lexicon/" + lang + ".json"));
        Map<String, Nlu> byLang = new HashMap<>();
        JSONArray cases = new JSONArray(read(new File(NLU_DIR, "cases.json")));
        StringBuilder failures = new StringBuilder();
        int bad = 0;
        for (int i = 0; i < cases.length(); i++) {
            JSONObject c = cases.getJSONObject(i);
            String lang = c.getString("lang");
            if (!byLang.containsKey(lang)) byLang.put(lang, Nlu.load(lang, src));
            List<Command> got = byLang.get(lang).parse(c.getString("text"));
            JSONArray want = c.getJSONArray("expect");
            boolean ok = got.size() == want.length();
            for (int k = 0; ok && k < want.length(); k++) {
                JSONObject w = want.getJSONObject(k);
                Command g = got.get(k);
                if (!w.getString("intent").equals(g.intent)) { ok = false; break; }
                JSONObject we = w.getJSONObject("entities");
                for (Iterator<String> it = we.keys(); it.hasNext(); ) {
                    String key = it.next();
                    if (!same(g.entities.get(key), we.get(key))) { ok = false; break; }
                }
            }
            if (!ok) {
                bad++;
                failures.append("\n[").append(lang).append("] ").append(c.getString("text"))
                        .append("\n   want ").append(want).append("\n   got  ").append(got);
            }
        }
        assertEquals("Java parser disagrees with cases.json:" + failures, 0, bad);
    }

    /** Every phrase on the screen's command list (examples.json) parses to what it says; see test_nlu.py. */
    @Test
    public void examplesParseAsListed() throws Exception {
        Nlu.Source src = lang -> read(new File(NLU_DIR, "lexicon/" + lang + ".json"));
        JSONObject ex = new JSONObject(read(new File(NLU_DIR, "examples.json")));
        JSONArray groups = ex.getJSONArray("groups");
        StringBuilder failures = new StringBuilder();
        for (String lang : new String[]{"ar-DZ", "fr", "en"}) {
            Nlu nlu = Nlu.load(lang, src);
            for (int g = 0; g < groups.length(); g++) {
                JSONArray list = ex.getJSONObject(lang).getJSONArray(groups.getString(g));
                for (int i = 0; i < list.length(); i++) {
                    String text = list.getJSONArray(i).getString(0);
                    String[] wants = list.getJSONArray(i).getString(1).split("\\+");
                    List<Command> got = new ArrayList<>();
                    for (Command c : nlu.parse(text)) if (c.intent != null) got.add(c);
                    boolean ok = got.size() == wants.length;
                    for (int k = 0; ok && k < wants.length; k++) {
                        String[] w = wants[k].split(":");
                        ok = w[0].equals(got.get(k).intent) && (w.length == 1 || w[1].equals(got.get(k).action()));
                    }
                    if (!ok) failures.append("\n[").append(lang).append("] ").append(text).append(" -> ").append(got);
                }
            }
        }
        assertEquals("examples.json phrases that do not parse as listed:" + failures, "", failures.toString());
    }
}
