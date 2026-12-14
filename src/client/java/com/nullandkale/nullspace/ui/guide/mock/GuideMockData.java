package com.nullandkale.nullspace.ui.guide.mock;

import java.util.*;

/**
 * Sample content for the guide mock (docs/design/field-guide.md). The fact lines come from the design documents. The owner's prose is not
 * written here: an entry or how-to that has a slot for it shows the slot, marked, so the layout can be judged with it.
 * <p>
 * Text may hold links: {@code {entry:generator}} is the entry's icon and name, {@code {howto:build_pad}} is the how-to's title and
 * {@code {item:minecraft:dirt}} is a bare icon.
 */
public final class GuideMockData
{
    public enum Start
    {
        CRASH("Crash start"), SHIP("Ship start"), VANILLA("Vanilla start");

        final String label;

        Start(String label)
        {
            this.label = label;
        }
    }

    public enum Progress
    {
        NEW, PARTWAY, DONE
    }

    /** One block or item of an entry. {@code found} says where it comes from when it is not crafted. */
    record Variant(String item, String found)
    {}

    record Entry(String id, String name, String category, List<Variant> variants, List<String> facts, boolean words, String broken, String brokenText, List<String> usedIn)
    {}

    record HowTo(String id, String stage, String title, List<String> needs, List<String> steps, boolean words, List<String> next)
    {}

    record Step(String text, String howTo)
    {}

    record Stage(String id, String title)
    {}

    static final List<Stage> STAGES = List.of(new Stage("start", "The start"), new Stage("sustain", "Sustain"), new Stage("explore", "Explore"), new Stage("build", "Build"), new Stage("bosses", "Bosses"), new Stage("multiplayer", "Multiplayer"), new Stage("computers", "Computers"));

    /** The stages the starter guide walks through; multiplayer and computers are reference only. */
    static final int STARTER_STAGES = 5;

    static final List<String> CATEGORIES = List.of("Ship", "Pads", "Suit", "Crafting", "Farms", "Bases", "Found");

    static final List<Entry> ENTRIES = new ArrayList<>();
    static final List<HowTo> HOW_TOS = new ArrayList<>();

    private static Variant v(String item)
    {
        return new Variant("nullspace:" + item, null);
    }

    private static Variant found(String item, String where)
    {
        return new Variant("nullspace:" + item, where);
    }

    private static void entry(String category, String id, String name, List<Variant> variants, List<String> facts, boolean words, String broken, String brokenText, List<String> usedIn)
    {
        ENTRIES.add(new Entry(id, name, category, variants, facts, words, broken, brokenText, usedIn));
    }

    /** An entry the mock shows only by its recipe. */
    private static void plain(String category, String... items)
    {
        var variants = Arrays.stream(items).map(GuideMockData::v).toList();
        entry(category, items[0], null, variants, List.of(), false, null, null, List.of());
    }

    private static void howTo(String stage, String id, String title)
    {
        HOW_TOS.add(new HowTo(id, stage, title, List.of(), List.of(), false, List.of()));
    }

