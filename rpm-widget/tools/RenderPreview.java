import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Generates the card picker artwork at build time; no opaque binary source asset. */
public class RenderPreview {
    public static void main(String[] args) throws Exception {
        for (boolean night : new boolean[] {false, true}) {
            BufferedImage image = new BufferedImage(432, 144, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(night ? 0x15191f : 0xf3f5f7));
            g.fillRoundRect(0, 0, 432, 144, 8, 8);
            g.setColor(new Color(night ? 0x929599 : 0x687582));
            g.setFont(new Font("SansSerif", Font.PLAIN, 22));
            g.drawString("Engine speed", 40, 37);
            g.setFont(new Font("SansSerif", Font.PLAIN, 20));
            g.drawString("RPM", 348, 90);
            g.setColor(new Color(night ? 0xe8e8e8 : 0x19232d));
            g.setFont(new Font("SansSerif", Font.PLAIN, 48));
            g.drawString("710", 40, 96);
            g.setColor(new Color(night ? 0x303944 : 0xd9e0e7));
            g.fillRoundRect(40, 114, 352, 4, 4, 4);
            g.setColor(new Color(0x0088ff));
            g.fillRoundRect(40, 114, 32, 4, 4, 4);
            g.dispose();
            File dir = new File(args[0], night ? "drawable-night-nodpi" : "drawable-nodpi");
            dir.mkdirs();
            ImageIO.write(image, "png", new File(dir, "card_preview.png"));
        }
    }
}
