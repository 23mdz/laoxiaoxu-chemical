"""1.2.1: fix "cannot place pipes against the pump" and audit click consumers.

- PumpBlock / FormulaBlock used to consume every right click, so a BlockItem
  (pipe, vessel, mantle, ...) held in hand could never be placed against them.
  They now yield to block items and only toggle/open on bare hand or tools.
- The pump model grows brass pipe sockets on every casing face, so pipes that
  connect on any side also look connected (Create-style).
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src" / "main" / "java" / "com" / "chemical"


def patch_pump() -> None:
    p = SRC / "block" / "PumpBlock.java"
    t = p.read_text(encoding="utf-8")
    if "shouldToggle" in t:
        print("PumpBlock already patched")
        return
    anchor = "    @Override\n    public InteractionResult use("
    idx = t.index(anchor)
    end = t.index("\n    }", idx) + len("\n    }")
    new_use = '''    /**
     * True when a right click should toggle the mode. A held block item must
     * pass through, otherwise the player could never place a pipe against the
     * pump (vanilla placement only happens when the block use is not consumed).
     */
    public static boolean shouldToggle(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldToggle(player.getItemInHand(hand)))
            return InteractionResult.PASS;
        if (!level.isClientSide)
        {
            boolean nowExtract = !state.getValue(EXTRACT);
            level.setBlock(pos, state.setValue(EXTRACT, nowExtract), 3);
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    nowExtract ? "chemical.msg.pump_extract" : "chemical.msg.pump_insert"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }'''
    t = t[:idx] + new_use + t[end:]
    p.write_text(t, encoding="utf-8")
    print("PumpBlock.use yields to block items")

    p = SRC / "block" / "FormulaBlock.java"
    t = p.read_text(encoding="utf-8")
    if "shouldOpen" in t:
        print("FormulaBlock already patched")
        return
    anchor = "    @Override\n    public InteractionResult use("
    idx = t.index(anchor)
    end = t.index("\n    }", idx) + len("\n    }")
    body = t[idx:end]
    new_body = body.replace(
        "    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)\n    {",
        '''    /** Block items (pipes, vessels, ...) must be placeable against the dispenser. */
    public static boolean shouldOpen(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldOpen(player.getItemInHand(hand)))
            return InteractionResult.PASS;''')
    t = t[:idx] + new_body + t[end:]
    p.write_text(t, encoding="utf-8")
    print("FormulaBlock.use yields to block items")


def patch_pump_model() -> None:
    p = ROOT / "art" / "gen_block_models.py"
    t = p.read_text(encoding="utf-8")
    if "pump_socket" in t:
        print("pump sockets already present")
        return
    old = '''                cube_element(2, 2, 2, 14, 14, 14, "casing"),
                cube_element(3, 3, 0, 13, 13, 2, "brass"),
                cube_element(6, 6, 0, 10, 10, 3, "nozzle"),
                cube_element(6, 14, 6, 10, 16, 10, "brass"),'''
    new = '''                cube_element(2, 2, 2, 14, 14, 14, "casing"),
                # front nozzle (FACE-oriented): brass plate + mode-coloured tip
                cube_element(3, 3, 0, 13, 13, 2, "brass"),
                cube_element(6, 6, 0, 10, 10, 3, "nozzle"),
                # pipe sockets on every other casing face (pump_socket)
                cube_element(3, 3, 14, 13, 13, 16, "brass"),
                cube_element(0, 3, 3, 2, 13, 13, "brass"),
                cube_element(14, 3, 3, 16, 13, 13, "brass"),
                cube_element(3, 0, 3, 13, 2, 13, "brass"),
                cube_element(6, 14, 6, 10, 16, 10, "brass"),'''
    assert old in t, "pump model anchor not found"
    t = t.replace(old, new)
    p.write_text(t, encoding="utf-8")
    print("pump model: sockets added on all faces")


if __name__ == "__main__":
    patch_pump()
    patch_pump_model()
