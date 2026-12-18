package com.chemical.apparatus.multiblock;

import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockScaling;
import com.chemical.core.multiblock.MultiblockUiModel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V9-a.1 transient UI payload for the multiblock menu screen.
 *
 * <p>The server writes the current view (state, pattern metadata, ports,
 * diagnostics, pattern load report) into the controller's update tag under
 * {@link #KEY}; the client reads it back with {@link #decode(CompoundTag)}. The
 * payload is never written to the save file: {@code getUpdateTag} is the only
 * producer and {@code MultiblockNbt.write} on disk does not touch this key.</p>
 */
public final class MultiblockUiPayload
{
    /** Update-tag key carrying the transient UI compound. */
    public static final String KEY = "ui";

    private MultiblockUiPayload()
    {
    }

    /** Builds the view of a controller from its live state (server side). */
    public static MultiblockUiModel.ViewModel view(MultiblockControllerBlockEntity be)
    {
        MultiblockPattern pattern = be.activePattern();
        if (pattern == null && be.selectedPatternId() != null)
            pattern = MultiblockPatterns.pattern(be.selectedPatternId()).orElse(null);
        if (pattern == null)
            pattern = MultiblockPatterns.defaultPattern();

        int stageCount = -1;
        if (pattern != null && pattern.scaling().hasStageCount())
        {
            stageCount = pattern.scaling().stageCountFor(MultiblockScaling.DEFAULT_STAGE_COUNT,
                    pattern.shellLayerCount());
        }
        List<MultiblockDiagnostic> report = new ArrayList<>();
        for (MultiblockDiagnostic diagnostic : MultiblockPatterns.snapshot().diagnostics())
            report.add(diagnostic);

        return MultiblockUiModel.of(pattern, be.multiblockState(),
                be.selectedPatternId() == null ? null : be.selectedPatternId().toString(),
                MultiblockPatterns.patternsForController().size(),
                be.multiblockDiagnostics(), report,
                be.getContainer().getCapacity(), be.getContainer().getTotalVolume(), stageCount);
    }

    /** Update-tag payload of a controller (never saved to disk). */
    public static CompoundTag write(MultiblockControllerBlockEntity be)
    {
        return encode(view(be));
    }

    /** Encodes a view into a standalone compound tag. */
    public static CompoundTag encode(MultiblockUiModel.ViewModel view)
    {
        CompoundTag tag = new CompoundTag();
        tag.putString("state", view.state().persistedName());
        if (view.selectedPatternId() != null) tag.putString("selected", view.selectedPatternId());
        if (view.patternId() != null) tag.putString("pattern", view.patternId());
        if (view.maturity() != null) tag.putString("maturity", view.maturity());
        if (view.baseKind() != null) tag.putString("base_kind", view.baseKind());
        tag.putIntArray("span", new int[]{view.spanX(), view.spanY(), view.spanZ()});
        tag.putInt("cells", view.cells());
        tag.putInt("interior", view.interiorCount());
        tag.putInt("capacity", view.capacityMl());
        tag.putDouble("volume", view.volumeMl());
        tag.putInt("stage_count", view.stageCount());
        tag.putInt("pattern_count", view.patternCount());
        ListTag ports = new ListTag();
        for (MultiblockUiModel.PortView port : view.ports())
        {
            CompoundTag entry = new CompoundTag();
            entry.putString("name", port.name());
            entry.putString("face", port.face());
            entry.putString("direction", port.direction());
            entry.putString("type", port.type());
            ports.add(entry);
        }
        tag.put("ports", ports);
        tag.put("diagnostics", diagnostics(view.diagnostics()));
        tag.put("report", diagnostics(view.report()));
        return tag;
    }

    /** Decodes an update-tag payload; {@code null} when the tag is not a UI payload. */
    @Nullable
    public static MultiblockUiModel.ViewModel decode(@Nullable CompoundTag tag)
    {
        if (tag == null || !tag.contains("state", Tag.TAG_STRING)) return null;
        int[] span = tag.getIntArray("span");
        int spanX = span.length > 0 ? span[0] : 0;
        int spanY = span.length > 1 ? span[1] : 0;
        int spanZ = span.length > 2 ? span[2] : 0;
        List<MultiblockUiModel.PortView> ports = new ArrayList<>();
        ListTag portList = tag.getList("ports", Tag.TAG_COMPOUND);
        for (int i = 0; i < portList.size(); i++)
        {
            CompoundTag entry = portList.getCompound(i);
            ports.add(new MultiblockUiModel.PortView(entry.getString("name"), entry.getString("face"),
                    entry.getString("direction"), entry.getString("type")));
        }
        return new MultiblockUiModel.ViewModel(
                com.chemical.core.multiblock.MultiblockState.fromName(tag.getString("state")),
                emptyToNull(tag.getString("selected")),
                emptyToNull(tag.getString("pattern")),
                emptyToNull(tag.getString("maturity")),
                emptyToNull(tag.getString("base_kind")),
                spanX, spanY, spanZ,
                tag.getInt("cells"), tag.getInt("interior"),
                tag.getInt("capacity"), tag.getDouble("volume"),
                tag.getInt("stage_count"), tag.getInt("pattern_count"),
                ports, readDiagnostics(tag.getList("diagnostics", Tag.TAG_COMPOUND)),
                readDiagnostics(tag.getList("report", Tag.TAG_COMPOUND)));
    }

    private static ListTag diagnostics(List<MultiblockDiagnostic> list)
    {
        ListTag tag = new ListTag();
        for (MultiblockDiagnostic diagnostic : list)
        {
            CompoundTag entry = new CompoundTag();
            entry.putString("severity", diagnostic.severity().name().toLowerCase(Locale.ROOT));
            entry.putString("code", diagnostic.code());
            entry.putString("message", diagnostic.message());
            if (diagnostic.world() != null)
            {
                entry.putInt("x", diagnostic.world().x());
                entry.putInt("y", diagnostic.world().y());
                entry.putInt("z", diagnostic.world().z());
            }
            tag.add(entry);
        }
        return tag;
    }

    private static List<MultiblockDiagnostic> readDiagnostics(ListTag list)
    {
        List<MultiblockDiagnostic> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i++)
        {
            CompoundTag entry = list.getCompound(i);
            String code = entry.getString("code");
            if (code.isBlank()) continue;
            MultiblockDiagnostic.Severity severity;
            try
            {
                severity = MultiblockDiagnostic.Severity.valueOf(entry.getString("severity").toUpperCase(Locale.ROOT));
            }
            catch (IllegalArgumentException exception)
            {
                severity = MultiblockDiagnostic.Severity.INFO;
            }
            LocalPos world = entry.contains("x") && entry.contains("y") && entry.contains("z")
                    ? new LocalPos(entry.getInt("x"), entry.getInt("y"), entry.getInt("z")) : null;
            result.add(new MultiblockDiagnostic(severity, code, entry.getString("message"), null, world));
        }
        return result;
    }

    @Nullable
    private static String emptyToNull(String value)
    {
        return value == null || value.isEmpty() ? null : value;
    }

}
