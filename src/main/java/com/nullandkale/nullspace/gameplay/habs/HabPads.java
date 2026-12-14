package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.machine.PadComputerBlock;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.pads.BuildPreviews;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.start.CrashSites;

import java.io.IOException;
import java.util.*;
import java.util.function.IntBinaryOperator;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * A hab's landing pad (docs/design/procedural-generation.md#pad-package): a 32 by 32 floor in a cobblestone ring, built with the hab beside it on the side
 * nearest its entrance, level with the highest ground under it, with a Pad Computer on the ring, and registered when the hab is built. It lies outside the hab's own bounds,
 * so a ship on it is never inside the hab. The first ship to land on it wrecks it as a crash wrecks its pad: a third of the ring blown away, the computer
 * broken, craters round it (the hab spared), and the pad no longer registered. To land there again a player mends the ring and replaces the computer, from the
 * repair kit the site keeps: a chest in the hab's entry hall, or on the ring beside the computer where there is no hab (playtest, December 12).
 */
public final class HabPads
{
    /** The pad's floor is this square; its ring is one block wider all round. */
    public static final int SIDE = 32;
    /** The gap between the hab's bounds and the pad's ring. */
    private static final int GAP = 3;
    /** The cobblestone in a pad's repair kit: the whole ring, more than any wreck takes. */
    public static final int KIT_COBBLESTONE = 4 * (SIDE + 1);
    /** The point a hab's plan marks for its pad's repair kit, in the entry hall. */
    public static final String KIT_POINT = "pad_kit";
    /** Air cleared over the pad, as over a crash site: a ship is at most 32 tall. */
    private static final int CLEAR = 40;

    /** Where a hab's pad goes: its floor, and the computer on the west side of its ring. */
    public record Place(PadScanner.Pad pad, BlockPos computer)
    {
        CrashSites.Site site(String planet)
        {
            return new CrashSites.Site(planet, pad.minX(), pad.minZ(), pad.y(), true);
        }

        /** Where a site with no hab keeps its pad's repair kit: on the ring beside the computer, where the landing's blasts never reach. */
        public BlockPos kitBeside()
        {
            return computer.north();
        }

        boolean column(int x, int z)
        {
            return x >= pad.minX() - 1 && x <= pad.maxX() + 1 && z >= pad.minZ() - 1 && z <= pad.maxZ() + 1;
        }
    }

    /**
     * The pad of a hab whose blocks span {@code min} to {@code max}, whose entrance is centred on {@code entranceX}, {@code entranceZ}: beside the edge of the
     * hab nearest the entrance, centred on the entrance along it, outside the hab's box so a ship on it is never inside the hab. Its floor is level with the
     * highest ground or water under its ring ({@code surface} gives a column's top block), so it stands on stone where the ground falls away and is never sunk
     * in a pit.
     */
    public static Place place(BlockPos min, BlockPos max, int entranceX, int entranceZ, IntBinaryOperator surface)
    {
        int west = entranceX - min.getX(), east = max.getX() - entranceX, north = entranceZ - min.getZ(), south = max.getZ() - entranceZ;
        int nearest = Math.min(Math.min(west, east), Math.min(north, south));
        int ringX, ringZ;
        if (nearest == west)
        {
            ringX = min.getX() - GAP - (SIDE + 2);
            ringZ = entranceZ - (SIDE + 2) / 2;
        }
        else if (nearest == east)
        {
            ringX = max.getX() + GAP + 1;
            ringZ = entranceZ - (SIDE + 2) / 2;
        }
        else if (nearest == north)
        {
            ringX = entranceX - (SIDE + 2) / 2;
            ringZ = min.getZ() - GAP - (SIDE + 2);
        }
        else
        {
            ringX = entranceX - (SIDE + 2) / 2;
            ringZ = max.getZ() + GAP + 1;
        }
        // The ground is read every third column and on the ring's far edges: a generator's height is no cheap call, and a hill between samples is cleared.
        int y = Integer.MIN_VALUE, last = SIDE + 1;
        for (int i = 0; i <= last; i = i == last ? last + 1 : Math.min(i + 3, last))
            for (int j = 0; j <= last; j = j == last ? last + 1 : Math.min(j + 3, last))
                y = Math.max(y, surface.applyAsInt(ringX + i, ringZ + j));
        var pad = new PadScanner.Pad(ringX + 1, ringX + SIDE, y, ringZ + 1, ringZ + SIDE);
        return new Place(pad, new BlockPos(ringX, y + 1, ringZ + 1 + SIDE / 2));
    }

    /**
     * The blocks of the pad, added to a hab's build: stone down to the ground where the ground is lower, the ring and floor, clear air above, and the
     * computer facing the floor. {@code floor} gives the ground's height at a column. With {@code kitBeside}, the chest of its repair kit stands on the ring
     * beside the computer: a site with no hab has no entry hall to keep it in.
     */
    public static void blocks(Place place, IntBinaryOperator floor, Map<BlockPos, BlockState> into, boolean kitBeside)
    {
        var pad = place.pad();
        for (int x = pad.minX() - 1; x <= pad.maxX() + 1; x++)
            for (int z = pad.minZ() - 1; z <= pad.maxZ() + 1; z++)
            {
                boolean ring = x < pad.minX() || x > pad.maxX() || z < pad.minZ() || z > pad.maxZ();
                for (int y = floor.applyAsInt(x, z); y < pad.y(); y++)
                    into.put(new BlockPos(x, y, z), Blocks.STONE.defaultBlockState());
                into.put(new BlockPos(x, pad.y(), z), (ring ? Blocks.COBBLESTONE : Blocks.DIRT).defaultBlockState());
                for (int y = pad.y() + 1; y <= pad.y() + CLEAR; y++)
                    into.put(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
            }
        into.put(place.computer(), PadComputers.BLOCK.defaultBlockState().setValue(PadComputerBlock.FACING, Direction.WEST));
        if (kitBeside)
            into.put(place.kitBeside(), Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.EAST));
    }

