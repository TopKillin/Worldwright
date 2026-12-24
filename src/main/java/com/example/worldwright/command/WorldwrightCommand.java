package com.example.worldwright.command;

import com.example.worldwright.WorldwrightMod;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.AnchorNames;
import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.CellPos;
import com.example.worldwright.territory.Territories;
import com.example.worldwright.structure.Structures;
import com.example.worldwright.territory.TerritoryData;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** /ww faction ... and /ww anchor ... Reading is for everyone; changing is for admins. The rest is in {@link TerritoryCommand} and {@link ConflictCommand}. */
@EventBusSubscriber(modid = WorldwrightMod.MODID)
public final class WorldwrightCommand {
    /** How far "the nearest anchor" may be, in blocks. */
    private static final double NEAR = 64;

    private static final SimpleCommandExceptionType NO_ANCHOR_NEAR =
            new SimpleCommandExceptionType(Component.literal("No anchor within " + (int) NEAR + " blocks"));

    static final SuggestionProvider<CommandSourceStack> FACTIONS = (context, builder) ->
            SharedSuggestionProvider.suggest(FactionRegistry.get(context.getSource().getServer()).all().stream().map(Faction::id), builder);
    private static final SuggestionProvider<CommandSourceStack> TIERS = (context, builder) ->
            SharedSuggestionProvider.suggest(Arrays.stream(AnchorTier.values()).map(AnchorTier::id), builder);

    private WorldwrightCommand() {}

