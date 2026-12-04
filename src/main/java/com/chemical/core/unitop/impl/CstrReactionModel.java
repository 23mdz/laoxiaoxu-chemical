package com.chemical.core.unitop.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.Map;

/**
 * Reaction-rate callback injected into {@link CstrDevice}.
 *
 * <p>This is the only connection between the unit operation and the reaction
 * kernel: the CSTR is deliberately agnostic about reaction networks. The
 * implementation receives the <em>current substep temperature</em>, a read-only
 * view of the reactor holdup and the substep length, and returns net production
 * rates per species in <strong>mol/s</strong> (negative = consumed). The returned
 * map may contain species that are not yet in the holdup; they are created.</p>
 *
 * <p>Contract:</p>
 * <ul>
 *   <li>the inventory must be treated as read-only;</li>
 *   <li>rates must be finite; a null map or a non-finite rate is reported as
 *       {@link UnitOpDiagnostics#CSTR_REACTION_FAILURE};</li>
 *   <li>the callback is called several times per solve step (substep estimate,
 *       RK2 stages, final outlet evaluation), so it must be side-effect free and
 *       deterministic for a given state.</li>
 * </ul>
 */
@FunctionalInterface
public interface CstrReactionModel
{
    /**
     * @param temperatureK current substep temperature, K
     * @param inventory    current holdup (read-only), mol
     * @param dtSeconds    substep length used to scale any internally-normalised
     *                     rate; the returned value is still mol/s
     * @return net production rate per species, mol/s
     */
    Map<SpeciesId, Double> react(double temperatureK, Inventory inventory, double dtSeconds);
}
