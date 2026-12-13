package com.chemical.chemistry.diagnostics;

/**
 * A pure snapshot of one device, assembled by the client or a self-test.
 *
 * <p>No Minecraft types and no block-entity references: the same diagnostic
 * rules can run on the server, on the client and in JUnit. All values are
 * already normalised by the caller; non-finite numbers are treated as
 * unavailable by {@link DeviceDiagnostics}.</p>
 *
 * @param pressureKpa    head-space pressure, kPa (NaN when unknown)
 * @param temperatureC   temperature, degrees Celsius (NaN when unknown)
 * @param sealed         true when the vessel is closed and pressure can build
 * @param fillFraction   0..1 liquid/solid fill (NaN when unknown)
 * @param flowBlocked    a pipe, valve or outlet is known to be blocked
 * @param powered        the device has the heat/redstone/rotation it needs
 * @param toxic          contents are toxic enough to need protection
 * @param catalystDepleted catalyst charge is exhausted or poisoned
 * @param alarm          the network already raised a failure alarm
 */
public record DeviceObservation(
        DeviceKind kind,
        double pressureKpa,
        double temperatureC,
        boolean sealed,
        double fillFraction,
        boolean flowBlocked,
        boolean powered,
        boolean toxic,
        boolean catalystDepleted,
        boolean alarm)
{
    public DeviceObservation
    {
        if (kind == null) kind = DeviceKind.REACTOR;
    }

    /** Minimal healthy observation for tests and empty devices. */
    public static DeviceObservation healthy(DeviceKind kind)
    {
        return new DeviceObservation(kind, 101.325, 20.0, false, 0.5, false, true,
                false, false, false);
    }

    /** True when pressure is a usable number. */
    public boolean hasPressure()
    {
        return Double.isFinite(pressureKpa) && pressureKpa >= 0.0;
    }
}
