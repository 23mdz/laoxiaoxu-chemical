#!/usr/bin/env python3
"""Compute the P3.4-C ethyl-acetate line charge for the GUI scenario datapack.

The numbers mirror ProductionLineSelfTest:
  feed tank  : 8000 mL fresh ethanol/acetic-acid mixture, acidPerEthanol = 3.0,
               H2SO4 = 5 g per 46 g ethanol (the data reaction's catalyst charge)
  CSTR       : 3000 mL equilibrium mixture at 80 C (the state a running plant
               is in; a flash of the fresh mixture would be single phase)

Volumes use the shipped substance densities (mass / density), like
Substance.volumeOf.  Prints each species mass with 3 decimals so the datapack
functions can be written from this output.
"""
import json
import math
import pathlib

ROOT = (pathlib.Path(__file__).resolve().parents[3]
        / "src/main/resources/data/chemical/substances/builtin.json")
with open(ROOT, encoding="utf-8") as fh:
    RAW = {s["id"]: s for s in json.load(fh)}

ETHANOL_M = 46.07
ACETIC_M = 60.05
SULFURIC_M = 98.08
ESTER_M = 88.11
CATALYST_PER_ETHANOL = 5.0 / 46.0


def density(species):
    return RAW[species]["density"]


def volume_ml(species, mol):
    return mol * RAW[species]["molar_mass"] / density(species)


def fresh_volume_per_ethanol_mol(acid_per_ethanol):
    return (volume_ml("ethanol", 1.0)
            + volume_ml("acetic_acid", acid_per_ethanol)
            + volume_ml("sulfuric_acid", CATALYST_PER_ETHANOL))


def equilibrium_constant(t_k):
    return 4.0 * math.exp((-5000.0 / 8.314462618) * (1.0 / t_k - 1.0 / 298.15))


def equilibrium_extent(acid_per_ethanol, t_k):
    k = equilibrium_constant(t_k)
    a, b, c = k - 1.0, -k * (1.0 + acid_per_ethanol), k * acid_per_ethanol
    disc = b * b - 4.0 * a * c
    return max(0.0, min(1.0, (-b - math.sqrt(disc)) / (2.0 * a)))


def mixture_volume_per_ethanol_mol(acid_per_ethanol, extent):
    return (volume_ml("ethanol", 1.0 - extent)
            + volume_ml("acetic_acid", acid_per_ethanol - extent)
            + volume_ml("ethyl_acetate", extent)
            + volume_ml("water", extent)
            + volume_ml("sulfuric_acid", CATALYST_PER_ETHANOL))


def main():
    acid_per_ethanol = 3.0
    x = equilibrium_extent(acid_per_ethanol, 80.0 + 273.15)
    fresh_per_mol = fresh_volume_per_ethanol_mol(acid_per_ethanol)
    fresh_mol = 8000.0 / fresh_per_mol
    eq_per_mol = mixture_volume_per_ethanol_mol(acid_per_ethanol, x)
    cstr_mol = 3000.0 / eq_per_mol

    def masses(ethanol_mol, extent):
        return {
            "ethanol": (ethanol_mol * (1.0 - extent)) * ETHANOL_M,
            "acetic_acid": (ethanol_mol * (acid_per_ethanol - extent)) * ACETIC_M,
            "ethyl_acetate": (ethanol_mol * extent) * ESTER_M,
            "water": (ethanol_mol * extent) * 18.02,
            "sulfuric_acid": (ethanol_mol * CATALYST_PER_ETHANOL) * SULFURIC_M,
        }

    feed = masses(fresh_mol, 0.0)
    cstr = masses(cstr_mol, x)

    print(f"equilibrium extent at 80 C = {x:.6f}")
    print(f"fresh mL/mol ethanol = {fresh_per_mol:.4f}, ethanol mol = {fresh_mol:.4f}")
    print(f"CSTR  mL/mol ethanol = {eq_per_mol:.4f}, ethanol mol = {cstr_mol:.4f}")
    total_g = sum(feed.values()) + sum(cstr.values())
    print(f"total charge (incl. catalyst) = {total_g:.2f} g")
    print()
    for label, values, temp in (("feed_tank", feed, 20.0), ("cstr", cstr, 80.0)):
        entries = ",".join(
            "{id:\"%s\",mass:%.3f,purity:1.0,dissolved:0b,ground:0b}" % (sid, mass)
            for sid, mass in values.items())
        print(f'data merge block <{label}> {{container:{{capacity:{10000 if label == "feed_tank" else 4000},'
              f'temperature:{temp:.2f},pressureBoostKpa:0.0,sealed:0b,contents:[{entries}]}}}}')


if __name__ == "__main__":
    main()
