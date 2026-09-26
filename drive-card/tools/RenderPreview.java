// Renders the card's previewImage, day and night:
//   res/drawable-nodpi/card_preview.png
//   res/drawable-night-nodpi/card_preview.png
//
// The Flyme edit panel shows only this image (432 x 144, fitXY, no label), so it
// is drawn on the launcher's own card colour with 4 px corners, like the stock
// tiles (docs/LAUNCHER-WIDGETS.md section 8). Colours come from res/values*/
// colors.xml; geometry mirrors res/layout/card.xml (LTR). Java has no medium
// weight, so the regular face stands in for sans-serif-medium.
//
// Laptop-only; build.sh does not run it. After changing the layout or colours,
// from drive-card/ (JDK 11+):
//
//   java tools/RenderPreview.java

import java.awt.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import javax.imageio.ImageIO;

public class RenderPreview {
    static final int W = 432, H = 144, PAD = 40, COL1_MIN = 88, GAP = 32;
    static final int TITLE = 22, GEAR = 44, MODE = 36, VALUE_BOX = 52, VALUE_TOP = 8, DIVIDER = 48;

    public static void main(String[] args) throws Exception {
        for (String[] t : new String[][] {{"values", "drawable-nodpi"}, {"values-night", "drawable-night-nodpi"}}) {
            Map<String, Color> c = colors("values");
            c.putAll(colors(t[0]));
            Path out = Paths.get("res", t[1]);
            Files.createDirectories(out);
            ImageIO.write(render(c), "png", out.resolve("card_preview.png").toFile());
            System.out.println("wrote " + out.resolve("card_preview.png"));
        }
    }

    static Map<String, Color> colors(String dir) throws Exception {
        Map<String, Color> c = new HashMap<>();
        Matcher m = Pattern.compile("<color name=\"([^\"]+)\">#([0-9A-Fa-f]{8})</color>")
                .matcher(Files.readString(Paths.get("res", dir, "colors.xml")));
        while (m.find()) c.put(m.group(1), new Color((int) Long.parseLong(m.group(2), 16), true));
        return c;
    }

    static BufferedImage render(Map<String, Color> c) {
        BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setColor(c.get("card_bg"));
        g.fill(new RoundRectangle2D.Float(0, 0, W, H, 8, 8));

        // Sample values, not a reading from the car.
        String gearTitle = "Gear", gear = "P", modeTitle = "Drive mode", mode = "Comfort";

        float titleH = height(g, TITLE);
        float top = (H - (titleH + VALUE_TOP + VALUE_BOX)) / 2f;
        float col1 = Math.max(COL1_MIN, Math.max(width(g, gearTitle, TITLE), width(g, gear, GEAR)));

        text(g, gearTitle, TITLE, PAD, top, c.get("card_text_secondary"));
        value(g, gear, GEAR, PAD, top + titleH + VALUE_TOP, c.get("card_text_primary"));

        float dx = PAD + col1 + GAP;
        g.setColor(c.get("card_divider"));
        g.fillRect(Math.round(dx), (H - DIVIDER) / 2, 1, DIVIDER);

        float x2 = dx + 1 + GAP;
        text(g, modeTitle, TITLE, x2, top, c.get("card_text_secondary"));
        value(g, mode, MODE, x2, top + titleH + VALUE_TOP, c.get("card_text_primary"));
        g.dispose();
        return img;
    }

    static Font font(float px) { return new Font(Font.SANS_SERIF, Font.PLAIN, 1).deriveFont(px); }

    static float height(Graphics2D g, float px) {
        FontMetrics fm = g.getFontMetrics(font(px));
        return fm.getAscent() + fm.getDescent();
    }

    static float width(Graphics2D g, String s, float px) { return g.getFontMetrics(font(px)).stringWidth(s); }

    /** Text whose box top is at `top` (includeFontPadding=false). */
    static void text(Graphics2D g, String s, float px, float x, float top, Color col) {
        g.setFont(font(px));
        g.setColor(col);
        g.drawString(s, x, top + g.getFontMetrics().getAscent());
    }

    /** Text centred vertically in the 52 px value box (gravity center_vertical). */
    static void value(Graphics2D g, String s, float px, float x, float boxTop, Color col) {
        text(g, s, px, x, boxTop + (VALUE_BOX - height(g, px)) / 2f, col);
    }
}
