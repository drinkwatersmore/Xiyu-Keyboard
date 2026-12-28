import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

/**
 * Bakes the light that waves throw on the bottom of shallow water, the moving ground of Tidal Glass.
 *
 * <p>A height field made of whole waves per tile bends a dense grid of light rays; where they land
 * close together the bottom is bright. The result repeats without a seam in both directions and is
 * stored as the alpha of a white picture.
 *
 * <p>Usage: {@code java tool/BakeTide.java [output.png]}, from the repository root. The same source
 * always gives the same picture.
 */
public class BakeTide {
    /** Width and height of the tile, in pixels. */
    private static final int SIZE = 384;

    /** Light rays per pixel, in each direction. */
    private static final int RAYS = 10;

    private static final int WAVES = 16;

    /** Bakes the tile and writes it. */
    public static void main(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "app/src/main/res/drawable-nodpi/tide_light.png");
        double[] light = soften(cast(), 1.1);
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < light.length; i++) {
            image.setRGB(i % SIZE, i / SIZE, (int) Math.round(255 * tone(light[i])) << 24 | 0xFFFFFF);
        }
        out.getAbsoluteFile().getParentFile().mkdirs();
        ImageIO.write(image, "png", out);
        System.out.println(out + " " + out.length() + " bytes");
    }

    /** Sends the rays through the waves. Returns: the light on each pixel, 1 on average. */
    private static double[] cast() {
        Random random = new Random(20261227);
        double[] kx = new double[WAVES], ky = new double[WAVES], size = new double[WAVES], phase = new double[WAVES];
        for (int n = 0; n < WAVES; n++) {
            double length;
            do {
                kx[n] = random.nextInt(11) - 5;
                ky[n] = random.nextInt(11) - 5;
                length = Math.hypot(kx[n], ky[n]);
            } while (length < 1.4 || length > 5.4);
            // Slopes of long and short waves weigh about the same, so no single direction stands out.
            size[n] = (0.7 + 0.6 * random.nextDouble()) / Math.pow(length, 1.75);
            phase[n] = 2 * Math.PI * random.nextDouble();
        }
        double[] light = new double[SIZE * SIZE];
        int count = SIZE * RAYS;
        double each = 1.0 / (RAYS * RAYS);
        for (int j = 0; j < count; j++) {
            double v = (j + 0.5) / count;
            for (int i = 0; i < count; i++) {
                double u = (i + 0.5) / count;
                double dx = 0, dy = 0;
                for (int n = 0; n < WAVES; n++) {
                    double slope = size[n] * Math.cos(2 * Math.PI * (kx[n] * u + ky[n] * v) + phase[n]);
                    dx += kx[n] * slope;
                    dy += ky[n] * slope;
                }
                land(light, (u + 0.0205 * dx) * SIZE - 0.5, (v + 0.0205 * dy) * SIZE - 0.5, each);
            }
        }
        return light;
    }

    /** Shares one ray between the four pixels around the place it lands on. */
    private static void land(double[] light, double x, double y, double amount) {
        int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
        double fx = x - x0, fy = y - y0;
        light[at(x0, y0)] += amount * (1 - fx) * (1 - fy);
        light[at(x0 + 1, y0)] += amount * fx * (1 - fy);
        light[at(x0, y0 + 1)] += amount * (1 - fx) * fy;
        light[at(x0 + 1, y0 + 1)] += amount * fx * fy;
    }

    private static int at(int x, int y) {
        return Math.floorMod(y, SIZE) * SIZE + Math.floorMod(x, SIZE);
    }

    /** Blurs the light a little, across the tile's edges. */
    private static double[] soften(double[] light, double sigma) {
        int reach = (int) Math.ceil(3 * sigma);
        double[] weight = new double[2 * reach + 1];
        double sum = 0;
        for (int i = -reach; i <= reach; i++) sum += weight[i + reach] = Math.exp(-i * i / (2 * sigma * sigma));
        double[] across = new double[light.length], done = new double[light.length];
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) for (int i = -reach; i <= reach; i++) across[at(x, y)] += light[at(x + i, y)] * weight[i + reach] / sum;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) for (int i = -reach; i <= reach; i++) done[at(x, y)] += across[at(x, y + i)] * weight[i + reach] / sum;
        return done;
    }

    /** Turns light into opacity. Two of these pictures are multiplied while they move, so each is kept bright. */
    private static double tone(double light) {
        double v = Math.max(0, light - 0.25) / 3.6;
        return Math.min(1, Math.pow(v, 0.62));
    }
}