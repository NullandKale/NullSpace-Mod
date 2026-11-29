package com.nullandkale.nullspace.ui.screen;

import com.nullandkale.nullspace.gameplay.start.StartDifficulty;
import com.nullandkale.nullspace.gameplay.start.StartPlanets;
import com.nullandkale.nullspace.gameplay.start.WorldStartSettings;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.components.tabs.GridLayoutTab;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.WorldOptions;

/**
 * The Start tab of Create New World: where the adventure begins, in which ship and on which planet, and how hard that choice is.
 * The difficulty is the only text: no warnings or explanations.
 */
public final class WorldStartTab extends GridLayoutTab
{
    private final Screen parent;
    private final WorldStartAccess selection;
    private final StringWidget difficulty;
    private final Button ship;
    private final CycleButton<String> planet;
    private final CycleButton<Boolean> mode;

    public WorldStartTab(Screen parent, WorldStartAccess selection)
    {
        super(Component.literal("Start"));
        this.parent = parent;
        this.selection = selection;
        var font = Minecraft.getInstance().font;
        var rows = layout.rowSpacing(5).createRowHelper(1);
        rows.addChild(new StringWidget(Component.literal("Where will your adventure begin?"), font));
        ship = Button.builder(shipLabel(), b -> Minecraft.getInstance().gui.setScreen(new StartingShipScreen(parent, selection, () ->
        {
            b.setMessage(shipLabel());
            refresh();
        }))).width(310).build();
        int start = selection.nullspace$start().crash() ? 2 : selection.nullspace$start().derelict() ? 3 : selection.nullspace$start().space() ? 1 : 0;
        rows.addChild(CycleButton.builder((Integer choice) -> Component.literal(choice == 3 ? "Aboard a derelict" : choice == 2 ? "Crash-landed" : choice == 1 ? "Aboard a ship" : "On a planet"), start).withValues(0, 1, 2, 3).create(0, 0, 310, 20, Component.literal("Start"), (button, choice) ->
        {
            var now = selection.nullspace$start();
            selection.nullspace$start(new WorldStartSettings(choice >= 1, now.ship(), choice == 2, now.multi(), now.planet(), choice == 3));
            refresh();
        }));
        rows.addChild(ship);
        planet = CycleButton.builder((String choice) -> Component.literal(StartPlanets.label(choice)), selection.nullspace$start().planet()).withValues(StartPlanets.CHOICES).create(0, 0, 310, 20, Component.literal("Planet"), (button, choice) ->
        {
            var now = selection.nullspace$start();
            selection.nullspace$start(new WorldStartSettings(now.space(), now.ship(), now.crash(), now.multi(), choice, now.derelict()));
            ensureSeedHas(choice);
            refresh();
        });
        rows.addChild(planet);
        mode = CycleButton.booleanBuilder(Component.literal("Multi-crash: everyone crashes separately"), Component.literal("Single crash: one wreck for everyone"), selection.nullspace$start().multi()).create(0, 0, 310, 20, Component.literal("Crash mode"), (button, multi) ->
        {
            var now = selection.nullspace$start();
            selection.nullspace$start(new WorldStartSettings(now.space(), now.ship(), now.crash(), multi, now.planet(), now.derelict()));
            refresh();
        });
        rows.addChild(mode);
        difficulty = new StringWidget(Component.empty(), font);
        difficulty.setWidth(310);
        rows.addChild(difficulty);
        refresh();
    }

    private Component shipLabel()
    {
        return Component.literal("Starting ship: " + ShipBlueprints.get(selection.nullspace$start().ship()).name());
    }

    /** The chart the world will have, when the seed is typed; null when it is blank (the seed is chosen at creation). */
    private GalaxyPlan.Galaxy chart()
    {
        if (!(parent instanceof CreateWorldScreen create))
            return null;
        var seed = WorldOptions.parseSeed(create.getUiState().getSeed());
        return seed.isPresent() ? GalaxyPlan.generate(seed.getAsLong()) : null;
    }

    /**
     * A planet type has to exist in the world's chart. If the seed is blank or the typed seed has none, a random seed that does is
     * chosen and shown in the seed field, so the type is guaranteed and can be reused.
     */
    private void ensureSeedHas(String choice)
    {
        if (choice.equals("random") || !(parent instanceof CreateWorldScreen create))
            return;
        var chart = chart();
        if (chart != null && StartPlanets.available(chart, choice))
            return;
        var random = new Random();
        for (int tries = 0; tries < 5000; tries++)
        {
            long seed = random.nextLong();
            if (StartPlanets.available(GalaxyPlan.generate(seed), choice))
            {
                create.getUiState().setSeed(Long.toString(seed));
                return;
            }
        }
    }

    private void refresh()
    {
        var now = selection.nullspace$start();
        ship.active = now.space();
        planet.active = now.space();
        mode.active = now.crash();
        if (!now.space())
        {
            difficulty.setMessage(Component.empty());
            return;
        }
        var level = StartDifficulty.describe(now.planet(), now.crash(), now.derelict(), chart(), StartDifficulty.shipClass(ShipBlueprints.get(now.ship()).decks()));
        difficulty.setMessage(Component.literal("Difficulty: " + level.label).withStyle(style -> style.withColor(level.color)));
    }
}
