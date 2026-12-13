package com.chemical.chemistry.diagnostics;

import java.util.Locale;
import java.util.Objects;

/**
 * V10.1: one player-facing status row of one device.
 *
 * <p>A status is built by {@link DeviceDiagnostics} from a
 * {@link DeviceObservation}. It names the device ({@code kind}), the fault
 * family ({@code fault}), how bad it is ({@code severity}) and the two language
 * keys the UI needs: {@code messageKey} ("what is wrong") and
 * {@code actionKey} ("what to do next"). The keys default to the V10 naming
 * contract</p>
 *
 * <pre>
 * chemical.diagnostic.&lt;kind&gt;.&lt;fault&gt;          message
 * chemical.diagnostic.&lt;kind&gt;.&lt;fault&gt;.action     action
 * </pre>
 *
 * <p>with lower-case {@link DeviceKind#id() kind} and
 * {@link FaultKind fault} names (for example
 * {@code chemical.diagnostic.cooling_jacket.overpressure}). Both keys exist in
 * {@code en_us} and {@code zh_cn}; the status itself stays pure Java so the same
 * rules run on the server, the client and in JUnit.</p>
 *
 * @param kind       the device that reports the status
 * @param fault      the fault family
 * @param severity   how urgent the row is
 * @param messageKey language key of the "what is wrong" line
 * @param actionKey  language key of the "what to do" line
 */
public record DeviceStatus(
        DeviceKind kind,
        FaultKind fault,
        Severity severity,
        String messageKey,
        String actionKey)
{
    /** Prefix of every diagnostic language key. */
    public static final String KEY_PREFIX = "chemical.diagnostic.";

    public DeviceStatus
    {
        if (kind == null) kind = DeviceKind.REACTOR;
        Objects.requireNonNull(fault, "fault");
        Objects.requireNonNull(severity, "severity");
        if (messageKey == null || messageKey.isBlank())
            messageKey = defaultMessageKey(kind, fault);
        if (actionKey == null || actionKey.isBlank())
            actionKey = messageKey + ".action";
    }

    /** The documented default message key of one device/fault pair. */
    public static String defaultMessageKey(DeviceKind kind, FaultKind fault)
    {
        DeviceKind actualKind = kind == null ? DeviceKind.REACTOR : kind;
        Objects.requireNonNull(fault, "fault");
        return KEY_PREFIX + actualKind.id() + "."
                + fault.name().toLowerCase(Locale.ROOT);
    }

    /** Builds a status with the default V10 language keys. */
    public static DeviceStatus of(DeviceKind kind, FaultKind fault, Severity severity)
    {
        return new DeviceStatus(kind, fault, severity, null, null);
    }

    /**
     * V10.2/17.2: safety readings must stay visible in the first disclosure
     * layer even when the player selected the plain-language mode. A row is
     * always visible when it is critical, or when it belongs to the
     * overpressure / poisoning families (the two hazards that hurt the player
     * or the build before a number can be read).
     */
    public boolean alwaysVisible()
    {
        return severity == Severity.CRITICAL
                || fault == FaultKind.OVERPRESSURE
                || fault == FaultKind.POISONED;
    }

    /** Lower-case fault id used by the default keys and by tests. */
    public String faultId()
    {
        return fault.name().toLowerCase(Locale.ROOT);
    }
}
