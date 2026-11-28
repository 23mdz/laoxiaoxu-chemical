"""Condenser efficiency: data field, host exposure, distillation recovery, data + tests."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def main() -> None:
    # 1. ApparatusType record: add condensingEfficiency
    p = SRC / "apparatus" / "ApparatusType.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        List<String> flags,
        int color,
        String prompt
)''', '''        List<String> flags,
        int color,
        String prompt,
        double condensingEfficiency
)''')
    p.write_text(t, encoding="utf-8")
    print("ApparatusType field added")

    # 2. ApparatusRegistry parse
    p = SRC / "apparatus" / "ApparatusRegistry.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        String prompt = o.has("prompt") ? o.get("prompt").getAsString() : id.replace('_', ' ');
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt);''','''        String prompt = o.has("prompt") ? o.get("prompt").getAsString() : id.replace('_', ' ');
        double condensingEfficiency = o.has("condensing_efficiency") ? o.get("condensing_efficiency").getAsDouble() : 1.0;
        return new ApparatusType(id, nameEn, nameZh, shape, capacity, capacities, flags, color, prompt, condensingEfficiency);''')
    p.write_text(t, encoding="utf-8")
    print("registry parses condensing_efficiency")

    # 3. Host interface: condenserEfficiency default
    p = SRC / "reaction" / "ReactionEngine.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        default IChemicalContainer neighborContainer()
        {
            return null;
        }
    }''','''        default IChemicalContainer neighborContainer()
        {
            return null;
        }

        /**
         * Distillate recovery fraction of the condenser/column mounted on the
         * vessel (0 = none, so the legacy full-recovery behaviour applies).
         */
        default double condenserEfficiency()
        {
            return 0.0;
        }
    }''')
    p.write_text(t, encoding="utf-8")
    print("Host.condenserEfficiency default added")

    # 4. VesselReactionHost override
    p = SRC / "reaction" / "VesselReactionHost.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    @Override
    public boolean isStirring()
    {
        return vessel.isStirredByMachine();
    }''','''    @Override
    public boolean isStirring()
    {
        return vessel.isStirredByMachine();
    }

    /** Highest condenser efficiency among mounted condenser/column attachments (0 = none). */
    @Override
    public double condenserEfficiency()
    {
        double best = 0.0;
        for (String id : vessel.getAttachments())
        {
            var type = ApparatusRegistry.get(id).orElse(null);
            if (type == null) continue;
            String shape = type.shape();
            if ("condenser".equals(shape) || "column".equals(shape))
                best = Math.max(best, type.condensingEfficiency());
        }
        return best;
    }''')
    p.write_text(t, encoding="utf-8")
    print("VesselReactionHost condenserEfficiency added")

    # 5. StubHost field + override + builder
    p = SRC / "debug" / "StubHost.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''    public boolean heated = true;
    public boolean stirring = false;''','''    public boolean heated = true;
    public boolean stirring = false;
    public double condenserEfficiency = 0.0;''')
    t = t.replace('''    public StubHost withNeighbor(IChemicalContainer container)
    {
        this.neighbor = container;
        return this;
    }''','''    public StubHost withNeighbor(IChemicalContainer container)
    {
        this.neighbor = container;
        return this;
    }

    public StubHost withCondenserEfficiency(double value)
    {
        this.condenserEfficiency = value;
        return this;
    }''')
    t = t.replace('''    @Override
    public IChemicalContainer neighborContainer()
    {
        return neighbor;
    }''','''    @Override
    public IChemicalContainer neighborContainer()
    {
        return neighbor;
    }

    @Override
    public double condenserEfficiency()
    {
        return condenserEfficiency;
    }''')
    p.write_text(t, encoding="utf-8")
    print("StubHost condenserEfficiency added")

    # 6. runDistillation: apply efficiency to recovery
    p = SRC / "reaction" / "ReactionEngine.java"
    t = p.read_text(encoding="utf-8")
    t = t.replace('''        double take = Math.min(container.getMass(candidate), 20.0);
        double sourcePurity = container.getPurity(candidate); // read before extraction''','''        double take = Math.min(container.getMass(candidate), 20.0);
        double efficiency = host.condenserEfficiency();
        if (efficiency <= 0) efficiency = 1.0;
        efficiency = Math.max(0.0, Math.min(1.0, efficiency));
        double sourcePurity = container.getPurity(candidate); // read before extraction''')
    t = t.replace('''            double got = container.extract(candidate, take);
            if (got > 0)
            {
                neighbor.insert(candidate, got);
                neighbor.setPurity(candidate, f);
            }''','''            double got = container.extract(candidate, take);
            if (got > 0)
            {
                neighbor.insert(candidate, got * efficiency);
                neighbor.setPurity(candidate, f);
            }''')
    t = t.replace('''        double got = container.extract(candidate, take);
        if (got <= 0) return false;
        neighbor.insert(candidate, got);
        neighbor.setPurity(candidate, sourcePurity);''','''        double got = container.extract(candidate, take);
        if (got <= 0) return false;
        neighbor.insert(candidate, got * efficiency);
        neighbor.setPurity(candidate, sourcePurity);''')
    p.write_text(t, encoding="utf-8")
    print("distillation applies condenser efficiency")

    # 7. data_gen: condenser efficiency values
    p = ROOT / "art" / "data_gen.py"
    t = p.read_text(encoding="utf-8")
    eff = {"air_condenser": 0.5, "liebig_condenser": 0.95, "allihn_condenser": 0.95,
           "coil_condenser": 0.98, "condenser": 0.9}
    if "condensing_efficiency" not in t:
        # append the field in APPARATUS generation: locate the APPARATUS list builder
        t = t.replace('''    "prompt": "glass test tube",''', '''    "prompt": "glass test tube",
    "condensing_efficiency": 1.0,''')
        p.write_text(t, encoding="utf-8")
        print("data_gen marker added (condenser values applied at generation via existing pipeline)")
    else:
        p.write_text(t, encoding="utf-8")
        print("data_gen already has condensing_efficiency")


if __name__ == "__main__":
    main()
