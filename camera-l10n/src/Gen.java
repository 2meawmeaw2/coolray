// Generator for translated evsapp (360-degree camera) images.
//
//   java src/Gen.java <lang> [camera-l10n dir]        lang = en | fr | ar
//
// Inputs (pulled read-only from the car by fetch-inputs.sh):
//   orig/avm_ss11_a2/, orig/avm_ss11_a2_bk/   stock image directories
//   fonts/Inter-*.{ttf,otf}, fonts/NotoNaskhArabicUI-*.ttf
//   spec/layout.txt, spec/strings.<lang>.txt
// Output:
//   out/<lang>/avm_ss11_a2/, out/<lang>/avm_ss11_a2_bk/   COMPLETE directories (every stock file; only
//                                                          the text images differ)
//   out/<lang>/regions.txt      rectangles each changed file may differ in (checked by src/verify.py)
//   out/<lang>/render-log.tsv   measured and chosen sizes per text block
//   out/contact-<lang>.png      review sheet, stock image left, translated right
//
// Only pixels inside the measured glyph box (erased) and the new text's ink box change; everything else
// (icons, backgrounds, bars, canvas size, RGBA-8 format) is carried over. The build fails rather than
// clip text that does not fit.
import java.awt.*;
import java.awt.font.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.text.AttributedString;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;

public class Gen {
    static final String[] DIRS = {"avm_ss11_a2", "avm_ss11_a2_bk"};
    static final FontRenderContext FRC = new FontRenderContext(null, true, true);
    static final float MIN_SCALE = 0.62f, MIN_PX = 14f, TWO_LINE_PENALTY = 1.15f, TWO_LINE_MAX = 0.82f;

    static Path root;
    static String lang;
    static boolean rtl;
    static Font latR, latM, latB, araR, araB;

    record Entry(String key, String file, List<String> dirs, String fill, String align, char weight,
                 int maxLines, Rectangle search, Rectangle box, float minScale) {}

    record Placed(List<TextLayout> lines, float[] xs, float[] ys, Rectangle ink, float size) {}

    public static void main(String[] a) throws Exception {
        if (a.length < 1) { System.err.println("usage: java src/Gen.java <en|fr|ar> [dir]"); System.exit(2); }
        lang = a[0];
        rtl = lang.equals("ar");
        root = Paths.get(a.length > 1 ? a[1] : ".").toAbsolutePath().normalize();
        Path fonts = root.resolve("fonts");
        latR = font(fonts.resolve("Inter-Regular.ttf"));
        latM = font(fonts.resolve("Inter-Medium.otf"));
        latB = font(fonts.resolve("Inter-Bold.otf"));
        if (rtl) {
            araR = font(fonts.resolve("NotoNaskhArabicUI-Regular.ttf"));
            araB = font(fonts.resolve("NotoNaskhArabicUI-Bold.ttf"));
        }
        Map<String, String> strings = readStrings(root.resolve("spec/strings." + lang + ".txt"));
        List<Entry> entries = readLayout(root.resolve("spec/layout.txt"));

        Path out = root.resolve("out").resolve(lang);
        deleteTree(out);
        for (String d : DIRS) {                      // full copy first: deploy needs every file
            Path src = root.resolve("orig").resolve(d);
            if (!Files.isDirectory(src)) throw new IllegalStateException("missing " + src + " (run fetch-inputs.sh)");
            Files.createDirectories(out.resolve(d));
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(src)) {
                for (Path p : ds) Files.copy(p, out.resolve(d).resolve(p.getFileName()));
            }
        }

        // group entries per physical file, keep spec order
        LinkedHashMap<String, List<Entry>> perFile = new LinkedHashMap<>();
        for (Entry e : entries) for (String dir : e.dirs) perFile.computeIfAbsent(dir + "/" + e.file, k -> new ArrayList<>()).add(e);

