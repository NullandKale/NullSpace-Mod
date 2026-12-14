package com.nullandkale.nullspace.worldgen.encounters;

import com.nullandkale.nullspace.worldgen.blueprint.NamedPoint;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

/**
 * The named spots of a generated site, saved with the site ({@code sitePoints}) so stocking and crew, which happen
 * later, use the spots the generator marked instead of guessing.
 */
public final class SitePoints
{
    public static void write(CompoundTag site, List<NamedPoint> points)
    {
        var list = new ListTag();
        for (var point : points)
        {
            var tag = new CompoundTag();
            tag.putLong("pos", point.pos().asLong());
            tag.putString("name", point.name());
            tag.putString("argument", point.argument());
            list.add(tag);
        }
        site.put("sitePoints", list);
    }

    public static List<NamedPoint> read(CompoundTag site)
    {
        var points = new ArrayList<NamedPoint>();
        for (var entry : site.getListOrEmpty("sitePoints"))
        {
            var tag = (CompoundTag) entry;
            points.add(new NamedPoint(BlockPos.of(tag.getLongOr("pos", 0)), tag.getStringOr("name", ""), tag.getStringOr("argument", "")));
        }
        return points;
    }

    private SitePoints()
    {
    }
}
