package com.nullandkale.nullspace.gameplay.scene;

import com.nullandkale.nullspace.model.air.Atmosphere;

import java.util.*;

import net.minecraft.nbt.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SceneVolumesTest
{
    @Test
    void selfContainedVolumesReuseArraysAndRejectMalformedData()
    {
        var cache = new SceneVolumes.Cache(2);
        var first = packet("a", 1, 8);
        var expanded = cache.expand(first);
        var a = (CompoundTag) expanded.getListOrEmpty("subjects").getFirst();
        var again = (CompoundTag) cache.expand(packet("a", 1, 8)).getListOrEmpty("subjects").getFirst();
        assertTrue(a.get("blocks") == again.get("blocks") && a.get("light") == again.get("light") && cache.reused() == 1, "Unchanged revisions must share decoded arrays across frame channels");
        assertTrue(!((CompoundTag) first.getListOrEmpty("subjects").getFirst()).contains("blocks"), "Client expansion must not mutate a received packet");
        var latest = (CompoundTag) cache.expand(packet("a", 2, 19)).getListOrEmpty("subjects").getFirst();
        cache.expand(packet("a", 1, 8));
        var newest = (CompoundTag) cache.expand(packet("a", 2, 19)).getListOrEmpty("subjects").getFirst();
        assertTrue(latest.get("blocks") == newest.get("blocks") && newest.getIntArray("blocks").orElseThrow()[0] == 19, "Late frames must not replace a newer cached revision");
        cache.expand(packet("b", 1, 7));
        cache.expand(packet("c", 1, 3));
        assertTrue(cache.size() == 2, "Decoded geometry cache must stay bounded");
        var malformed = packet("bad", 1, 4);
        ((CompoundTag) malformed.getListOrEmpty("subjects").getFirst()).getCompoundOrEmpty("geometry").putByteArray("lightPacked", new byte[]{0, 16});
        boolean rejected = false;
        try
        {
            cache.expand(malformed);
        }
        catch (IllegalArgumentException expected)
        {
            rejected = true;
        }
        assertTrue(rejected, "Invalid light payload must be rejected");
        var tooMany = new CompoundTag();
        var subjects = new ListTag();
        for (int i = 0; i <= SceneService.MAX_SUBJECTS; i++)
            subjects.add(new CompoundTag());
        tooMany.put("subjects", subjects);
        rejected = false;
        try
        {
            cache.expand(tooMany);
        }
        catch (IllegalArgumentException expected)
        {
            rejected = true;
        }
        assertTrue(rejected, "Oversized subject lists must be rejected");
        int[] unique = new int[Atmosphere.CELLS];
        for (int i = 0; i < unique.length; i++)
            unique[i] = i;
        var fallback = SceneVolumes.geometry(SceneVolumes.blocks(unique), new byte[Atmosphere.CELLS]);
        assertTrue(fallback.contains("raw") && Arrays.equals(unique, SceneVolumes.decode(fallback).getIntArray("blocks").orElseThrow()), "Incompressible palettes must use a lossless bounded raw fallback");
        cache.clear();
        assertTrue(cache.size() == 0 && cache.decoded() == 0 && cache.reused() == 0, "Disconnect clears arrays and counters");

    }

    private static CompoundTag packet(String id, long revision, int state)
    {
        int[] blocks = new int[Atmosphere.CELLS];
        Arrays.fill(blocks, state);
        var subject = new CompoundTag();
        subject.putString("id", "test");
        subject.putString("geometryId", id);
        subject.putLong("geometryRevision", revision);
        subject.put("geometry", SceneVolumes.geometry(SceneVolumes.blocks(blocks), new byte[Atmosphere.CELLS]));
        var subjects = new ListTag();
        subjects.add(subject);
        var scene = new CompoundTag();
        scene.put("subjects", subjects);
        return scene;
    }
}
