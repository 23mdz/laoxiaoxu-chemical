package com.chemical.core.flowsheet.impl;

/**
 * Mutable dirty-tracking state attached to a compiled flowsheet. The Minecraft
 * adapter calls {@link #markTopologyChanged()} when blocks/ports are added or
 * removed and {@link #markParametersChanged()} when a machine setting changes;
 * the host decides when the sheet is rebuilt or re-solved and then clears the
 * flag with {@link #clear()}.
 *
 * <p>Two revision counters increment monotonically so a cached solve result can
 * be validated without relying on a single boolean.</p>
 */
public final class DirtyState
{
    private long topologyRevision;
    private long parameterRevision;
    private long clearedTopologyRevision;
    private long clearedParameterRevision;
    private boolean dirty;

    /** Topology changed: the graph must be rebuilt before the next solve. */
    public synchronized void markTopologyChanged()
    {
        topologyRevision++;
        dirty = true;
    }

    /** A device parameter changed: the graph can be re-solved as-is. */
    public synchronized void markParametersChanged()
    {
        parameterRevision++;
        dirty = true;
    }

    public synchronized boolean isDirty()
    {
        return dirty;
    }

    /** True when the topology changed since the last {@link #clear()}. */
    public synchronized boolean topologyDirty()
    {
        return topologyRevision > clearedTopologyRevision;
    }

    /** True when parameters changed since the last {@link #clear()}. */
    public synchronized boolean parameterDirty()
    {
        return parameterRevision > clearedParameterRevision;
    }

    public synchronized long topologyRevision()
    {
        return topologyRevision;
    }

    public synchronized long parameterRevision()
    {
        return parameterRevision;
    }

    /** Clears the dirty flag; revisions keep increasing. */
    public synchronized void clear()
    {
        dirty = false;
        clearedTopologyRevision = topologyRevision;
        clearedParameterRevision = parameterRevision;
    }
}
