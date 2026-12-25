package com.chemical.core.guide;

import java.util.regex.Pattern;

/**
 * Identity of one player's guide progress entry: pack, guide id and guide
 * version (ADR-001 D6, §8.2).
 *
 * <p>The pack id syntax mirrors {@code PackIdentity.PACK_ID_PATTERN}; it is
 * repeated here because the pure core must not depend on Minecraft-facing or
 * content-pack classes. Guide ids are trimmed by the guide parser but are not
 * restricted to a namespace syntax, so they are only required to be non-blank
 * and bounded. Operation ids are client-generated and are only used for
 * idempotent retries of the current write, so the accepted character set is
 * deliberately narrow.</p>
 */
public record GuideProgressKey(String packId, String guideId, int guideVersion)
{
    /** Maximum pack id length; matches {@code PackIdentity.MAX_PACK_ID_LENGTH}. */
    public static final int MAX_PACK_ID_LENGTH = 65;
    /** Maximum guide id length (protocol/store bound, not a content-pack rule). */
    public static final int MAX_GUIDE_ID_LENGTH = 128;
    /** Maximum operation id length. */
    public static final int MAX_OP_ID_LENGTH = 64;

    private static final Pattern PACK_ID = Pattern.compile("[a-z][a-z0-9_.-]{1,64}");
    private static final Pattern OP_ID = Pattern.compile("[A-Za-z0-9_.:-]{1,64}");

    public GuideProgressKey
    {
        if (!isValidPackId(packId))
            throw new IllegalArgumentException("pack id must match [a-z][a-z0-9_.-]{1,64}: " + packId);
        if (!isValidGuideId(guideId))
            throw new IllegalArgumentException("guide id must be non-blank and at most "
                    + MAX_GUIDE_ID_LENGTH + " characters");
        if (guideVersion < 1)
            throw new IllegalArgumentException("guide version must be >= 1: " + guideVersion);
    }

    public static boolean isValidPackId(String packId)
    {
        return packId != null && PACK_ID.matcher(packId).matches();
    }

    public static boolean isValidGuideId(String guideId)
    {
        return guideId != null && !guideId.isBlank() && guideId.length() <= MAX_GUIDE_ID_LENGTH;
    }

    public static boolean isValidOpId(String opId)
    {
        return opId != null && OP_ID.matcher(opId).matches();
    }
}
