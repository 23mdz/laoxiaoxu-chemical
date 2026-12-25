package com.chemical.content;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiVersion;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stable identity of one content pack: a {@code pack_id} plus an independent
 * semantic version and the source it was found from (ADR-001 D5).
 *
 * <p>Schema 4 manifests may declare {@code pack_id} and {@code version}
 * explicitly; the two fields must be declared together. Older manifests
 * (schema 1-4 without the fields) keep loading and receive a deterministic
 * derived identity plus version {@code 0.0.0} with
 * {@link #legacyIdentity()} set to {@code true}. Derivation never rewrites the
 * manifest file.</p>
 *
 * <p>The pack id is <em>not</em> a {@code NamespacedId}: it grants no
 * substance/block namespace ownership, must not contain a colon and follows
 * {@value #PACK_ID_PATTERN}. The reserved values are {@code chemical_official}
 * (only the base official pack may use it), {@code config_root} (only
 * {@code config/chemical/content_pack.json}) and the {@code mod_}/{@code dir_}
 * prefixes (reserved for derived identities).</p>
 */
public record PackIdentity(String packId,
                           ApiVersion.SemVer version,
                           boolean legacyIdentity,
                           Source source)
{
    /** Legal pack ids: one lowercase letter followed by 1-64 legal characters. */
    public static final String PACK_ID_PATTERN = "[a-z][a-z0-9_.-]{1,64}";
    /** Maximum pack id length (2-65 characters). */
    public static final int MAX_PACK_ID_LENGTH = 65;
    /** Reserved id of the base official content. */
    public static final String BASE_OFFICIAL_ID = "chemical_official";
    /** Reserved id of {@code config/chemical/content_pack.json}. */
    public static final String CONFIG_ROOT_ID = "config_root";
    /** Prefix reserved for identities derived from a mod id. */
    public static final String MOD_PREFIX = "mod_";
    /** Prefix reserved for identities derived from a directory name. */
    public static final String DIR_PREFIX = "dir_";
    /** The Forge mod id of the base mod (its manifest derives {@code chemical_official}). */
    public static final String BASE_MOD_ID = "chemical";
    /** Version used when a legacy manifest declares no identity. */
    public static final ApiVersion.SemVer LEGACY_VERSION = new ApiVersion.SemVer(0, 0, 0);
    /** Number of hex characters of the SHA-256 suffix used for sanitized names. */
    public static final int HASH_PREFIX_LENGTH = 8;

    private static final Pattern PACK_ID = Pattern.compile(PACK_ID_PATTERN);

    /**
     * Where a pack was found. {@link #priority()} is the ADR-001 D5 source
     * priority: a higher value wins when the same {@code pack_id} has several
     * candidates.
     */
    public enum Source
    {
        /** Base JAR official manifest / official data. */
        BASE_OFFICIAL(0),
        /** Another mod's JAR resources. */
        MOD_JAR(1),
        /** {@code config/chemical/contentpacks/<name>} or the hot-reload content dir. */
        CONFIG_PACK(2),
        /** {@code config/chemical/content_pack.json}. */
        CONFIG_ROOT(3);

        private final int priority;

        Source(int priority)
        {
            this.priority = priority;
        }

        /** Source priority; a higher number wins for the same pack id. */
        public int priority()
        {
            return priority;
        }
    }

    public PackIdentity
    {
        if (source == null)
            throw new IllegalArgumentException("pack identity source must not be null");
        if (packId == null || packId.isEmpty())
            throw new IllegalArgumentException("pack_id must not be blank");
        if (!PACK_ID.matcher(packId).matches())
            throw new IllegalArgumentException("pack_id: must match " + PACK_ID_PATTERN
                    + " (lowercase, 2-65 characters), got '" + packId + "'");
        if (version == null) version = LEGACY_VERSION;
        if (!legacyIdentity && (packId.startsWith(MOD_PREFIX) || packId.startsWith(DIR_PREFIX)))
            throw new IllegalArgumentException("pack_id: '" + MOD_PREFIX + "*' and '" + DIR_PREFIX
                    + "*' are reserved for derived identities");
        if (BASE_OFFICIAL_ID.equals(packId) && source != Source.BASE_OFFICIAL)
            throw new IllegalArgumentException("pack_id: '" + BASE_OFFICIAL_ID
                    + "' is reserved for the base official pack");
        if (CONFIG_ROOT_ID.equals(packId) && source != Source.CONFIG_ROOT)
            throw new IllegalArgumentException("pack_id: '" + CONFIG_ROOT_ID
                    + "' is reserved for config/chemical/content_pack.json");
    }

    /**
     * Validates the syntax of explicit {@code pack_id}/{@code version} fields.
     * Source-specific reserved-value checks happen when the identity is
     * resolved against its {@link Source}.
     *
     * @throws IllegalArgumentException with a {@code pack_id} or {@code version}
     *         field prefix
     */
    public static void validateDeclaredFields(String packId, String versionText)
    {
        if (packId == null || packId.isEmpty())
            throw new IllegalArgumentException("pack_id must not be blank");
        if (!PACK_ID.matcher(packId).matches())
            throw new IllegalArgumentException("pack_id: must match " + PACK_ID_PATTERN
                    + " (lowercase, 2-65 characters), got '" + packId + "'");
        if (packId.startsWith(MOD_PREFIX) || packId.startsWith(DIR_PREFIX))
            throw new IllegalArgumentException("pack_id: '" + MOD_PREFIX + "*' and '" + DIR_PREFIX
                    + "*' are reserved for derived identities");
        parseVersion(versionText);
    }

    /**
     * Parses a strict {@code MAJOR.MINOR.PATCH} version with the same syntax as
     * {@link ApiVersion.SemVer#parse(String)}.
     *
     * @throws IllegalArgumentException with a {@code version} field prefix
     */
    public static ApiVersion.SemVer parseVersion(String text)
    {
        if (text == null)
            throw new IllegalArgumentException("version must be a string, not null");
        try
        {
            return ApiVersion.SemVer.parse(text);
        }
        catch (ApiContractException e)
        {
            throw new IllegalArgumentException("version: must be MAJOR.MINOR.PATCH "
                    + "with non-negative integers, got '" + text + "'");
        }
    }

    /** True when the id follows the pack id syntax (reserved values included). */
    public static boolean isValidPackId(String packId)
    {
        return packId != null && PACK_ID.matcher(packId).matches();
    }

    /**
     * Builds an explicit identity. The manifest parser has already validated
     * the field syntax; this re-checks it and applies the source-specific
     * reserved-value rules.
     *
     * @throws IllegalArgumentException when the id/version is malformed or the
     *         id impersonates a reserved identity of another source
     */
    public static PackIdentity of(String packId, String versionText, Source source)
    {
        if (source == null)
            throw new IllegalArgumentException("pack identity source must not be null");
        validateDeclaredFields(packId, versionText);
        return new PackIdentity(packId, parseVersion(versionText), false, source);
    }

    /**
     * Resolves the identity of one parsed manifest: the explicit fields when
     * present, otherwise the deterministic legacy derivation for the source.
     */
    public static PackIdentity resolve(ContentPackManifest manifest, Source source, String sourceName)
    {
        if (manifest == null)
            throw new IllegalArgumentException("manifest must not be null");
        if (manifest.hasIdentity())
            return of(manifest.packId(), manifest.version(), source);
        return derive(source, sourceName);
    }

    /**
     * Deterministic identity for a legacy pack (no {@code pack_id}/{@code version}
     * in its manifest), by source:
     * <ul>
     *   <li>base official -> {@code chemical_official};</li>
     *   <li>config root -> {@code config_root};</li>
     *   <li>mod jar -> {@code mod_<sanitized modid>} (the base mod id maps to
     *       {@code chemical_official});</li>
     *   <li>config/hot-reload directory -> {@code dir_<sanitized name>}.</li>
     * </ul>
     * A name that had to be sanitized, was empty or would make the id too long
     * gets a deterministic {@code _<sha256-prefix>} suffix. The hash input is
     * the normalized source kind plus the source name (not an absolute path), so
     * the identity does not depend on where the game is installed and moving a
     * pack between the config directories keeps the same id.
     */
    public static PackIdentity derive(Source source, String sourceName)
    {
        if (source == null)
            throw new IllegalArgumentException("pack identity source must not be null");
        String name = sourceName == null ? "" : sourceName;
        return switch (source)
        {
            case BASE_OFFICIAL -> new PackIdentity(BASE_OFFICIAL_ID, LEGACY_VERSION, true, source);
            case CONFIG_ROOT -> new PackIdentity(CONFIG_ROOT_ID, LEGACY_VERSION, true, source);
            case MOD_JAR -> BASE_MOD_ID.equals(name)
                    ? new PackIdentity(BASE_OFFICIAL_ID, LEGACY_VERSION, true, Source.BASE_OFFICIAL)
                    : new PackIdentity(derivedId(MOD_PREFIX, name, "mod:" + name),
                            LEGACY_VERSION, true, source);
            case CONFIG_PACK -> new PackIdentity(derivedId(DIR_PREFIX, name, "dir:" + name),
                    LEGACY_VERSION, true, source);
        };
    }

    /** Version text, e.g. {@code "1.0.0"} (legacy packs use {@code "0.0.0"}). */
    public String versionText()
    {
        return version.toString();
    }

    private static String derivedId(String prefix, String rawName, String hashInput)
    {
        String lower = rawName.toLowerCase(Locale.ROOT);
        boolean changed = !lower.equals(rawName);
        StringBuilder clean = new StringBuilder(lower.length());
        for (int i = 0; i < lower.length(); i++)
        {
            char c = lower.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-')
                clean.append(c);
            else
            {
                clean.append('_');
                changed = true;
            }
        }
        if (clean.length() == 0)
        {
            clean.append("pack");
            changed = true;
        }
        String name = clean.toString();
        int maxName = MAX_PACK_ID_LENGTH - prefix.length();
        boolean tooLong = name.length() > maxName;
        if (changed || tooLong)
        {
            String suffix = "_" + shortHash(hashInput);
            int keep = Math.max(0, maxName - suffix.length());
            if (name.length() > keep) name = name.substring(0, keep);
            name = name + suffix;
        }
        return prefix + name;
    }

    private static String shortHash(String input)
    {
        try
        {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(HASH_PREFIX_LENGTH);
            for (int i = 0; i < HASH_PREFIX_LENGTH; i++)
            {
                int value = (digest[i / 2] >> (i % 2 == 0 ? 4 : 0)) & 0xF;
                hex.append(Character.forDigit(value, 16));
            }
            return hex.toString();
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