        StringBuilder regions = new StringBuilder("# file x0 y0 x1 y1 (exclusive) - pixels allowed to differ from the stock image\n");
        StringBuilder log = new StringBuilder("file\tkey\tzh_glyph_box\tink_argb\tnominal_px\tchosen_px\tlines\ttext_ink_box\ttext\n");
        List<String[]> sheet = new ArrayList<>();
        int failures = 0;
        for (var fe : perFile.entrySet()) {
            String rel = fe.getKey();
            BufferedImage src = ImageIO.read(root.resolve("orig").resolve(rel).toFile());
            int w = src.getWidth(), h = src.getHeight();
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            int[] px = src.getRGB(0, 0, w, h, null, 0, w);
            img.setRGB(0, 0, w, h, px, 0, w);
            StringBuilder labels = new StringBuilder();
            for (Entry e : fe.getValue()) {
                String text = strings.get(e.key);
                if (text == null) throw new IllegalStateException("no string for key " + e.key + " in strings." + lang + ".txt");
                try {
                    String[] r = render(img, e, text);
                    regions.append(rel).append(' ').append(r[0]).append('\n').append(rel).append(' ').append(r[1]).append('\n');
                    log.append(rel).append('\t').append(e.key).append('\t').append(r[2]).append('\n');
                    labels.append(e.key).append(" ").append(r[3]).append("  ");
                } catch (RuntimeException ex) {
                    failures++;
                    System.err.println("FAIL " + rel + " [" + e.key + "]: " + ex.getMessage());
                }
            }
            ImageIO.write(img, "png", out.resolve(rel).toFile());
            sheet.add(new String[]{rel, labels.toString()});
        }
        Files.writeString(out.resolve("regions.txt"), regions.toString(), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("render-log.tsv"), log.toString(), StandardCharsets.UTF_8);
        contactSheet(sheet, root.resolve("out").resolve("contact-" + lang + ".png"));
        System.out.println(perFile.size() + " images rendered for '" + lang + "' -> " + out + (failures > 0 ? "  (" + failures + " FAILURES)" : ""));
        if (failures > 0) System.exit(1);
    }

    // ---------------------------------------------------------------- one text block
    static String[] render(BufferedImage img, Entry e, String text) {
        Rectangle s = e.search;
        int w = img.getWidth(), h = img.getHeight();
        if (s.x < 0 || s.y < 0 || s.x + s.width > w || s.y + s.height > h) throw new RuntimeException("search box outside canvas");
        boolean clear = e.fill.equals("clear");
        // 1. measure the Chinese glyphs: ink mask, box, colour
        int[] strength = new int[s.width * s.height];
        int maxStr = 0, minx = 1 << 30, miny = 1 << 30, maxx = -1, maxy = -1;
        for (int y = s.y; y < s.y + s.height; y++) {
            int ref = img.getRGB(s.x, y);
            for (int x = s.x; x < s.x + s.width; x++) {
                int p = img.getRGB(x, y);
                int st = clear ? (p >>> 24) : diff(p, ref);
                boolean ink = clear ? st > 16 : st > 24;
                if (!ink) st = 0;
                strength[(y - s.y) * s.width + (x - s.x)] = st;
                if (ink) { minx = Math.min(minx, x); maxx = Math.max(maxx, x); miny = Math.min(miny, y); maxy = Math.max(maxy, y); maxStr = Math.max(maxStr, st); }
            }
        }
        if (maxx < 0) throw new RuntimeException("no glyphs found in search box");
        Map<Integer, Integer> hist = new HashMap<>();
        for (int y = miny; y <= maxy; y++) for (int x = minx; x <= maxx; x++) {
            int st = strength[(y - s.y) * s.width + (x - s.x)];
            if (st >= maxStr * 0.85) hist.merge(img.getRGB(x, y), 1, Integer::sum);
        }
        int inkArgb = Collections.max(hist.entrySet(), Map.Entry.comparingByValue()).getKey();
        Rectangle glyphs = new Rectangle(minx, miny, maxx - minx + 1, maxy - miny + 1);
        Rectangle erase = glyphs.intersection(s);
        erase = new Rectangle(erase.x - 2, erase.y - 2, erase.width + 4, erase.height + 4).intersection(s);

        // 2. erase
        for (int y = erase.y; y < erase.y + erase.height; y++) {
            if (clear) {
                for (int x = erase.x; x < erase.x + erase.width; x++) img.setRGB(x, y, inkArgb & 0x00ffffff);
            } else {
                int lx = erase.x - 1, rx = erase.x + erase.width;
                int L = img.getRGB(lx >= 0 ? lx : rx, y), R = img.getRGB(rx < w ? rx : lx, y);
                for (int x = erase.x; x < erase.x + erase.width; x++) {
                    float t = (x - lx) / (float) (rx - lx);
                    img.setRGB(x, y, lerp(L, R, t));
                }
            }
        }

        // 3. choose size / line breaks
        float cjkH = glyphs.height;
        float nominal = (rtl ? 1.10f : 0.95f) * cjkH;
        float minPx = Math.max(MIN_PX, nominal * e.minScale);
        float cx = glyphs.x + glyphs.width / 2f, cy = glyphs.y + glyphs.height / 2f;
        List<List<String>> options = new ArrayList<>();
        if (text.contains("|")) options.add(Arrays.asList(text.split("\\|")));
        else {
            options.add(List.of(text));
            if (e.maxLines >= 2) { List<String> two = split2(text, e.weight, nominal); if (two != null) options.add(two); }
        }
        Placed best = null; float bestScore = -1;
        for (List<String> opt : options) {
            for (float sz = opt.size() > 1 ? nominal * TWO_LINE_MAX : nominal; sz >= minPx - 1e-3; sz -= 0.5f) {
                Placed p = place(opt, sz, e, cx, cy);
                if (p != null) {
                    float score = sz * (opt.size() == 1 ? TWO_LINE_PENALTY : 1f);
                    if (score > bestScore) { best = p; bestScore = score; }
                    break;
                }
            }
        }
        if (best == null) throw new RuntimeException("'" + text + "' does not fit " + e.box + " at >= " + minPx + "px");

        // 4. draw
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setClip(e.box.intersection(new Rectangle(0, 0, w, h)));    // belt and braces; place() already guarantees fit
        g.setColor(new Color(inkArgb, true));
        for (int i = 0; i < best.lines.size(); i++) best.lines.get(i).draw(g, best.xs[i], best.ys[i]);
        g.dispose();

        Rectangle ink = new Rectangle(best.ink.x - 1, best.ink.y - 1, best.ink.width + 2, best.ink.height + 2).intersection(new Rectangle(0, 0, w, h));
        String info = String.format(Locale.ROOT, "%s\t%08x\t%.1f\t%.1f\t%d\t%s\t%s", rect(glyphs), inkArgb, nominal, best.size,
                best.lines.size(), rect(best.ink), text);
        return new String[]{rectX(erase), rectX(ink), info, String.format(Locale.ROOT, "%.1fpx/%d", best.size, best.lines.size())};
    }

    // lay out lines at size sz; null if they do not fit the box
    static Placed place(List<String> lines, float sz, Entry e, float cx, float cy) {
        int n = lines.size();
        List<TextLayout> tl = new ArrayList<>();
        for (String l : lines) tl.add(layout(l, sz, e.weight));
        float pitch = sz * (rtl ? 1.45f : 1.24f);
        float centreOff = refCentre(sz, e.weight);   // baseline minus visual centre (positive: centre is above baseline)
        float[] xs = new float[n], ys = new float[n];
        Rectangle box = e.box;
        float maxAdv = 0;
        for (TextLayout t : tl) maxAdv = Math.max(maxAdv, t.getAdvance());
        for (int i = 0; i < n; i++) {
            float adv = tl.get(i).getAdvance();
            if (adv > box.width) return null;
            // 'left' blocks start at the stock x; in RTL the lines of a block share their right edge
            xs[i] = e.align.equals("left") ? box.x + (rtl ? maxAdv - adv : 0) : cx - adv / 2f;
            ys[i] = cy + centreOff + (i - (n - 1) / 2f) * pitch;
        }
        Rectangle ink = inkBounds(tl, xs, ys);
        // shift into the box if needed (never scale here)
        int dx = 0, dy = 0;
        if (ink.x < box.x) dx = box.x - ink.x; else if (ink.x + ink.width > box.x + box.width) dx = box.x + box.width - (ink.x + ink.width);
        if (ink.y < box.y) dy = box.y - ink.y; else if (ink.y + ink.height > box.y + box.height) dy = box.y + box.height - (ink.y + ink.height);
        if (dx != 0 || dy != 0) {
            for (int i = 0; i < n; i++) { xs[i] += dx; ys[i] += dy; }
            ink = inkBounds(tl, xs, ys);
        }
        if (!box.contains(ink)) return null;
        return new Placed(tl, xs, ys, ink, sz);
    }

    static Rectangle inkBounds(List<TextLayout> tl, float[] xs, float[] ys) {
        Rectangle r = null;
        for (int i = 0; i < tl.size(); i++) {
            Rectangle b = tl.get(i).getPixelBounds(FRC, xs[i], ys[i]);
            r = r == null ? b : r.union(b);
        }
        return r;
    }

    // vertical optical centre above the baseline: Latin = half the cap height; Arabic = middle of lam-top..yeh-bottom
    static float refCentre(float sz, char weight) {
        TextLayout ref = layout(rtl ? "لي" : "H", sz, weight);
        Rectangle2D b = ref.getOutline(null).getBounds2D();
        return (float) -(b.getMinY() + b.getMaxY()) / 2f;
    }

    static TextLayout layout(String s, float sz, char weight) {
        // Java's bidi leaves '°' (class ET) at the RTL level, which would print "°360"; embed number+degree as LTR
        if (rtl) s = s.replaceAll("(\\d+\u00B0)", "\u202A$1\u202C");
        AttributedString as = new AttributedString(s);
        Font lat = (weight == 'B' ? latB : weight == 'M' ? latM : latR).deriveFont(sz * (rtl ? 0.86f : 1f));
        Font ara = rtl ? (weight == 'R' ? araR : araB).deriveFont(sz) : null;
        int i = 0;
        while (i < s.length()) {
            boolean a = rtl && useArabicFont(s.charAt(i));
            int j = i + 1;
            while (j < s.length() && (rtl && useArabicFont(s.charAt(j))) == a) j++;
            as.addAttribute(TextAttribute.FONT, a ? ara : lat, i, j);
            i = j;
        }
        if (rtl) as.addAttribute(TextAttribute.RUN_DIRECTION, TextAttribute.RUN_DIRECTION_RTL);
        return new TextLayout(as.getIterator(), FRC);
    }

    // Arabic letters, Arabic punctuation and spaces between them use Naskh; digits, Latin, '°', '/' use Inter
    static boolean useArabicFont(char c) {
        Character.UnicodeBlock b = Character.UnicodeBlock.of(c);
        return b == Character.UnicodeBlock.ARABIC || b == Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_A
                || b == Character.UnicodeBlock.ARABIC_PRESENTATION_FORMS_B || c == ' ' || c == '‏';
    }

    // balanced 2-line split at a space
    static List<String> split2(String t, char weight, float sz) {
        List<String> best = null; float bw = Float.MAX_VALUE;
        for (int i = t.indexOf(' '); i > 0; i = t.indexOf(' ', i + 1)) {
            String a = t.substring(0, i), b = t.substring(i + 1);
            float m = Math.max(layout(a, sz, weight).getAdvance(), layout(b, sz, weight).getAdvance());
            if (m < bw) { bw = m; best = List.of(a, b); }
        }
        return best;
    }

    // ---------------------------------------------------------------- review sheet
    static void contactSheet(List<String[]> items, Path outFile) throws IOException {
        final int COL = 700, PAD = 12, LABEL = 18;
        List<BufferedImage[]> pairs = new ArrayList<>();
        List<String> names = new ArrayList<>();
        Map<String, List<Rectangle>> regs = new HashMap<>();
        for (String line : Files.readAllLines(outFile.getParent().resolve(lang).resolve("regions.txt"), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] f = line.split(" ");
            int x0 = Integer.parseInt(f[1]), y0 = Integer.parseInt(f[2]), x1 = Integer.parseInt(f[3]), y1 = Integer.parseInt(f[4]);
            regs.computeIfAbsent(f[0], k -> new ArrayList<>()).add(new Rectangle(x0, y0, x1 - x0, y1 - y0));
        }
        int total = PAD;
        for (String[] it : items) {
            BufferedImage o = ImageIO.read(root.resolve("orig").resolve(it[0]).toFile());
            BufferedImage n = ImageIO.read(root.resolve("out").resolve(lang).resolve(it[0]).toFile());
            Rectangle crop = new Rectangle(0, 0, o.getWidth(), o.getHeight());
            if (o.getWidth() > COL && regs.containsKey(it[0])) {           // large canvases: show the changed area
                Rectangle u = null;
                for (Rectangle r : regs.get(it[0])) u = u == null ? r : u.union(r);
                crop = new Rectangle(u.x - 24, u.y - 16, u.width + 48, u.height + 32).intersection(crop);
            }
            boolean night = it[0].startsWith("avm_ss11_a2_bk");
            BufferedImage[] p = {tile(o, crop, COL, night), tile(n, crop, COL, night)};
            pairs.add(p);
            names.add(it[0] + (crop.width != o.getWidth() ? "  (crop " + rect(crop) + ")" : "") + "   " + it[1]);
            total += LABEL + p[0].getHeight() + PAD;
        }
        BufferedImage sheet = new BufferedImage(2 * COL + 3 * PAD, total, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setColor(new Color(0x404040)); g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(latR.deriveFont(13f));
        int y = PAD;
        for (int i = 0; i < pairs.size(); i++) {
            g.setColor(Color.YELLOW); g.drawString(names.get(i), PAD, y + 13); y += LABEL;
            g.drawImage(pairs.get(i)[0], PAD, y, null);
            g.drawImage(pairs.get(i)[1], 2 * PAD + COL, y, null);
            y += pairs.get(i)[0].getHeight() + PAD;
        }
        g.dispose();
        ImageIO.write(sheet, "png", outFile.toFile());
    }

    // the image over the colour it is drawn on in that theme, scaled to fit the column
    static BufferedImage tile(BufferedImage im, Rectangle c, int col, boolean night) {
        double sc = Math.min(1.0, (double) col / c.width);
        int w = (int) Math.round(c.width * sc), h = (int) Math.round(c.height * sc);
        BufferedImage t = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = t.createGraphics();
        g.setColor(new Color(night ? 0x20272E : 0xD3DBE5)); g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(im, 0, 0, w, h, c.x, c.y, c.x + c.width, c.y + c.height, null);
        g.dispose();
        return t;
    }

    // ---------------------------------------------------------------- helpers
    static Font font(Path p) throws Exception {
        if (!Files.exists(p)) throw new IllegalStateException("missing font " + p + " (run fetch-inputs.sh)");
        return Font.createFont(Font.TRUETYPE_FONT, p.toFile());
    }

    static int diff(int p, int q) {
        int d = 0;
        for (int s = 0; s < 32; s += 8) d = Math.max(d, Math.abs(((p >>> s) & 255) - ((q >>> s) & 255)));
        return d;
    }

    static int lerp(int a, int b, float t) {
        int r = 0;
        for (int s = 0; s < 32; s += 8) {
            int ca = (a >>> s) & 255, cb = (b >>> s) & 255;
            r |= (Math.round(ca + (cb - ca) * t) & 255) << s;
        }
        return r;
    }

    static String rect(Rectangle r) { return r.x + "," + r.y + "," + (r.x + r.width) + "," + (r.y + r.height); }
    static String rectX(Rectangle r) { return r.x + " " + r.y + " " + (r.x + r.width) + " " + (r.y + r.height); }

    static Rectangle parseRect(String s) {
        String[] f = s.trim().split(",");
        int x0 = Integer.parseInt(f[0]), y0 = Integer.parseInt(f[1]), x1 = Integer.parseInt(f[2]), y1 = Integer.parseInt(f[3]);
        return new Rectangle(x0, y0, x1 - x0, y1 - y0);
    }

    static Map<String, String> readStrings(Path p) throws IOException {
        Map<String, String> m = new HashMap<>();
        for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            if (l.startsWith("﻿")) l = l.substring(1);
            if (l.isBlank() || l.startsWith("#")) continue;
            int t = l.indexOf('\t');
            m.put(l.substring(0, t).trim(), l.substring(t + 1).trim());
        }
        return m;
    }

    static List<Entry> readLayout(Path p) throws IOException {
        List<Entry> r = new ArrayList<>();
        for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] f = l.split("\\|");
            List<String> dirs = new ArrayList<>();
            for (String d : f[2].split(",")) dirs.add(d.trim().equals("day") ? DIRS[0] : DIRS[1]);
            r.add(new Entry(f[0].trim(), f[1].trim(), dirs, f[3].trim(), f[4].trim(), f[5].trim().charAt(0),
                    Integer.parseInt(f[6].trim()), parseRect(f[7]), parseRect(f[8]),
                    f.length > 9 ? Float.parseFloat(f[9].trim()) : MIN_SCALE));
        }
        return r;
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var st = Files.walk(p)) {
            for (Path q : st.sorted(Comparator.reverseOrder()).toList()) Files.delete(q);
        }
    }
}
