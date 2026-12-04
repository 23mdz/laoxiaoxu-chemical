package com.chemical.core.stream.impl;

import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.StreamTable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Small ordered named-stream table used by solve reports, diagnostics and
 * tests. Names are case-sensitive; re-putting a name replaces its stream.
 */
public final class SimpleStreamTable implements StreamTable
{
    private final LinkedHashMap<String, MaterialStream> streams = new LinkedHashMap<>();
    private Collection<String> namesView;

    public SimpleStreamTable()
    {
    }

    public SimpleStreamTable(String name, MaterialStream stream)
    {
        put(name, stream);
    }

    public SimpleStreamTable put(String name, MaterialStream stream)
    {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("stream name");
        streams.put(name, Objects.requireNonNull(stream, "stream"));
        return this;
    }

    public Optional<MaterialStream> remove(String name)
    {
        if (name == null) return Optional.empty();
        return Optional.ofNullable(streams.remove(name));
    }

    @Override
    public Optional<MaterialStream> stream(String name)
    {
        if (name == null) return Optional.empty();
        return Optional.ofNullable(streams.get(name));
    }

    @Override
    public Collection<String> names()
    {
        if (namesView == null) namesView = Collections.unmodifiableSet(streams.keySet());
        return namesView;
    }

    /** Unmodifiable live view of the table contents. */
    public Map<String, MaterialStream> asMap()
    {
        return Collections.unmodifiableMap(streams);
    }

    public int size()
    {
        return streams.size();
    }

    public boolean isEmpty()
    {
        return streams.isEmpty();
    }

    public void clear()
    {
        streams.clear();
    }
}
