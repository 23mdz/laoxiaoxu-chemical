package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Parameter/diagnostics menu of a continuous process device.
 *
 * <p>No item slots: the screen shows the live unit metrics and the last
 * SolveReport diagnostics. The parameter buttons use the vanilla menu-button
 * channel ({@link #clickMenuButton}) instead of a custom packet, so the
 * server-authoritative settings stay in one place. Button ids are grouped in
 * pairs (decrease/increase) per parameter:</p>
 *
 * <pre>
 *   0/1  target temperature   -/+ 5 C
 *   2/3  flash pressure       -/+ 5 kPa   (heater duty for the inline heater)
 *   4/5  heater duty          -/+ 500 W
 *   6/7  coolant temperature  -/+ 5 C
 *   8/9  coolant flow         -/+ 0.1 L/s
 *   10/11 exchanger UA        -/+ 50 W/K
 *   12/13 PFR segment count   -/+ 5
 *   14/15 extractor stages    -/+ 1
 *   16/17 distribution K      -/+ 0.5
 *   18/19 evaporation rate    -/+ 5 g/s
 *   20/21 dryer duty          -/+ 5 kW
 * </pre>
 */
public class ProcessMenu extends AbstractContainerMenu
{
    /** Parameter ids shared with {@code ProcessScreen} (pairs are id*2 / id*2+1). */
    public static final int PARAMETER_TEMPERATURE = 0;
    public static final int PARAMETER_PRESSURE = 1;
    public static final int PARAMETER_DUTY = 2;
    public static final int PARAMETER_COOLANT = 3;
    public static final int PARAMETER_COOLANT_FLOW = 4;
    public static final int PARAMETER_UA = 5;
    /** PFR cascade size (1..100). */
    public static final int PARAMETER_SEGMENTS = 6;
    /** Extractor cross-current stage count (1..50). */
    public static final int PARAMETER_STAGES = 7;
    /** Explicit extractor distribution coefficient K. */
    public static final int PARAMETER_EXTRACT_K = 8;
    /** Crystalliser simplified-evaporation rate in g/s (0 = cooling only). */
    public static final int PARAMETER_EVAPORATION = 9;
    /** Dryer heat duty, shown and stepped in kW. */
    public static final int PARAMETER_DRYER_DUTY = 10;
    /** Distillation column feed stage (1-based from the top). */
    public static final int PARAMETER_FEED_STAGE = 11;
    /** Distillation column reflux ratio R = L_r / D. */
    public static final int PARAMETER_REFLUX_RATIO = 12;
    /** Distillation column distillate molar flow D, mol/s. */
    public static final int PARAMETER_DISTILLATE_FLOW = 13;
    /** Distillation column total-condenser temperature, degrees C. */
    public static final int PARAMETER_CONDENSER = 14;
    /** Compressor pressure ratio p_out / p_in. */
    public static final int PARAMETER_PRESSURE_RATIO = 15;
    /** Compressor isentropic efficiency (0..1). */
    public static final int PARAMETER_ISENTROPIC_EFFICIENCY = 16;
    /** Absorber Henry constant, mol/(m3*Pa). */
    public static final int PARAMETER_HENRY = 17;
    /** Absorber overall mass-transfer coefficient KLa, 1/s. */
    public static final int PARAMETER_KLA = 18;
    /** Absorber design liquid-to-gas ratio. */
    public static final int PARAMETER_LIQUID_GAS_RATIO = 19;
    /** Gas-separation adsorbent mass, kg. */
    public static final int PARAMETER_ADSORBENT_MASS = 20;
    /** Gas-separation Langmuir capacity qmax, mol/kg. */
    public static final int PARAMETER_QMAX = 21;
    /** Gas-separation species-A affinity, 1/Pa. */
    public static final int PARAMETER_AFFINITY_A = 22;
    /** Gas-separation species-B affinity, 1/Pa. */
    public static final int PARAMETER_AFFINITY_B = 23;
    /** Gas-separation regeneration-energy estimate, J/mol. */
    public static final int PARAMETER_REGEN_ENERGY = 24;
    /** Roaster solids residence time, s (0 = auto). */
    public static final int PARAMETER_RESIDENCE = 25;
    /** Roaster Arrhenius pre-exponential A, 1/s. */
    public static final int PARAMETER_RATE_CONSTANT = 26;
    /** Roaster activation energy, J/mol. */
    public static final int PARAMETER_ACTIVATION_ENERGY = 27;
    /** Electrolyser cell current, A. */
    public static final int PARAMETER_CURRENT = 28;
    /** Electrolyser cell voltage, V. */
    public static final int PARAMETER_VOLTAGE = 29;
    /** Electrolyser faradaic efficiency. */
    public static final int PARAMETER_FARADAIC_EFFICIENCY = 30;
    /** Electrolyser membrane sodium-migration fraction. */
    public static final int PARAMETER_MEMBRANE_NA_FRACTION = 31;

    public final BlockPos blockPos;

    public ProcessMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.PROCESS_MENU.get(), containerId);
        this.blockPos = pos;
        // the client may have loaded the block entity from the save file (no
        // transient panel): push the live update tag as soon as the menu opens
        if (inventory.player != null && inventory.player.level() != null
                && !inventory.player.level().isClientSide)
        {
            var level = inventory.player.level();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
        }
    }

    /** Current value of one parameter as shown on the screen. */
    public static double parameterValue(ContinuousProcessBlockEntity be, int parameter)
    {
        return switch (parameter)
        {
            case PARAMETER_TEMPERATURE -> be.targetTemperatureC();
            case PARAMETER_PRESSURE -> be.pressurePa() / 1000.0;
            case PARAMETER_DUTY -> be.heatDutyW();
            case PARAMETER_COOLANT -> be.setting(ContinuousProcessBlockEntity.COOLANT_C);
            case PARAMETER_COOLANT_FLOW -> be.coolantFlowLps();
            case PARAMETER_UA -> be.uaWPerK();
            case PARAMETER_SEGMENTS -> be.segmentCount();
            case PARAMETER_STAGES -> be.deviceKind() == ContinuousProcessBlockEntity.Kind.DISTILLATION
                    ? be.columnStageCount() : be.stageCount();
            case PARAMETER_EXTRACT_K -> be.extractK();
            case PARAMETER_EVAPORATION -> be.evaporationGPerS();
            case PARAMETER_DRYER_DUTY -> be.heatDutyW() / 1000.0;
            case PARAMETER_FEED_STAGE -> be.columnFeedStage();
            case PARAMETER_REFLUX_RATIO -> be.refluxRatio();
            case PARAMETER_DISTILLATE_FLOW -> be.distillateFlowMolPerS();
            case PARAMETER_CONDENSER -> be.condenserTemperatureC();
            case PARAMETER_PRESSURE_RATIO -> be.pressureRatio();
            case PARAMETER_ISENTROPIC_EFFICIENCY -> be.isentropicEfficiency();
            case PARAMETER_HENRY -> be.henryConstant();
            case PARAMETER_KLA -> be.klaPerSecond();
            case PARAMETER_LIQUID_GAS_RATIO -> be.liquidGasRatio();
            case PARAMETER_ADSORBENT_MASS -> be.adsorbentMassKg();
            case PARAMETER_QMAX -> be.qmaxMolPerKg();
            case PARAMETER_AFFINITY_A -> be.affinityAPaInv();
            case PARAMETER_AFFINITY_B -> be.affinityBPaInv();
            case PARAMETER_REGEN_ENERGY -> be.regenerationEnergyJPerMol();
            case PARAMETER_RESIDENCE -> be.roasterResidenceS();
            case PARAMETER_RATE_CONSTANT -> be.roasterRateConstantPerS();
            case PARAMETER_ACTIVATION_ENERGY -> be.roasterActivationEnergyJPerMol();
            case PARAMETER_CURRENT -> be.electrolyzerCurrentA();
            case PARAMETER_VOLTAGE -> be.electrolyzerVoltageV();
            case PARAMETER_FARADAIC_EFFICIENCY -> be.electrolyzerFaradaicEfficiency();
            case PARAMETER_MEMBRANE_NA_FRACTION -> be.electrolyzerMembraneNaFraction();
            default -> 0.0;
        };
    }

    /** Formatted unit text of one parameter, e.g. {@code 80 C} or {@code 45.0 kPa}. */
    public static String formatParameter(int parameter, double value)
    {
        if (!Double.isFinite(value)) return "?";
        return switch (parameter)
        {
            case PARAMETER_TEMPERATURE -> String.format(java.util.Locale.ROOT, "%.0f C", value);
            case PARAMETER_PRESSURE -> String.format(java.util.Locale.ROOT, "%.1f kPa", value);
            case PARAMETER_DUTY -> String.format(java.util.Locale.ROOT, "%.0f W", value);
            case PARAMETER_COOLANT -> String.format(java.util.Locale.ROOT, "%.1f C", value);
            case PARAMETER_COOLANT_FLOW -> String.format(java.util.Locale.ROOT, "%.2f L/s", value);
            case PARAMETER_UA -> String.format(java.util.Locale.ROOT, "%.0f W/K", value);
            case PARAMETER_SEGMENTS -> String.format(java.util.Locale.ROOT, "%d", (int) Math.round(value));
            case PARAMETER_STAGES -> String.format(java.util.Locale.ROOT, "%d", (int) Math.round(value));
            case PARAMETER_EXTRACT_K -> String.format(java.util.Locale.ROOT, "%.2f", value);
            case PARAMETER_EVAPORATION -> String.format(java.util.Locale.ROOT, "%.1f g/s", value);
            case PARAMETER_DRYER_DUTY -> String.format(java.util.Locale.ROOT, "%.1f kW", value);
            case PARAMETER_FEED_STAGE -> String.format(java.util.Locale.ROOT, "%d", (int) Math.round(value));
            case PARAMETER_REFLUX_RATIO -> String.format(java.util.Locale.ROOT, "%.2f", value);
            case PARAMETER_DISTILLATE_FLOW -> String.format(java.util.Locale.ROOT, "%.3f mol/s", value);
            case PARAMETER_CONDENSER -> String.format(java.util.Locale.ROOT, "%.0f C", value);
            case PARAMETER_PRESSURE_RATIO -> String.format(java.util.Locale.ROOT, "%.2f", value);
            case PARAMETER_ISENTROPIC_EFFICIENCY ->
                    String.format(java.util.Locale.ROOT, "%.0f %%", value * 100.0);
            case PARAMETER_HENRY -> String.format(java.util.Locale.ROOT, "%.2e", value);
            case PARAMETER_KLA -> String.format(java.util.Locale.ROOT, "%.3f 1/s", value);
            case PARAMETER_LIQUID_GAS_RATIO -> String.format(java.util.Locale.ROOT, "%.2f", value);
            case PARAMETER_ADSORBENT_MASS ->
                    String.format(java.util.Locale.ROOT, "%.2f kg", value);
            case PARAMETER_QMAX -> String.format(java.util.Locale.ROOT, "%.4f mol/kg", value);
            case PARAMETER_AFFINITY_A, PARAMETER_AFFINITY_B ->
                    String.format(java.util.Locale.ROOT, "%.2e 1/Pa", value);
            case PARAMETER_REGEN_ENERGY -> String.format(java.util.Locale.ROOT, "%.0f J/mol", value);
            case PARAMETER_RESIDENCE -> value > 0.0
                    ? String.format(java.util.Locale.ROOT, "%.0f s", value) : "auto";
            case PARAMETER_RATE_CONSTANT ->
                    String.format(java.util.Locale.ROOT, "%.2e 1/s", value);
            case PARAMETER_ACTIVATION_ENERGY ->
                    String.format(java.util.Locale.ROOT, "%.0f J/mol", value);
            case PARAMETER_CURRENT -> String.format(java.util.Locale.ROOT, "%.0f A", value);
            case PARAMETER_VOLTAGE -> String.format(java.util.Locale.ROOT, "%.2f V", value);
            case PARAMETER_FARADAIC_EFFICIENCY, PARAMETER_MEMBRANE_NA_FRACTION ->
                    String.format(java.util.Locale.ROOT, "%.0f %%", value * 100.0);
            default -> String.format(java.util.Locale.ROOT, "%.2f", value);
        };
    }

    /** Label text of one parameter button, including the current value. */
    public static net.minecraft.network.chat.Component parameterLabel(int parameter, String labelKey,
                                                                     double value)
    {
        return net.minecraft.network.chat.Component.translatable(labelKey)
                .append(net.minecraft.network.chat.Component.literal(": " + formatParameter(parameter, value)));
    }

    /** Live metric keys that ship a localized title (others render their key). */
    private static final java.util.Set<String> LOCALIZED_METRICS = java.util.Set.of(
            "target_species", "limiting_reactant", "solute", "carrier", "moisture", "mode",
            "segments", "stages", "residence_time_s", "distribution_k", "extraction_fraction",
            "holdup_mol", "in_mol_s", "out_mol_s", "feed_mol_s", "solvent_mol_s",
            "extract_mol_s", "raffinate_mol_s", "solid_mol_s", "mother_mol_s", "vapour_mol_s",
            "dried_mol_s", "feed_g_s", "extract_g_s", "raffinate_g_s", "solid_g_s",
            "mother_liquor_g_s", "vapour_g_s", "dried_g_s", "discharged_g_s",
            "duty_w", "inlet_moisture_fraction", "outlet_moisture_fraction",
            "energy_used_j", "energy_supplied_j", "temperature_k", "outlet_temp_k", "level_pct",
            // P3.8-2: closure rows the units publish for the balance screen
            "mass_balance_g_s", "energy_balance_w", "in_enthalpy_w", "out_enthalpy_w",
            // P3.5 distillation column rows
            "xD", "xB", "product_species", "distillate_mol_s", "bottoms_mol_s", "qc_kw", "qr_kw",
            "feed_stage", "reflux_ratio", "distillate_flow_mol_s", "reflux_mol_s", "boilup_mol_s",
            "pressure_kpa", "condenser_c", "condenser_actual_c", "subcooling_k", "iterations",
            "fallbacks", "temperature_residual", "composition_residual", "material_residual",
            "overall_material_residual", "relative_energy_residual", "energy_available",
            "distillate_composition", "bottoms_composition", "stage_profile", "warnings",
            "feed_total_g", "distillate_total_g", "bottoms_total_g",
            // P4.2 compressor rows
            "ratio", "efficiency_pct", "inlet_k", "outlet_k", "outlet_kpa", "power_w",
            // P4.2 absorber rows
            "absorbed_mol_s", "gas_mol_s", "offgas_mol_s",
            "offgas_solute_frac", "pressure_drop_pa", "offgas_kpa", "saturation",
            "equilibrium_mol_m3",
            // P4.2 gas-separation rows
            "species_a", "species_b", "product_a_mol_s", "product_b_mol_s", "vent_mol_s",
            "selectivity_a", "selectivity_b", "adsorbent_mass_kg", "qmax_mol_per_kg",
            "regen_energy_j",
            // P4.2 roaster rows
            "conversion", "rate_constant_per_s", "decomposed_mol_s", "o2_partial_pa",
            "solids_holdup_mol", "carbonate_species", "oxide_species", "gas_product",
            "co2_offgas_mol_s", "co2_offgas_frac", "solids_out_mol_s",
            // P4.2 electrolyser rows
            "current_a", "voltage_v", "faradaic_efficiency", "membrane_na_fraction",
            "electrons_mol_s", "chlorine_mol_s", "hydrogen_mol_s", "sodium_hydroxide_mol_s",
            "electric_power_w", "charge_c", "brine_mol_s", "gas_total_mol_s",
            "liquid_total_mol_s");

    /**
     * Localized title of one live metric row. The target rows are generic: the
     * unit publishes the target species/product from its {@code MetricSpec}, the
     * screen only translates whatever id arrives.
     */
    public static net.minecraft.network.chat.Component metricTitle(String key)
    {
        if (key == null) return net.minecraft.network.chat.Component.literal("");
        return switch (key)
        {
            case "target_species" -> net.minecraft.network.chat.Component.translatable(
                    "chemical.process.target_product");
            case "limiting_reactant" -> net.minecraft.network.chat.Component.translatable(
                    "chemical.process.limiting_reactant");
            case "solute" -> net.minecraft.network.chat.Component.translatable(
                    "chemical.process.solute");
            case "carrier" -> net.minecraft.network.chat.Component.translatable(
                    "chemical.process.carrier");
            case "moisture" -> net.minecraft.network.chat.Component.translatable(
                    "chemical.process.moisture");
            default -> LOCALIZED_METRICS.contains(key)
                    ? net.minecraft.network.chat.Component.translatable("chemical.process.metric." + key)
                    : net.minecraft.network.chat.Component.literal(key);
        };
    }

    /**
     * Localized value of one live metric row. Species ids (target product /
     * limiting reactant / solute / carrier / moisture) are translated to their
     * display names, so no substance is hard-coded in the GUI.
     */
    public static net.minecraft.network.chat.Component metricValue(String key, String value)
    {
        if (value == null || value.isBlank())
            return net.minecraft.network.chat.Component.literal("-");
        if ("target_species".equals(key) || "limiting_reactant".equals(key)
                || "solute".equals(key) || "carrier".equals(key) || "moisture".equals(key)
                || "product_species".equals(key) || "species_a".equals(key) || "species_b".equals(key))
        {
            String id = value.trim();
            if (id.indexOf(':') < 0 && !id.contains(" ")) // a bare substance id
                return net.minecraft.network.chat.Component.translatable("chemical.substance." + id);
        }
        return net.minecraft.network.chat.Component.literal(value);
    }

    public static ProcessMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new ProcessMenu(containerId, inventory, buf.readBlockPos());
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId)
    {
        if (!(player.level().getBlockEntity(blockPos) instanceof ContinuousProcessBlockEntity be))
            return false;
        if (player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) > 64.0) return false;
        boolean decrease = buttonId % 2 == 0;
        double stepSign = decrease ? -1.0 : 1.0;
        switch (buttonId / 2)
        {
            case 0 -> be.setTargetTemperatureC(be.targetTemperatureC() + stepSign * 5.0);
            case 1 -> be.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA,
                    Math.max(5_000.0, be.pressurePa() + stepSign * 5_000.0));
            case 2 -> be.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W,
                    Math.max(0.0, be.heatDutyW() + stepSign * 500.0));
            case 3 -> be.setSetting(ContinuousProcessBlockEntity.COOLANT_C,
                    Math.max(-20.0, be.setting(ContinuousProcessBlockEntity.COOLANT_C) + stepSign * 5.0));
            case 4 -> be.setSetting(ContinuousProcessBlockEntity.COOLANT_FLOW_LPS,
                    Math.max(0.0, be.coolantFlowLps() + stepSign * 0.1));
            case 5 -> be.setSetting(ContinuousProcessBlockEntity.UA_W_PER_K,
                    Math.max(0.0, be.uaWPerK() + stepSign * 50.0));
            case 6 -> {
                double segmentStep = be.deviceKind() == ContinuousProcessBlockEntity.Kind.ROASTER
                        ? 1.0 : 5.0;
                be.setSetting(ContinuousProcessBlockEntity.SEGMENT_COUNT,
                        Math.max(1.0, Math.min(100.0,
                                Math.round(be.segmentCount() + stepSign * segmentStep))));
            }
            case 7 -> {
                if (be.deviceKind() == ContinuousProcessBlockEntity.Kind.DISTILLATION)
                    be.setSetting(ContinuousProcessBlockEntity.STAGE_COUNT,
                            Math.max(1.0, Math.min(200.0,
                                    Math.round(be.columnStageCount() + stepSign))));
                else
                    be.setSetting(ContinuousProcessBlockEntity.STAGES,
                            Math.max(1.0, Math.min(50.0, Math.round(be.stageCount() + stepSign))));
            }
            case 8 -> be.setSetting(ContinuousProcessBlockEntity.EXTRACT_K,
                    Math.max(0.01, Math.min(100.0, be.extractK() + stepSign * 0.5)));
            case 9 -> be.setSetting(ContinuousProcessBlockEntity.EVAPORATION_G_PER_S,
                    Math.max(0.0, Math.min(1000.0, be.evaporationGPerS() + stepSign * 5.0)));
            case 10 -> be.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W,
                    Math.max(0.0, Math.min(1_000_000.0, be.heatDutyW() + stepSign * 5_000.0)));
            case 11 -> be.setSetting(ContinuousProcessBlockEntity.FEED_STAGE,
                    Math.max(1.0, Math.min((double) be.columnStageCount(),
                            Math.round(be.columnFeedStage() + stepSign))));
            case 12 -> be.setSetting(ContinuousProcessBlockEntity.REFLUX_RATIO,
                    Math.max(0.0, Math.min(20.0, be.refluxRatio() + stepSign * 0.25)));
            case 13 -> be.setSetting(ContinuousProcessBlockEntity.DISTILLATE_FLOW,
                    Math.max(0.0, Math.min(1_000.0,
                            Math.round((be.distillateFlowMolPerS() + stepSign * 0.01) * 1_000.0)
                                    / 1_000.0)));
            case 14 -> be.setSetting(ContinuousProcessBlockEntity.CONDENSER_C,
                    Math.max(-20.0, Math.min(250.0, be.condenserTemperatureC() + stepSign * 5.0)));
            case 15 -> be.setSetting(ContinuousProcessBlockEntity.PRESSURE_RATIO,
                    Math.max(1.0, Math.min(10.0, be.pressureRatio() + stepSign * 0.25)));
            case 16 -> be.setSetting(ContinuousProcessBlockEntity.ISENTROPIC_EFFICIENCY,
                    Math.max(0.1, Math.min(1.0, be.isentropicEfficiency() + stepSign * 0.05)));
            case 17 -> be.setSetting(ContinuousProcessBlockEntity.HENRY_CONSTANT,
                    Math.max(1.0e-8, Math.min(1.0,
                            be.henryConstant() * (decrease ? 0.5 : 2.0))));
            case 18 -> be.setSetting(ContinuousProcessBlockEntity.KLA_PER_S,
                    Math.max(1.0e-5, Math.min(100.0,
                            be.klaPerSecond() * (decrease ? 0.5 : 2.0))));
            case 19 -> be.setSetting(ContinuousProcessBlockEntity.LIQUID_GAS_RATIO,
                    Math.max(0.05, Math.min(20.0, be.liquidGasRatio() + stepSign * 0.1)));
            case 20 -> be.setSetting(ContinuousProcessBlockEntity.ADSORBENT_MASS_KG,
                    Math.max(0.05, Math.min(100.0, be.adsorbentMassKg() + stepSign * 0.5)));
            case 21 -> be.setSetting(ContinuousProcessBlockEntity.QMAX_MOL_PER_KG,
                    Math.max(1.0e-3, Math.min(100.0,
                            be.qmaxMolPerKg() * (decrease ? 0.5 : 2.0))));
            case 22 -> be.setSetting(ContinuousProcessBlockEntity.AFFINITY_A_PA_INV,
                    Math.max(1.0e-10, Math.min(1.0,
                            be.affinityAPaInv() * (decrease ? 0.5 : 2.0))));
            case 23 -> be.setSetting(ContinuousProcessBlockEntity.AFFINITY_B_PA_INV,
                    Math.max(1.0e-10, Math.min(1.0,
                            be.affinityBPaInv() * (decrease ? 0.5 : 2.0))));
            case 24 -> be.setSetting(ContinuousProcessBlockEntity.REGEN_ENERGY_J_PER_MOL,
                    Math.max(0.0, Math.min(1.0e6,
                            be.regenerationEnergyJPerMol() + stepSign * 250.0)));
            case 25 -> be.setSetting(ContinuousProcessBlockEntity.RESIDENCE_S,
                    Math.max(0.0, Math.min(86_400.0,
                            be.roasterResidenceS() + stepSign * 30.0)));
            case 26 -> be.setSetting(ContinuousProcessBlockEntity.RATE_CONSTANT_PER_S,
                    Math.max(1.0e-6, Math.min(1.0e12,
                            be.roasterRateConstantPerS() * (decrease ? 0.5 : 2.0))));
            case 27 -> be.setSetting(ContinuousProcessBlockEntity.ACTIVATION_ENERGY_J_PER_MOL,
                    Math.max(0.0, Math.min(1.0e6,
                            be.roasterActivationEnergyJPerMol() + stepSign * 5_000.0)));
            case 28 -> be.setSetting(ContinuousProcessBlockEntity.CURRENT_A,
                    Math.max(0.0, Math.min(1.0e6, be.electrolyzerCurrentA() + stepSign * 100.0)));
            case 29 -> be.setSetting(ContinuousProcessBlockEntity.VOLTAGE_V,
                    Math.max(0.1, Math.min(100.0, be.electrolyzerVoltageV() + stepSign * 0.25)));
            case 30 -> be.setSetting(ContinuousProcessBlockEntity.FARADAIC_EFFICIENCY,
                    Math.max(0.01, Math.min(1.0,
                            be.electrolyzerFaradaicEfficiency() + stepSign * 0.05)));
            case 31 -> be.setSetting(ContinuousProcessBlockEntity.MEMBRANE_NA_FRACTION,
                    Math.max(0.0, Math.min(1.0,
                            be.electrolyzerMembraneNaFraction() + stepSign * 0.05)));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos) instanceof ContinuousProcessBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) <= 64.0;
    }
}
