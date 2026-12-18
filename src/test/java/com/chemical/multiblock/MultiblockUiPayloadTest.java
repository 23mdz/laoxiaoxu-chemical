package com.chemical.multiblock;

import com.chemical.apparatus.multiblock.MultiblockUiPayload;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.multiblock.MultiblockUiModel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V9-a.1 screen data path: the server builds a view (pattern metadata, ports,
 * diagnostics, load report), the update-tag payload encodes it with NBT and
 * the client screen decodes the same view. The payload must survive the round
 * trip and degrade safely on malformed tags.
 */
class MultiblockUiPayloadTest
{
    @Test
    void viewRoundTripsThroughTheUpdateTagPayload()
    {
        MultiblockPattern pattern = MultiblockTestSupport.small();
        List<MultiblockDiagnostic> diagnostics = List.of(
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.ERROR, "MISSING_BLOCK",
                        "expected minecraft:iron_block, found air", null, new LocalPos(2, 3, 4)),
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.WARNING, "CAPACITY_CLAMPED",
                        "capacity kept above the scaled value", null, null));
        List<MultiblockDiagnostic> report = List.of(
                new MultiblockDiagnostic(MultiblockDiagnostic.Severity.WARNING, "PATTERN_STALE",
                        "keeping the last working definition", null, null));
        MultiblockUiModel.ViewModel view = MultiblockUiModel.of(pattern, MultiblockState.BROKEN,
                "test:small", 2, diagnostics, report, 5_000, 42.5, -1);

        CompoundTag tag = MultiblockUiPayload.encode(view);
        assertEquals("broken", tag.getString("state"));
        assertEquals("test:small", tag.getString("pattern"));
        assertEquals("EXPERIMENTAL", tag.getString("maturity"));
        assertEquals(2, tag.getList("ports", Tag.TAG_COMPOUND).size());
        assertEquals(2, tag.getList("diagnostics", Tag.TAG_COMPOUND).size());

        MultiblockUiModel.ViewModel decoded = MultiblockUiPayload.decode(tag);
        assertNotNull(decoded);
        assertEquals(view, decoded);
        assertEquals(MultiblockState.BROKEN, decoded.state());
        assertEquals(new LocalPos(2, 3, 4), decoded.diagnostics().get(0).world());
        assertEquals(MultiblockDiagnostic.Severity.ERROR, decoded.diagnostics().get(0).severity());
        assertEquals("CAPACITY_CLAMPED", decoded.diagnostics().get(1).code());
        assertEquals("PATTERN_STALE", decoded.report().get(0).code());
    }

    @Test
    void missingIdsAndNullsRoundTripAsAbsent()
    {
        MultiblockUiModel.ViewModel view = MultiblockUiModel.of(null, MultiblockState.IDLE, null, 0,
                List.of(), List.of(), 0, 0.0, -1);
        CompoundTag tag = MultiblockUiPayload.encode(view);
        assertFalse(tag.contains("pattern"));
        assertFalse(tag.contains("selected"));
        assertFalse(tag.contains("maturity"));
        assertFalse(tag.contains("base_kind"));
        MultiblockUiModel.ViewModel decoded = MultiblockUiPayload.decode(tag);
        assertNotNull(decoded);
        assertEquals(view, decoded);
        assertNull(decoded.patternId());
        assertNull(decoded.selectedPatternId());
        assertEquals(0, decoded.patternCount());
        assertTrue(decoded.ports().isEmpty());
    }

    @Test
    void malformedOrMissingPayloadsDecodeSafely()
    {
        assertNull(MultiblockUiPayload.decode(null));
        assertNull(MultiblockUiPayload.decode(new CompoundTag()), "a tag without state is not a UI payload");

        CompoundTag tag = new CompoundTag();
        tag.putString("state", "unloaded");
        tag.putString("selected", "chemical:large_reactor");
        tag.putIntArray("span", new int[]{5, 5, 6});
        tag.putInt("cells", 150);
        tag.putInt("interior", 27);
        tag.putInt("capacity", 17_500);
        tag.putDouble("volume", 12.5);
        tag.putInt("stage_count", -1);
        tag.putInt("pattern_count", 2);
        ListTag diagnostics = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("code", "MISSING_BLOCK");
        entry.putString("severity", "not-a-severity");
        entry.putString("message", "message");
        entry.putInt("x", 1);
        entry.putInt("y", 2);
        entry.putInt("z", 3);
        diagnostics.add(entry);
        CompoundTag noCode = new CompoundTag();
        noCode.putString("code", "");
        diagnostics.add(noCode);
        tag.put("diagnostics", diagnostics);

        MultiblockUiModel.ViewModel decoded = MultiblockUiPayload.decode(tag);
        assertNotNull(decoded);
        assertEquals(MultiblockState.UNLOADED, decoded.state());
        assertEquals("chemical:large_reactor", decoded.selectedPatternId());
        assertNull(decoded.patternId());
        assertEquals(5, decoded.spanX());
        assertEquals(5, decoded.spanY());
        assertEquals(6, decoded.spanZ());
        assertEquals(150, decoded.cells());
        assertEquals(27, decoded.interiorCount());
        assertEquals(17_500, decoded.capacityMl());
        assertEquals(12.5, decoded.volumeMl());
        assertEquals(2, decoded.patternCount());
        assertEquals(1, decoded.diagnostics().size(), "entries without a code are ignored");
        assertEquals(MultiblockDiagnostic.Severity.INFO, decoded.diagnostics().get(0).severity());
        assertEquals(new LocalPos(1, 2, 3), decoded.diagnostics().get(0).world());
        assertTrue(decoded.ports().isEmpty());
        assertTrue(decoded.report().isEmpty());
    }

}
