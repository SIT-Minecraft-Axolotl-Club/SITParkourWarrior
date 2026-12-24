package club.sitmc.sitParkourWarrior.map;

/**
 * Mirror axis for generated PKWS track pieces.
 *
 * <p>Mirroring reflects the content of a piece across the centre plane of the
 * level region along this axis — the same plane its points are mirrored on —
 * so the footprint, the neighbouring gaps and the 8-block connection to the
 * previous/next piece never change.</p>
 */
public enum MirrorAxis {
    /** Not mirrored. */
    NONE,
    /** Reflected along the X axis (used by NS levels). */
    X,
    /** Reflected along the Z axis (used by EW levels). */
    Z;

    public static MirrorAxis fromString(String value) {
        if (value == null) {
            return NONE;
        }
        try {
            return MirrorAxis.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return NONE;
        }
    }

    public String toConfigString() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
