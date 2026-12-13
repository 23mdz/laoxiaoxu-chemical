package com.chemical.chemistry;

/**
 * V10.8/17.8: the one player-facing wording for a data error.
 *
 * <p>When a data pack ships a broken table, the mod must not fail silently and
 * must not ask the player to open a log parser. The player-facing text names the
 * file/table ({@code source}) and the concrete problem ({@code detail}), then
 * ends with the documented "please report" hint so a bug report is greppable
 * both in game and in the log (the registries use {@link #REPORT_HINT} in their
 * bad-file log line).</p>
 *
 * <p>Pure Java: no Minecraft types, no logger. The exact player text is</p>
 *
 * <pre>
 * 数据错误：&lt;source&gt; — &lt;detail&gt;。请报告（please report）
 * </pre>
 */
public final class DataErrorNotice
{
    /** Prefix of the player-facing notice. */
    public static final String PLAYER_PREFIX = "\u6570\u636e\u9519\u8bef\uff1a";
    /** Suffix of the player-facing notice. */
    public static final String PLAYER_SUFFIX = "\u3002\u8bf7\u62a5\u544a\uff08please report\uff09";
    /** English hint appended to bad-file log lines. */
    public static final String REPORT_HINT = "Please report (data error; include this log line).";

    private DataErrorNotice()
    {
    }

    /**
     * The player text for one data error. Blank source/detail values become
     * {@code unknown} so the notice always stays readable instead of printing
     * "null".
     */
    public static String playerText(String source, String detail)
    {
        return PLAYER_PREFIX + value(source) + " \u2014 " + value(detail) + PLAYER_SUFFIX;
    }

    /** The bare "please report" hint in the player-facing wording. */
    public static String playerReportHint()
    {
        return "\u8bf7\u62a5\u544a\uff08please report\uff09";
    }

    /**
     * Lower-case variant used where a caller only has the raw source id (for
     * example a command argument); never throws.
     */
    public static String playerTextFor(String source, Throwable error)
    {
        if (error == null) return playerText(source, null);
        String message = error.getMessage();
        return playerText(source, message == null ? error.getClass().getSimpleName() : message);
    }

    private static String value(String text)
    {
        if (text == null || text.isBlank()) return "unknown";
        return text.trim();
    }
}
