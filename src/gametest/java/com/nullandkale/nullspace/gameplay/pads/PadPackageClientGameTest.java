package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.habs.NaturalHabs;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;

/**
 * The Pad Package on Terra in a generated world (docs/design/procedural-generation.md#pad-package), which has habs and villages; the test server's flat
 * world without structures has neither (PadPackageGameTest). Over Luna, whose sites are all habs', a package has the nearest hab that suits built with its
 * pad, and the landing wrecks the pad. On Terra packages open the generated pads outward from the spawn: a hab's pad is landed on, which wrecks it, and the
 * next package goes on to the next site, until one finds the port the game built at a village. The Luna hab's pad and the village port are photographed
 * from above.
 */
public final class PadPackageClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.generatedWorld(c, "nullspace-pad-package"))
        {
            ClientWaits.chunksRendered(world.getConnection());
            var player = world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().getUUID());

            // Over Luna: the nearest hab that suits is built with its pad.
            var orbiter = world.getServer().computeOnServer(server -> PadPackageGameTest.ship(server, "sol_luna"));
            var lunaPad = open(c, world, orbiter, player);
            var lunaHab = world.getServer().computeOnServer(server ->
            {
                if (!NaturalHabs.builds(WorldStore.level(server, lunaPad.dimension())))
                    throw new AssertionError("A generated world builds habs on Luna");
                var record = HabPads.hab(server, lunaPad.id()).orElseThrow(() -> new AssertionError("Luna's pad is a hab's: " + lunaPad.name()));
                return record.getBooleanOr("padOnly", false) ? null : WorldStore.get(server).repository().find(record.getStringOr("id", ""));
            });
            if (lunaHab == null || !lunaPad.name().startsWith("Hab "))
                throw new AssertionError("In a world with habs, a hab site's pad comes with its hab: " + lunaPad.name());
            photograph(c, world, lunaPad, "nullspace-pad-package-luna-hab-pad");
            land(world, lunaPad);

            // On Terra: site after site outward, until a village port.
            var ship = world.getServer().computeOnServer(server ->
            {
                if (PadPackages.sites(server.overworld()).stream().noneMatch(s -> !s.hab()))
                    throw new AssertionError("Terra's sites include its village regions");
                return PadPackageGameTest.ship(server, LocalSpaces.HOME);
            });
            var opened = new HashSet<String>();
            while (true)
            {
                var pad = open(c, world, ship, player);
                if (!pad.dimension().equals(Level.OVERWORLD.identifier().toString()))
                    throw new AssertionError("The search sets a course to a pad on Terra");
                if (!opened.add(pad.id()))
                    throw new AssertionError("Each package opens a pad the last did not: " + pad.name());
                var hab = world.getServer().computeOnServer(server -> HabPads.hab(server, pad.id()));
                if (hab.isPresent())
                {
                    if (hab.get().getBooleanOr("padOnly", false))
                        throw new AssertionError("In a world with habs, a hab site's pad comes with its hab: " + pad.name());
                    land(world, pad);
                    continue;
                }
                boolean port = world.getServer().computeOnServer(server ->
                {
                    var ports = WorldStore.get(server).section("villagePorts");
                    return ports.keySet().stream().map(ports::getCompoundOrEmpty).anyMatch(p -> p.getStringOr("state", "").equals("built") && p.getLongOr("computer", 0) == pad.computer().asLong());
                });
                if (!port)
                    throw new AssertionError("The last pad is a village's port, built by the game: " + pad.name());
                photograph(c, world, pad, "nullspace-pad-package-village-port");
                break;
            }
            ClientTestEvidence.passed(getClass());
        }
    }

    /** Uses a package aboard {@code ship} and waits for its search, which must set a course to a registered pad; returns the pad. */
    private static PadRegistry.Pad open(ClientGameTestContext c, TestSingleplayerContext world, CompoundTag ship, UUID player)
    {
        String id = ship.getStringOr("id", "");
        var search = world.getServer().computeOnServer(server ->
        {
            var stack = new ItemStack(PadPackages.ITEM);
            String started = PadPackages.use(server.getLevel(TravelService.SPACE), PadPackageGameTest.aboard(ship), player, stack);
            if (!stack.isEmpty())
                throw new AssertionError("The package starts a search: " + started);
            return Operations.current(server, PadPackages.SEARCH, id).orElseThrow(() -> new AssertionError("The package started no search"));
        });
        boolean[] finished = {false};
        ClientWaits.until(c, () -> finished[0], "the Pad Package's search " + search, () -> finished[0] = world.getServer().computeOnServer(server -> search.finished()));
        if (search.state() != Operation.State.DONE)
            throw new AssertionError("The search sets a course: " + search);
        var pad = world.getServer().computeOnServer(server ->
        {
            var destination = ShipDestination.selected(WorldStore.get(server).repository().find(id));
            return destination == null ? null : PadRepository.get(server).id(destination.reference());
        });
        if (pad == null)
            throw new AssertionError("The search sets a course to a registered pad: " + search);
        return pad;
    }

    /** A landing on a hab's pad, as the travel service reports it: the pad is wrecked and registered no more. */
    private static void land(TestSingleplayerContext world, PadRegistry.Pad pad)
    {
        boolean wrecked = world.getServer().computeOnServer(server ->
        {
            HabPads.landed(server, pad.id());
            return PadRepository.get(server).id(pad.id()) == null;
        });
        if (!wrecked)
            throw new AssertionError("Landing on the hab's pad wrecks it: " + pad.name());
    }

    /** Looks down on a pad from above its south-west corner, its computer and what stands beside it in view. */
    private static void photograph(ClientGameTestContext c, TestSingleplayerContext world, PadRegistry.Pad pad, String name)
    {
        var b = pad.bounds();
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            p.setGameMode(GameType.SPECTATOR);
            p.teleportTo(WorldStore.level(server, pad.dimension()), b.minX() - 12.5, b.y() + 40, b.maxZ() + 12.5, Set.of(), -135, 45, true);
        });
        ClientWaits.arrived(c, world);
        ClientWaits.rendered(c);
        c.takeScreenshot(name);
    }
}
