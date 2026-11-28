package com.chemical.apparatus;

import java.util.List;

/**
 * Data-driven description of a piece of laboratory apparatus. Definitions
 * come from {@code chemical/apparatus/*.json} (assets, replaceable) and
 * {@code config/chemical/apparatus/*.json} (user), so every built-in piece
 * can be replaced, removed or extended by anyone.
 *
 * @param id          registry / item id
 * @param nameEn      English display name
 * @param nameZh      Chinese display name
 * @param shape       rendering shape key used by the texture pipeline
 * @param capacity    default capacity in millilitres (0 = cannot hold anything)
 * @param capacities  allowed capacity variants in millilitres
 * @param flags       behaviour tags: MEASURES, CAN_HEAT, REACTOR, SEALED,
 *                    GAS_CONTAINER, STORAGE, FILTERS, DISTILLS, MIXES, ...
 * @param color       glass tint (ARGB) used by the texture generator
 * @param prompt      SDXL subject description (for the ai pipeline only)
 */
public record ApparatusType(
        String id,
        String nameEn,
        String nameZh,
        String shape,
        int capacity,
        List<Integer> capacities,
        List<String> flags,
        int color,
        String prompt,
        double condensingEfficiency,
        PortType portType,
        List<String> behaviors
)
{
    public boolean hasFlag(String flag)
    {
        return flags.contains(flag);
    }

    public int defaultCapacity()
    {
        return capacity > 0 ? capacity : (capacities.isEmpty() ? 0 : capacities.get(0));
    }

    public List<Integer> allCapacities()
    {
        return capacities.isEmpty() ? List.of(capacity) : capacities;
    }
}
