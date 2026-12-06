package com.chemical.core.electrolyte;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/** Read-only ionic identity catalog. Core code uses {@link SpeciesId}, not strings. */
public interface IonicCatalog
{
    Optional<IonicDescriptor> find(SpeciesId id);

    default IonicDescriptor require(SpeciesId id)
    {
        return find(id).orElseThrow(() -> new IllegalArgumentException("unknown ionic species " + id));
    }

    Collection<IonicDescriptor> all();

    OptionalInt formalCharge(SpeciesId id);

    /** Immutable catalog for tests and for the data loader to publish. */
    final class MapIonicCatalog implements IonicCatalog
    {
        private final Map<SpeciesId, IonicDescriptor> byId;

        public MapIonicCatalog(Collection<IonicDescriptor> descriptors)
        {
            if (descriptors == null) throw new IllegalArgumentException("descriptors are required");
            Map<SpeciesId, IonicDescriptor> map = new LinkedHashMap<>();
            for (IonicDescriptor descriptor : descriptors)
            {
                if (descriptor == null) throw new IllegalArgumentException("null descriptor");
                if (map.put(descriptor.id(), descriptor) != null)
                    throw new IllegalArgumentException("duplicate ionic species " + descriptor.id());
            }
            byId = Map.copyOf(map);
        }

        public static MapIonicCatalog empty()
        {
            return new MapIonicCatalog(java.util.List.of());
        }

        @Override
        public Optional<IonicDescriptor> find(SpeciesId id)
        {
            return id == null ? Optional.empty() : Optional.ofNullable(byId.get(id));
        }

        @Override
        public Collection<IonicDescriptor> all()
        {
            return byId.values();
        }

        @Override
        public OptionalInt formalCharge(SpeciesId id)
        {
            IonicDescriptor descriptor = byId.get(id);
            return descriptor == null ? OptionalInt.empty() : OptionalInt.of(descriptor.formalCharge());
        }
    }
}
