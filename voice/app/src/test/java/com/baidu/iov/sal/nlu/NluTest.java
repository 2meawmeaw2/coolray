package com.baidu.iov.sal.nlu;

import static org.junit.Assert.assertEquals;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Runs voice/nlu/cases.json, the list the Python reference parser passes, against the Java port. */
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
}