    /**
     * Fills the chest of a pad's repair kit at {@code at} and keeps its place in the site's record: cobblestone for the whole ring and a Pad Computer, so a crew
     * that wrecked the pad on landing mends it with nothing of its own (playtest, December 12). Filled once, when the site is built.
     */
    public static void stockKit(ServerLevel level, BlockPos at, CompoundTag record)
    {
        if (!(level.getBlockEntity(at) instanceof Container kit))
        {
            NullSpace.LOGGER.warn("No chest for the pad's repair kit at {}", at);
            return;
        }
        kit.clearContent();
        int slot = 0;
        for (int left = KIT_COBBLESTONE; left > 0; left -= Items.COBBLESTONE.getDefaultMaxStackSize())
            kit.setItem(slot++, new ItemStack(Items.COBBLESTONE, Math.min(left, Items.COBBLESTONE.getDefaultMaxStackSize())));
        kit.setItem(slot, new ItemStack(PadComputers.BLOCK));
        kit.setChanged();
        record.putLong("padKit", at.asLong());
    }

    /** Whether a column is the pad's or its ring's, which the hab's terrain cover leaves alone. */
    public static boolean column(Place place, int x, int z)
    {
        return place != null && place.column(x, z);
    }

    /** Registers a built hab's pad and keeps its id in the hab's record; a pad that cannot be registered is logged and left unregistered. */
    public static void register(ServerLevel level, CompoundTag record, Place place)
    {
        if (place == null || record.contains("pad"))
            return;
        var pad = place.pad();
        var taken = PadRegistry.read(level.getServer()).stream().map(p -> p.name().toLowerCase(Locale.ROOT)).toList();
        // A site given only its pad has no hab to name it after.
        String prefix = record.getBooleanOr("padOnly", false) ? "Landing " : "Hab ";
        String name = prefix + (pad.minX() + SIDE / 2) + " " + (pad.minZ() + SIDE / 2);
        for (int suffix = 2; taken.contains(name.toLowerCase(Locale.ROOT)); suffix++)
            name = prefix + (pad.minX() + SIDE / 2) + " " + (pad.minZ() + SIDE / 2) + " " + suffix;
        try
        {
            String result = PadComputers.register(level, place.computer(), pad, name, false);
            if (!result.startsWith("Registered"))
            {
                NullSpace.LOGGER.warn("Hab pad at {} not registered: {}", place.computer(), result);
                return;
            }
        }
        catch (IOException error)
        {
            NullSpace.LOGGER.error("Hab pad at {} not registered", place.computer(), error);
            return;
        }
        var registered = PadRegistry.read(level.getServer()).stream().filter(p -> p.dimension().equals(level.dimension().identifier().toString()) && p.computer().equals(place.computer())).findFirst();
        registered.ifPresent(p -> record.putString("pad", p.id()));
        WorldStore.get(level.getServer()).requestSave();
    }

    /** The record of the hab whose pad this is, if it is a hab's. */
    public static Optional<CompoundTag> hab(MinecraftServer server, String padId)
    {
        var records = WorldStore.get(server).section(NaturalHabs.SECTION);
        for (var key : records.keySet())
        {
            var record = records.getCompoundOrEmpty(key);
            if (record.getStringOr("pad", "").equals(padId))
                return Optional.of(record);
        }
        return Optional.empty();
    }

    /**
     * A ship has landed on a pad: a hab's pad is wrecked as a crash wrecks its pad, with the ship on its floor and the hab beside it spared, and is registered
     * no more. A hab site's pad built without its hab (NaturalHabs.consider) is wrecked the same way. Any other pad is left alone.
     */
    public static void landed(MinecraftServer server, String padId)
    {
        var record = hab(server, padId);
        var pad = PadRepository.get(server).id(padId);
        if (record.isEmpty() || pad == null)
            return;
        var level = WorldStore.level(server, pad.dimension());
        if (level == null)
            return;
        var place = new Place(pad.bounds(), pad.computer());
        var site = place.site(record.get().getStringOr("dimension", ""));
        long seed = level.getSeed() ^ pad.computer().asLong();
        CrashSites.wreckRing(level, site, pad.computer(), seed);
        AABB hab = null;
        if (record.get().contains("min") && !record.get().getBooleanOr("padOnly", false))
        {
            var min = WorldStore.pos(record.get(), "min");
            var max = WorldStore.pos(record.get(), "max");
            hab = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
        }
        CrashSites.explode(level, site, seed, hab);
        try
        {
            var pads = new ArrayList<>(PadRepository.get(server).all());
            pads.removeIf(p -> p.id().equals(padId));
            PadRepository.get(server).replace(pads);
            PadRegistry.reconcileHeights(level);
            BuildPreviews.registrationsChanged(level);
        }
        catch (IOException error)
        {
            NullSpace.LOGGER.error("Wrecked hab pad {} could not be unregistered", padId, error);
        }
        record.get().putBoolean("padWrecked", true);
        WorldStore.get(server).requestSave();
        NullSpace.LOGGER.info("Landing wrecked hab pad {} at {}", pad.name(), pad.computer());
    }

    private HabPads()
    {
    }
}