    @SubscribeEvent
    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("ww").then(faction()).then(anchor())
                .then(TerritoryCommand.here()).then(TerritoryCommand.map()).then(TerritoryCommand.borders()).then(TerritoryCommand.sim())
                .then(ConflictCommand.raid()).then(ConflictCommand.capture()).then(ConflictCommand.raze()).then(ConflictCommand.reclaim())
                .then(ConflictCommand.history()).then(PledgeCommand.pledge())
                .then(DirectorCommand.director()).then(DirectorCommand.roster()).then(ExpansionCommand.expand())
                .then(MarchCommand.march()));
    }

    // ------------------------------------------------------------------ /ww faction

    private static LiteralArgumentBuilder<CommandSourceStack> faction() {
        return Commands.literal("faction")
                .then(Commands.literal("list").executes(WorldwrightCommand::listFactions))
                .then(Commands.literal("info")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(FACTIONS)
                                .executes(WorldwrightCommand::factionInfo)))
                .then(Commands.literal("create").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("id", StringArgumentType.word())
                                .executes(context -> createFaction(context, null))
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(context -> createFaction(context, StringArgumentType.getString(context, "name"))))))
                .then(Commands.literal("remove").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(FACTIONS)
                                .executes(WorldwrightCommand::removeFaction)))
                .then(Commands.literal("enemy").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(FACTIONS)
                                .then(Commands.argument("other", StringArgumentType.word()).suggests(FACTIONS)
                                        .executes(context -> setEnemies(context, true))
                                        .then(Commands.argument("enemies", BoolArgumentType.bool())
                                                .executes(context -> setEnemies(context, BoolArgumentType.getBool(context, "enemies")))))));
    }

    private static int listFactions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var factions = FactionRegistry.get(source.getServer()).all();
        if (factions.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No factions yet. Make one with /ww faction create <id> [name]"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal(factions.size() + " faction(s):"), false);
        for (Faction faction : factions) {
            int anchors = Territories.anchorCount(source.getServer(), faction);
            MutableComponent line = Component.literal("  ").append(faction.displayName())
                    .append(Component.literal(" (" + faction.id() + ") " + anchors + " anchor(s)").withStyle(ChatFormatting.GRAY));
            if (faction.isFallen()) line.append(Component.literal(" Fallen").withStyle(ChatFormatting.DARK_RED));
            source.sendSuccess(() -> line, false);
        }
        return factions.size();
    }

    private static int factionInfo(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Faction faction = faction(context, "faction");
        String enemies = faction.enemies().isEmpty() ? "none" : String.join(", ", faction.enemies());
        int anchors = Territories.anchorCount(source.getServer(), faction);
        source.sendSuccess(() -> faction.displayName().append(Component.literal(" (" + faction.id() + ")").withStyle(ChatFormatting.GRAY)), false);
        source.sendSuccess(() -> Component.literal("  Anchors: " + anchors + "   Enemies: " + enemies
                + "   From: " + faction.source().id()), false);
        if (faction.isFallen()) {
            long days = (source.getLevel().getGameTime() - faction.fallenSince()) / 24000;
            source.sendSuccess(() -> Component.literal("  Fallen for " + days + " day(s)").withStyle(ChatFormatting.DARK_RED), false);
        }
        return 1;
    }

    private static int createFaction(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
        String id = StringArgumentType.getString(context, "id").toLowerCase(Locale.ROOT);
        FactionRegistry registry = FactionRegistry.get(context.getSource().getServer());
        if (!FactionRegistry.ID.matcher(id).matches())
            throw fail("A faction id uses only a-z, 0-9 and _ (at most 32)");
        if (registry.get(id) != null) throw fail("There is already a faction called " + id);
        Faction faction = Territories.createFaction(context.getSource().getServer(), id, name != null ? name : AnchorNames.titleCase(id), cause(context.getSource()));
        context.getSource().sendSuccess(() -> Component.literal("Created ").append(faction.displayName()), true);
        return 1;
    }

    private static int removeFaction(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        Faction faction = faction(context, "faction");
        int ruined = Territories.removeFaction(context.getSource().getServer(), faction, cause(context.getSource()));
        context.getSource().sendSuccess(() -> Component.literal("Removed ").append(faction.displayName())
                .append(ruined > 0 ? "; " + ruined + " of its anchors are now ruins" : ""), true);
        return 1;
    }

    private static int setEnemies(CommandContext<CommandSourceStack> context, boolean enemies) throws CommandSyntaxException {
        Faction one = faction(context, "faction");
        Faction other = faction(context, "other");
        if (one == other) throw fail("A faction can't be its own enemy");
        FactionRegistry.get(context.getSource().getServer()).setEnemies(one, other, enemies);
        context.getSource().sendSuccess(() -> one.displayName().append(" and ").append(other.displayName())
                .append(enemies ? " are now enemies" : " are no longer enemies"), true);
        return 1;
    }

    // ------------------------------------------------------------------ /ww anchor

    private static LiteralArgumentBuilder<CommandSourceStack> anchor() {
        return Commands.literal("anchor")
                .then(Commands.literal("list").executes(WorldwrightCommand::listAnchors))
                .then(Commands.literal("info").executes(WorldwrightCommand::anchorInfo))
                .then(Commands.literal("place").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(FACTIONS)
                                .then(Commands.argument("tier", StringArgumentType.word()).suggests(TIERS)
                                        .executes(context -> placeAnchor(context, null))
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(context -> placeAnchor(context, StringArgumentType.getString(context, "name")))))))
                .then(Commands.literal("rename").requires(source -> source.hasPermission(2))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(WorldwrightCommand::renameAnchor)))
                .then(Commands.literal("remove").requires(source -> source.hasPermission(2))
                        .executes(WorldwrightCommand::removeAnchor))
                .then(Commands.literal("build").requires(source -> source.hasPermission(2))
                        .executes(WorldwrightCommand::buildAnchor));
    }

    private static int listAnchors(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var anchors = TerritoryData.get(source.getLevel()).anchors();
        if (anchors.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No anchors in this dimension"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal(anchors.size() + " anchor(s) in this dimension:"), false);
        for (Anchor anchor : anchors) source.sendSuccess(() -> Component.literal("  ").append(summary(source, anchor)), false);
        return anchors.size();
    }

    private static int anchorInfo(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        TerritoryData data = TerritoryData.get(source.getLevel());
        Anchor anchor = nearest(source, data);
        source.sendSuccess(() -> summary(source, anchor), false);
        source.sendSuccess(() -> Component.literal("  Strength " + Math.round(anchor.strength()) + "/" + Math.round(anchor.tier().maxStrength)
                + "   Radius " + anchor.tier().radius + " cell(s)   State " + anchor.state().id()
                + "   Cell " + CellPos.toString(data.cellOf(anchor.pos()))
                + (anchor.paper() ? "   (paper: built when its chunks load)" : anchor.hasCore() ? "" : "   (no core block)"))
                .withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int placeAnchor(CommandContext<CommandSourceStack> context, String name) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        Faction faction = faction(context, "faction");
        String tierId = StringArgumentType.getString(context, "tier");
        AnchorTier tier = AnchorTier.byId(tierId.toLowerCase(Locale.ROOT));
        if (tier == null) throw fail("No tier called " + tierId + ". Tiers: "
                + Arrays.stream(AnchorTier.values()).map(AnchorTier::id).collect(Collectors.joining(", ")));
        ServerLevel level = source.getLevel();
        BlockPos pos = BlockPos.containing(source.getPosition());
        if (name == null) name = AnchorNames.defaultName(level, pos, tier);
        Anchor anchor;
        try {
            anchor = Conflicts.found(level, pos, name, faction, tier, false, cause(source));
        } catch (Conflicts.ConflictException e) {
            throw fail(e.getMessage());
        }
        source.sendSuccess(() -> Component.literal("Placed ").append(summary(source, anchor)), true);
        return 1;
    }

    private static int renameAnchor(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        TerritoryData data = TerritoryData.get(source.getLevel());
        Anchor anchor = nearest(source, data);
        String old = anchor.name();
        data.rename(anchor, StringArgumentType.getString(context, "name"));
        source.sendSuccess(() -> Component.literal("Renamed " + old + " to " + anchor.name()), true);
        return 1;
    }

    private static int removeAnchor(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        TerritoryData data = TerritoryData.get(source.getLevel());
        Anchor anchor = nearest(source, data);
        Conflicts.remove(source.getLevel(), anchor, cause(source));
        source.sendSuccess(() -> Component.literal("Removed " + anchor.name()), true);
        return 1;
    }

    /** Builds the nearest anchor's structure now: its first, the next tier's, or the missing blocks of the one it has. */
    private static int buildAnchor(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        TerritoryData data = TerritoryData.get(level);
        Anchor anchor = nearest(source, data);
        if (!Structures.ours(anchor)) throw fail(anchor.name() + " has a core a player placed, so Worldwright doesn't build there");
        if (anchor.owner() == null) throw fail(anchor.name() + " is a ruin: a faction has to reclaim it first");
        data.setPaper(anchor, true);
        Structures.Result result = Structures.build(level, anchor);
        switch (result) {
            case BUILT -> source.sendSuccess(() -> Component.literal("Built " + anchor.name() + " at " + anchor.pos().toShortString()), true);
            case NOT_LOADED -> throw fail("Not all of " + anchor.name() + "'s chunks are loaded. It's built when they are");
            case NO_ROOM -> throw fail("No room for " + anchor.name() + " within " + Structures.MAX_SHIFT
                    + " blocks: something a player built, water, or steep ground is in the way. It's tried again later");
            case NOT_OURS -> throw fail(anchor.name() + " can't be built");
        }
        return 1;
    }

    // ------------------------------------------------------------------ helpers

    static Faction faction(CommandContext<CommandSourceStack> context, String argument) throws CommandSyntaxException {
        String id = StringArgumentType.getString(context, argument);
        Faction faction = FactionRegistry.get(context.getSource().getServer()).get(id);
        if (faction == null) throw fail("No faction called " + id);
        return faction;
    }

    private static Anchor nearest(CommandSourceStack source, TerritoryData data) throws CommandSyntaxException {
        Anchor anchor = data.nearestAnchor(BlockPos.containing(source.getPosition()), NEAR);
        if (anchor == null) throw NO_ANCHOR_NEAR.create();
        return anchor;
    }

    /** "Fort Ashfall (fort_ashfall) Outpost of Ashen Empire at 10, 64, -20". */
    static MutableComponent summary(CommandSourceStack source, Anchor anchor) {
        Faction owner = anchor.owner() == null ? null : FactionRegistry.get(source.getServer()).get(anchor.owner());
        MutableComponent text = Component.literal(anchor.name()).withStyle(ChatFormatting.WHITE)
                .append(Component.literal(" (" + anchor.id() + ") ").withStyle(ChatFormatting.GRAY))
                .append(anchor.tier().displayName());
        if (owner != null) text.append(" of ").append(owner.displayName());
        else text.append(Component.literal(" (ruin)").withStyle(ChatFormatting.DARK_GRAY));
        BlockPos pos = anchor.pos();
        return text.append(Component.literal(" at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()).withStyle(ChatFormatting.GRAY));
    }

    /** "player:<uuid>" when a player ran it, otherwise "command". Written to the chronicle. */
    static String cause(CommandSourceStack source) {
        return source.getPlayer() != null ? "player:" + source.getPlayer().getUUID() : Chronicle.COMMAND;
    }

    static CommandSyntaxException fail(String message) {
        return new SimpleCommandExceptionType(Component.literal(message)).create();
    }
}
