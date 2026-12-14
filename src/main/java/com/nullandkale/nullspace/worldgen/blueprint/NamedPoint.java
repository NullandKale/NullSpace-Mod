package com.nullandkale.nullspace.worldgen.blueprint;

import net.minecraft.core.BlockPos;

/**
 * A named spot in a generated build, such as a room's loot chest ({@code roomloot}) or a crew member's place, with
 * an optional argument. Positions are relative to the build's origin.
 */
public record NamedPoint(BlockPos pos, String name, String argument)
{}
