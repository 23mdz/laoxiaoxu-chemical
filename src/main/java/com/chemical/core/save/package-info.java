/**
 * Minecraft-free save schema and migration engine (P3.9).
 *
 * <p>Persisted block-entity state is versioned in the tag itself under
 * {@code data_version}. A {@link com.chemical.core.save.SaveSchema} declares
 * the current version, one forward migration per old version and defaults for
 * keys introduced by the current format; a
 * {@link com.chemical.core.save.MigrationRegistry} runs the chain and returns a
 * bounded {@link com.chemical.core.save.MigrationReport}. Saves written before
 * P3.9 carry no version key and are treated as version 1.</p>
 *
 * <p>The package imports no Minecraft classes on purpose: the exact same
 * migration code is exercised by plain JUnit with
 * {@link com.chemical.core.save.MapSaveData}, while the game passes an NBT
 * adapter ({@code com.chemical.blockentity.NbtSaveData}). This keeps the
 * compatibility logic reproducible headless and makes a save schema reviewable
 * without a running client.</p>
 *
 * <p>Failure policy: a future/unknown/failing migration never throws from the
 * registry. The block-entity caller applies migrations to a scratch copy and
 * commits only on success; otherwise the original tag is kept and the normal
 * defensive load path (per-field clamps, defaults) applies. Content is never
 * dropped by a failed migration.</p>
 */
package com.chemical.core.save;
