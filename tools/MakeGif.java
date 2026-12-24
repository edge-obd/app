import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.File;
import java.util.*;
import javax.imageio.*;
import javax.imageio.metadata.*;
import javax.imageio.stream.*;

/**
 * Joins the frames of DemoFramesTest into one animated GIF: java tools/MakeGif.java FOLDER OUT.gif
 * One palette for the whole film (median cut), so colours do not flicker. Only what changed is stored in each frame.
 */
public class MakeGif {
    public static void main(String[] a) throws Exception {
        File[] files = new File(a[0]).listFiles((d, n) -> n.endsWith(".png"));
        Arrays.sort(files);
        List<int[]> frames = new ArrayList<>();
        int w = 0, h = 0;
        int[] count = new int[1 << 15];
        long[][] sum = new long[3][1 << 15]; // The true colours behind each coarse one, so that dark grey does not turn green.
        for (File f : files) {
            BufferedImage i = ImageIO.read(f);
            w = i.getWidth(); h = i.getHeight();
            int[] p = i.getRGB(0, 0, w, h, null, 0, w);
            for (int c : p) { int k = key(c); count[k]++; sum[0][k] += c >> 16 & 255; sum[1][k] += c >> 8 & 255; sum[2][k] += c & 255; }
            frames.add(p);
        }
        int[] palette = cut(count, sum, 255); // The last one means "as before".
        byte[] nearest = new byte[1 << 15];
        for (int k = 0; k < nearest.length; k++) {
            int best = 0; long far = Long.MAX_VALUE;
            int r = mean(sum[0], count, k, k >> 10), g = mean(sum[1], count, k, k >> 5), b = mean(sum[2], count, k, k);
            for (int n = 0; n < palette.length; n++) {
                int dr = r - (palette[n] >> 16 & 255), dg = g - (palette[n] >> 8 & 255), db = b - (palette[n] & 255);
                long d = 3L * dr * dr + 6L * dg * dg + (long) db * db;
                if (d < far) { far = d; best = n; }
            }
            nearest[k] = (byte) best;
        }
        int[] all = Arrays.copyOf(palette, 256);
        IndexColorModel colours = new IndexColorModel(8, 256, all, 0, false, 255, java.awt.image.DataBuffer.TYPE_BYTE);
        ImageWriter out = ImageIO.getImageWritersByFormatName("gif").next();
        new File(a[1]).delete();
        try (ImageOutputStream s = ImageIO.createImageOutputStream(new File(a[1]))) {
            out.setOutput(s);
            // The colours of the whole film. Without this the writer puts a stock table there and every colour comes out wrong.
            IIOMetadata film = out.getDefaultStreamMetadata(null);
            String filmFormat = film.getNativeMetadataFormatName();
            IIOMetadataNode top = (IIOMetadataNode) film.getAsTree(filmFormat);
            IIOMetadataNode size = node(top, "LogicalScreenDescriptor");
            size.setAttribute("logicalScreenWidth", "" + w); size.setAttribute("logicalScreenHeight", "" + h);
            size.setAttribute("colorResolution", "8"); size.setAttribute("pixelAspectRatio", "0");
            IIOMetadataNode table = node(top, "GlobalColorTable");
            while (table.getLength() > 0) table.removeChild(table.item(0));
            table.setAttribute("sizeOfGlobalColorTable", "256"); table.setAttribute("backgroundColorIndex", "0"); table.setAttribute("sortFlag", "FALSE");
            for (int n = 0; n < 256; n++) {
                IIOMetadataNode one = new IIOMetadataNode("ColorTableEntry");
                one.setAttribute("index", "" + n);
                one.setAttribute("red", "" + (all[n] >> 16 & 255)); one.setAttribute("green", "" + (all[n] >> 8 & 255)); one.setAttribute("blue", "" + (all[n] & 255));
                table.appendChild(one);
            }
            film.setFromTree(filmFormat, top);
            out.prepareWriteSequence(film);
            byte[] before = null;
            for (int n = 0; n < frames.size(); n++) {
                byte[] now = new byte[w * h];
                int[] p = frames.get(n);
                for (int i = 0; i < p.length; i++) now[i] = nearest[key(p[i])];
                int x0 = 0, y0 = 0, x1 = w - 1, y1 = h - 1;
                if (before != null) {
                    x0 = w; y0 = h; x1 = -1; y1 = -1;
                    for (int i = 0; i < now.length; i++) if (now[i] != before[i]) { int x = i % w, y = i / w; x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y); }
                    if (x1 < 0) { x0 = y0 = x1 = y1 = 0; }
                }
                BufferedImage part = new BufferedImage(x1 - x0 + 1, y1 - y0 + 1, BufferedImage.TYPE_BYTE_INDEXED, colours);
                byte[] to = ((java.awt.image.DataBufferByte) part.getRaster().getDataBuffer()).getData();
                for (int y = y0, i = 0; y <= y1; y++) for (int x = x0; x <= x1; x++, i++) { byte c = now[y * w + x]; to[i] = before != null && before[y * w + x] == c ? (byte) 255 : c; }
                before = now;
                int next = n + 1 < files.length ? at(files[n + 1]) - at(files[n]) : 1500;
                ImageTypeSpecifier kind = new ImageTypeSpecifier(part); // Not createFromRenderedImage: that one swaps in a stock palette.
                IIOMetadata meta = out.getDefaultImageMetadata(kind, null);
                String format = meta.getNativeMetadataFormatName();
                IIOMetadataNode root = (IIOMetadataNode) meta.getAsTree(format);
                IIOMetadataNode place = node(root, "ImageDescriptor");
                place.setAttribute("imageLeftPosition", "" + x0); place.setAttribute("imageTopPosition", "" + y0);
                IIOMetadataNode time = node(root, "GraphicControlExtension");
                time.setAttribute("disposalMethod", "doNotDispose"); time.setAttribute("userInputFlag", "FALSE");
                time.setAttribute("transparentColorFlag", "TRUE"); time.setAttribute("transparentColorIndex", "255");
                time.setAttribute("delayTime", "" + Math.max(2, Math.round(next / 10f)));
                if (n == 0) {
                    IIOMetadataNode app = new IIOMetadataNode("ApplicationExtension");
                    app.setAttribute("applicationID", "NETSCAPE"); app.setAttribute("authenticationCode", "2.0"); app.setUserObject(new byte[]{1, 0, 0});
                    node(root, "ApplicationExtensions").appendChild(app);
                }
                meta.setFromTree(format, root);
                out.writeToSequence(new IIOImage(part, null, meta), null);
            }
            out.endWriteSequence();
        }
        System.out.println(a[1] + ": " + frames.size() + " frames, " + w + " x " + h + ", " + new File(a[1]).length() / 1024 + " kB");
    }

    static int at(File f) { return Integer.parseInt(f.getName().replace(".png", "")); }
    static int key(int c) { return (c >> 19 & 31) << 10 | (c >> 11 & 31) << 5 | c >> 3 & 31; }
    static int mean(long[] sum, int[] count, int k, int v) { return count[k] == 0 ? five(v) : (int) Math.round((double) sum[k] / count[k]); }
    static int five(int v) { v &= 31; return v << 3 | v >> 2; }

    static IIOMetadataNode node(IIOMetadataNode root, String name) {
        for (int i = 0; i < root.getLength(); i++) if (root.item(i).getNodeName().equals(name)) return (IIOMetadataNode) root.item(i);
        IIOMetadataNode made = new IIOMetadataNode(name); root.appendChild(made); return made;
    }

    /** Median cut. Rare colours count more than their share, so that a thin red needle keeps its red. */
    static int[] cut(int[] count, long[][] real, int most) {
        List<List<Integer>> boxes = new ArrayList<>();
        List<Integer> all = new ArrayList<>();
        for (int k = 0; k < count.length; k++) if (count[k] > 0) all.add(k);
        boxes.add(all);
        while (boxes.size() < most) {
            List<Integer> wide = null; int along = 0; double worst = 0;
            for (List<Integer> box : boxes) {
                if (box.size() < 2) continue;
                double weight = 0; for (int k : box) weight += Math.sqrt(count[k]);
                for (int s = 10; s >= 0; s -= 5) {
                    int lo = 31, hi = 0; for (int k : box) { int v = k >> s & 31; lo = Math.min(lo, v); hi = Math.max(hi, v); }
                    double score = (hi - lo) * Math.sqrt(weight);
                    if (score > worst) { worst = score; wide = box; along = s; }
                }
            }
            if (wide == null) break;
            final int s = along;
            wide.sort(Comparator.comparingInt(k -> k >> s & 31));
            double half = 0, sum = 0; for (int k : wide) half += Math.sqrt(count[k]) / 2;
            int at = 0; while (at < wide.size() - 1 && sum < half) sum += Math.sqrt(count[wide.get(at++)]);
            boxes.remove(wide);
            boxes.add(new ArrayList<>(wide.subList(0, at))); boxes.add(new ArrayList<>(wide.subList(at, wide.size())));
        }
        int[] palette = new int[boxes.size()];
        for (int n = 0; n < palette.length; n++) {
            double r = 0, g = 0, b = 0, sum = 0;
            for (int k : boxes.get(n)) { double c = Math.sqrt(count[k]); r += c * real[0][k] / count[k]; g += c * real[1][k] / count[k]; b += c * real[2][k] / count[k]; sum += c; }
            palette[n] = 0xFF000000 | (int) Math.round(r / sum) << 16 | (int) Math.round(g / sum) << 8 | (int) Math.round(b / sum);
        }
        return palette;
    }
}