    static
    {
        entry("Ship", "ship_computer", null, List.of(v("ship_computer")), List.of("Flies the ship. A ship has exactly one.", "Tells you what is wrong with the ship, and what a trip will cost."), false, null, null, List.of("build_first_ship", "launch_land", "travel_planet"));
        entry("Ship", "generator", null, List.of(v("generator")), List.of("Burns fuel to power the ship.", "Takes any fuel a furnace takes.", "Powers the controls, air, doors, cameras and engines. The engines draw their fuel from it too."), true, "nullspace:broken_generator", "is what a crash leaves behind. Break it and put a new one in its place.", List.of("build_first_ship", "power_ship"));
        plain("Ship", "engine");
        plain("Ship", "battery");
        plain("Ship", "air_supply");
        plain("Ship", "door_panel");
        plain("Ship", "docking_base");
        plain("Ship", "local_scanner");
        plain("Ship", "camera");
        plain("Ship", "monitor");
        plain("Ship", "computer_terminal", "computer_base");
        plain("Ship", "weapon");

        entry("Pads", "pad_computer", null, List.of(v("pad_computer")), List.of("Stands on a landing pad's cobblestone ring and registers the pad.", "Calls a stored ship back to its pad."), false, "nullspace:broken_pad_computer", "stands at every crash site. Break it and put a new one in its place.", List.of("build_pad", "store_recall"));
        plain("Pads", "ship_beacon");
        plain("Pads", "ship_title");
        entry("Pads", "pad_package", null, List.of(found("pad_package", "In derelicts.")), List.of("Lands a ship at the nearest free generated pad."), false, null, null, List.of());

        entry("Suit", "space_suit", "Space Suit", List.of(v("space_chestplate"), v("space_helmet"), v("space_leggings"), v("space_boots")), List.of("Wear all four pieces to go outside where there is no air.", "The suit breathes from an Air Canister."), true, null, null, List.of("go_outside"));
        plain("Suit", "armored_space_chestplate", "armored_space_helmet", "armored_space_leggings", "armored_space_boots");
        plain("Suit", "beacon_helmet");
        entry("Suit", "air_canister", null, List.of(v("air_canister")), List.of("Suit air away from the ship: 2 minutes when full.", "Fill it by leaving it in a powered Air Supply for 30 seconds."), false, null, null, List.of("go_outside"));

        plain("Crafting", "circuit_board");
        plain("Crafting", "machine_casing");
        entry("Crafting", "system_upgrades", "System Upgrades", List.of(v("system_upgrade"), v("advanced_system_upgrade"), v("exotic_system_upgrade")), List.of("Install in an Engine, Generator, Battery or Scanner.", "One, two or three modules make Tier I, II or III."), false, null, null, List.of("power_ship"));
        plain("Crafting", "charcoal_block");

        entry("Farms", "tree_farm", null, List.of(v("tree_farm"), v("drone")), List.of("Sends drones to fell the trees around it, and keeps what they bring back."), false, null, null, List.of("tree_farm"));
        plain("Farms", "drone_bay");
        plain("Farms", "mining_laser");
        plain("Farms", "repair_bay");
        plain("Farms", "salvage_turret", "turret_head", "turret_gun");
        plain("Farms", "synth");

        plain("Bases", "station_core");
        plain("Bases", "station_module");
        plain("Bases", "warp_core");
        entry("Bases", "golden_apple_tree", "Golden Apple Tree", List.of(found("golden_apple_sapling", "On the deepest floor of a hab."), found("enchanted_golden_apple_sapling", null)), List.of("Grows golden apples while you are away.", "Gives free air to a hab."), false, null, null, List.of("make_hab"));

        entry("Found", "green_gem", null, List.of(found("green_gem", "In small geodes on the surface of airless planets."), found("green_gem_cluster", "Grows in green gem geodes."), v("green_gem_block")), List.of("Farms and the Repair Bay take green gems to build.", "The Ship Beacon takes blocks of green gem as payment."), true, null, null, List.of("find_gems", "buy_ship"));
        entry("Found", "green_fluid", "Green Fluid", List.of(found("green_fluid_bucket", "Fills green gem geodes.")), List.of("Flows like water, and hurts whatever is in it."), false, null, null, List.of("find_gems"));
        entry("Found", "rustwood", "Rustwood", List.of(found("rustwood_log", "Desert planets."), found("rustwood_leaves", "Desert planets."), found("rustwood_sapling", "From Rustwood leaves."), found("rust_berry_bush", "Desert planets, in patches."), found("rust_berries", "From Rust Berry Bushes."), found("rust_bramble", "Desert planets.")), List.of("An acacia with rust-red leaves.", "Rust Berries are food."), true, null, null, List.of("find_food"));
        entry("Found", "frostpine", "Frostpine", List.of(found("frostpine_log", "Ice planets."), found("frostpine_leaves", "Ice planets."), found("frostpine_sapling", "From Frostpine leaves."), found("frost_berry_bush", "Ice planets, in patches."), found("frost_berries", "From Frost Berry Bushes."), found("frost_fern", "Ice planets.")), List.of("Frost Berries are food."), false, null, null, List.of("find_food"));
        entry("Found", "cinder_fungus", null, List.of(found("cinder_fungus", "Lava planets, on basalt."), found("cinder_stem", "Lava planets."), found("cinder_wart_block", "Lava planets."), found("cinder_roots", "Lava planets."), found("ember_cap", "Lava planets."), found("ash_cap", "Lava planets.")), List.of(), false, null, null, List.of("find_food"));
        entry("Found", "ghostbirch", "Ghostbirch", List.of(found("ghostbirch_log", "Barren planets."), found("ghostbirch_leaves", "Barren planets."), found("ghostbirch_sapling", "From Ghostbirch leaves."), found("dusk_berry_bush", "Barren planets, in patches."), found("dusk_berries", "From Dusk Berry Bushes."), found("dusk_grass", "Barren planets.")), List.of("Dusk Berries are food."), false, null, null, List.of("find_food"));
        entry("Found", "blightwood", "Blightwood", List.of(found("blightwood_log", "Toxic planets."), found("blightwood_leaves", "Toxic planets."), found("blightwood_sapling", "From Blightwood leaves."), found("blight_cap", "Toxic planets."), found("murk_cap", "Toxic planets."), found("blight_grass", "Toxic planets.")), List.of(), false, null, null, List.of("find_food"));
        entry("Found", "black_hole", null, List.of(found("black_hole", "Dropped by the Space Wither.")), List.of(), false, null, null, List.of("space_wither"));

        howTo("start", "repair_machine", "Repair a machine");
        howTo("start", "build_first_ship", "Build your first ship");
        howTo("start", "build_pad", "Build a landing pad");
        howTo("start", "power_ship", "Power your ship");
        howTo("start", "seal_room", "Seal a room and fill it");
        howTo("start", "go_outside", "Go outside in a suit");
        howTo("start", "launch_land", "Launch and land");
        howTo("sustain", "find_fuel", "Find fuel");
        howTo("sustain", "find_food", "Find food");
        howTo("sustain", "find_gems", "Find green gems");
        howTo("explore", "travel_planet", "Travel to a planet");
        howTo("explore", "jump_system", "Jump to another system");
        howTo("explore", "dock", "Dock with a station");
        howTo("explore", "claim_wreck", "Claim a wreck");
        howTo("explore", "buy_ship", "Buy a ship");
        howTo("explore", "store_recall", "Store and recall a ship");
        howTo("explore", "fight_cannon", "Fight with a cannon");
        howTo("build", "tree_farm", "Build a tree farm");
        howTo("build", "mine_asteroids", "Mine asteroids");
        howTo("build", "make_hab", "Make a hab");
        howTo("build", "build_station", "Build a station");
        howTo("build", "power_station", "Power a station");
        howTo("build", "keep_repaired", "Keep your ship repaired");
        howTo("bosses", "space_wither", "The space wither");
        howTo("multiplayer", "make_crew", "Make a crew");
        howTo("multiplayer", "claim_place", "Claim a place");
        howTo("computers", "terminal", "Use the terminal");
        howTo("computers", "script", "Write a script");

        replace(new HowTo("build_pad", "start", "Build a landing pad", List.of("pad_computer"), List.of("Lay a rectangle of {item:minecraft:grass_block} grass or {item:minecraft:dirt} dirt, from 1 by 1 up to 32 by 32.", "Ring it with one block of {item:minecraft:cobblestone} cobblestone, level with the floor.", "Put a {entry:pad_computer} on the ring.", "Open the Pad Computer to check the pad."), true, List.of("launch_land", "buy_ship")));
        replace(new HowTo("repair_machine", "start", "Repair a machine", List.of("generator"), List.of("Find the broken machines: they are charred and dark, and they smoke.", "Craft a new one. Every recipe is already in your recipe book.", "Break the broken machine and put the new one in its place.", "The {entry:ship_computer} tells you what is still wrong."), true, List.of("power_ship", "launch_land")));
        replace(new HowTo("power_ship", "start", "Power your ship", List.of("generator", "battery", "system_upgrades"), List.of("Put fuel in the {entry:generator}. Any fuel a furnace takes works: a stick, a log, {item:minecraft:coal} coal, a {item:minecraft:lava_bucket} lava bucket.", "The Generator powers the controls, air, doors, cameras and engines through one shared bus.", "Spare power charges a {entry:battery}. A battery covers a short gap of about 15 seconds. It never holds fuel.", "The engines draw their fuel from the Generator, so a jump and a landing both cost fuel.", "An idle ship still burns about four fuel an hour, to keep the lights and air on.", "The {entry:ship_computer} shows how much fuel you have, and what a trip will cost.", "A hopper can feed a Generator from the top or the sides.", "{entry:system_upgrades} make a Generator give more power."), true, List.of("launch_land", "find_fuel")));
    }

