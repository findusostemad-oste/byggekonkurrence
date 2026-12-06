package dk.byg;

/** Et firkantet plot i void-verdenen. minX/minZ er det nederste hjørne. */
public record Plot(int index, int minX, int minZ, int size) {

    public double centerX() {
        return minX + size / 2.0;
    }

    public double centerZ() {
        return minZ + size / 2.0;
    }

    public int maxX() {
        return minX + size - 1;
    }

    public int maxZ() {
        return minZ + size - 1;
    }
}
