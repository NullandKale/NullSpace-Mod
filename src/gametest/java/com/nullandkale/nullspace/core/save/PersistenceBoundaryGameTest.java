package com.nullandkale.nullspace.core.save;

import com.nullandkale.nullspace.model.computer.ComputerImageCodec;
import com.nullandkale.nullspace.model.computer.ScriptLanguage;
import com.nullandkale.nullspace.model.computer.VirtualComputer;
import com.nullandkale.nullspace.model.computer.VirtualFiles;

import java.nio.file.*;
import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;

public final class PersistenceBoundaryGameTest
{
    private static void reject(GameTestHelper ctx, Runnable action, String why)
    {
        boolean failed = false;
        try
        {
            action.run();
        }
        catch (RuntimeException expected)
        {
            failed = true;
        }
        ctx.assertTrue(failed, why);
    }

    @GameTest
    public void maximumDiskAndEightJobsSurviveActualCompressedStorage(GameTestHelper ctx) throws Exception
    {
        var computer = new VirtualComputer((n, a) -> 0);
        for (String f : computer.files.files().keySet())
            computer.files.remove(f);
        String body = "\nwhile True:\n    sleep(1)\n";
        String source = "#" + "x".repeat(VirtualFiles.MAX_FILE - 1 - body.length()) + body;
        computer.files.write("/home/crew/task.py", source);
        for (int i = 0; i < 7; i++)
            computer.files.write("/home/crew/f" + i, "\u661f".repeat(VirtualFiles.MAX_FILE));
        for (int i = 0; i < 8; i++)
            computer.run("/home/crew/task.py", ScriptLanguage.Syntax.PYTHON, true);
        computer.tick(false, true);
        String image = computer.save();
        var tag = new CompoundTag();
        tag.put("image", ComputerImageCodec.encode(image));
        Path file = WorldStore.get(ctx.getLevel().getServer()).directory.resolve("maximum-computer-test.nbt");
        WorldStore.write(file, tag);
        var restored = new VirtualComputer((n, a) -> 0);
        restored.restore(ComputerImageCodec.decode(WorldStore.read(file).get("image")));
        ctx.assertTrue(computer.files.files().equals(restored.files.files()) && restored.processes.size() == 8, "Complete multi-byte disk and detached jobs survive the real NBT boundary");
        Files.delete(file);
        ctx.succeed();
    }

    @GameTest
    public void legacyWriteUtfBoundaryAndByteEnvelopeAreDistinct(GameTestHelper ctx) throws Exception
    {
        var file = WorldStore.get(ctx.getLevel().getServer()).directory.resolve("utf-boundary.nbt");
        try
        {
            var tag = new CompoundTag();
            tag.putString("legacy", "x".repeat(65535));
            WorldStore.write(file, tag);
            ctx.assertTrue(tag.equals(WorldStore.read(file)), "Maximum legacy modified UTF string survives");
            var tooLarge = new CompoundTag();
            tooLarge.putString("legacy", "\u661f".repeat(21846));
            reject(ctx, () -> WorldStore.write(file, tooLarge), "Modified UTF byte count matters, not Java length");
            ctx.assertTrue(tag.equals(WorldStore.read(file)), "Failed multibyte legacy write preserves previous data");
            tag.put("image", ComputerImageCodec.encode("\u661f".repeat(65536)));
            WorldStore.write(file, tag);
            ctx.assertTrue(tag.equals(WorldStore.read(file)), "Byte images cross the old string ceiling losslessly");
        }
        finally
        {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        }
        ctx.succeed();
    }

    @GameTest
    public void nativeStringFallbackCannotReplaceTheLastGoodSave(GameTestHelper ctx) throws Exception
    {
        Path file = WorldStore.get(ctx.getLevel().getServer()).directory.resolve("strict-writer-test.nbt");
        var good = new CompoundTag();
        good.putString("precious", "keep");
        WorldStore.write(file, good);
        var invalid = good.copy();
        invalid.putString("oversized", "x".repeat(65536));
        reject(ctx, () -> WorldStore.write(file, invalid), "Reject silent native writeUTF fallback");
        ctx.assertTrue(good.equals(WorldStore.read(file)), "The last good file remains intact");
        Files.delete(file);
        Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        ctx.succeed();
    }

}
