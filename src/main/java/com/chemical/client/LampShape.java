package com.chemical.client;

/**
 * V11-02: shape redundancy for the three-colour status lamp.
 *
 * <p>Colour alone is not enough to read the lamp, so each lit
 * {@link DeviceLamp} state also has its own silhouette drawn inside the same
 * 3x3 top lamp: a solid square for {@link DeviceLamp#RUN}, a triangle for
 * {@link DeviceLamp#ALARM} and a diagonal cross for {@link DeviceLamp#FAULT}.
 * The enum stays free of Minecraft types so JUnit can pin the set and the
 * state mapping.</p>
 */
public enum LampShape
{
    /** Solid 3x3 block (RUN). */
    SQUARE,
    /** Triangle inside the 3x3 grid (ALARM). */
    TRIANGLE,
    /** Diagonal "X" inside the 3x3 grid (FAULT). */
    CROSS;

    /** Shape of {@code lamp}, or {@code null} for a null/off state. */
    public static LampShape of(DeviceLamp lamp)
    {
        return lamp == null ? null : lamp.shape();
    }
}