    private static void replace(HowTo howTo)
    {
        for (int i = 0; i < HOW_TOS.size(); i++)
            if (HOW_TOS.get(i).id().equals(howTo.id()))
            {
                HOW_TOS.set(i, howTo);
                return;
            }
        throw new IllegalStateException("No how-to " + howTo.id());
    }

    /** The starter guide's steps for one start's first stage, and the shared steps of the later stages. */
    static List<Step> steps(Start start, String stage)
    {
        return switch (stage)
        {
            case "start" -> switch (start)
            {
                case CRASH -> List.of(new Step("Put on the {entry:space_suit}", "go_outside"), new Step("Replace the broken {entry:engine}", "repair_machine"), new Step("Replace the broken {entry:generator}", "repair_machine"), new Step("Replace the broken {entry:air_supply}", "repair_machine"), new Step("Replace the broken {entry:pad_computer}", "build_pad"), new Step("Launch", "launch_land"));
                case SHIP -> List.of(new Step("Put on the {entry:space_suit}", "go_outside"), new Step("Check your fuel at the {entry:ship_computer}", "power_ship"), new Step("Travel to a planet", "travel_planet"), new Step("Land on a pad", "launch_land"));
                case VANILLA -> List.of(new Step("Craft {entry:circuit_board}s", "build_first_ship"), new Step("Build a landing pad", "build_pad"), new Step("Build your first ship", "build_first_ship"), new Step("Seal a room and fill it with air", "seal_room"), new Step("Launch", "launch_land"));
            };
            case "sustain" -> List.of(new Step("Find fuel", "find_fuel"), new Step("Find food", "find_food"), new Step("Find {entry:green_gem}s", "find_gems"));
            case "explore" -> List.of(new Step("Jump to another system", "jump_system"), new Step("Dock with a station", "dock"), new Step("Claim a wreck", "claim_wreck"));
            case "build" -> List.of(new Step("Build a {entry:tree_farm}", "tree_farm"), new Step("Make a hab", "make_hab"), new Step("Build a station", "build_station"));
            case "bosses" -> List.of(new Step("Fight the space wither", "space_wither"));
            default -> List.of();
        };
    }

    /** The stage the starter guide is on, and how many of its steps are done. Stages before it are done. */
    static int currentStage(Progress progress)
    {
        return switch (progress)
        {
            case NEW -> 0;
            case PARTWAY -> 1;
            case DONE -> STARTER_STAGES;
        };
    }

    static int doneSteps(Progress progress)
    {
        return progress == Progress.PARTWAY ? 1 : 0;
    }

    static Entry entry(String id)
    {
        for (var entry : ENTRIES)
            if (entry.id().equals(id))
                return entry;
        throw new IllegalArgumentException("No entry " + id);
    }

    static HowTo howTo(String id)
    {
        for (var howTo : HOW_TOS)
            if (howTo.id().equals(id))
                return howTo;
        throw new IllegalArgumentException("No how-to " + id);
    }

    private GuideMockData()
    {
    }
}
