package com.example.worldwright.command;

import com.example.worldwright.anchor.AnchorTier;
import com.example.worldwright.anchor.Anchor;
import com.example.worldwright.anchor.Conflicts;
import com.example.worldwright.chronicle.Chronicle;
import com.example.worldwright.faction.Faction;
import com.example.worldwright.faction.FactionRegistry;
import com.example.worldwright.territory.TerritoryData;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/** /ww raid, capture, raze and reclaim (admins), and /ww history (everyone). */
final class ConflictCommand {
    /** How many entries /ww history shows. */
    private static final int HISTORY_LINES = 10;

    private static final SuggestionProvider<CommandSourceStack> ANCHORS = (context, builder) ->
            SharedSuggestionProvider.suggest(TerritoryData.get(context.getSource().getLevel()).anchors().stream().map(Anchor::id), builder);

    private interface Event {
        void apply(ServerLevel level, Anchor anchor, @Nullable Faction faction, String cause) throws Conflicts.ConflictException;
    }

    private ConflictCommand() {}

    static LiteralArgumentBuilder<CommandSourceStack> raid() {
        return event("raid", false, (level, anchor, faction, cause) -> Conflicts.raid(level, anchor, faction, cause), "raided");
    }

    static LiteralArgumentBuilder<CommandSourceStack> capture() {
        return event("capture", true, (level, anchor, faction, cause) -> Conflicts.capture(level, anchor, faction, cause), "captured");
    }

    static LiteralArgumentBuilder<CommandSourceStack> raze() {
        return event("raze", false, (level, anchor, faction, cause) -> Conflicts.raze(level, anchor, faction, cause), "razed");
    }

    static LiteralArgumentBuilder<CommandSourceStack> reclaim() {
        return event("reclaim", true, (level, anchor, faction, cause) -> Conflicts.reclaim(level, anchor, faction, cause), "reclaimed");
    }

    /** /ww <name> <anchor> [faction]. When {@code needsFaction}, the faction is the new owner and must be given. */
    private static LiteralArgumentBuilder<CommandSourceStack> event(String name, boolean needsFaction, Event event, String done) {
        var anchorArgument = Commands.argument("anchor", StringArgumentType.word()).suggests(ANCHORS);
        var factionArgument = Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS)
                .executes(context -> run(context, event, WorldwrightCommand.faction(context, "faction"), done));
        if (!needsFaction) anchorArgument.executes(context -> run(context, event, null, done));
        return Commands.literal(name).requires(source -> source.hasPermission(2)).then(anchorArgument.then(factionArgument));
    }

    private static int run(CommandContext<CommandSourceStack> context, Event event, @Nullable Faction faction, String done)
            throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ServerLevel level = source.getLevel();
        String id = StringArgumentType.getString(context, "anchor");
        Anchor anchor = TerritoryData.get(level).anchor(id);
        if (anchor == null) throw WorldwrightCommand.fail("No anchor called " + id + " in this dimension");
        try {
            event.apply(level, anchor, faction, WorldwrightCommand.cause(source));
        } catch (Conflicts.ConflictException e) {
            throw WorldwrightCommand.fail(e.getMessage());
        }
        MutableComponent message = Component.literal(anchor.name() + " " + done);
        if (faction != null) message.append(" by ").append(faction.displayName());
        source.sendSuccess(() -> message.append(Component.literal(". Borders move over the next passes.").withStyle(ChatFormatting.GRAY)), true);
        return 1;
    }

    // ------------------------------------------------------------------ /ww history

    static LiteralArgumentBuilder<CommandSourceStack> history() {
        return Commands.literal("history")
                .then(Commands.literal("here").executes(context -> {
                    CommandSourceStack source = context.getSource();
                    long cell = TerritoryData.get(source.getLevel()).cellOf(BlockPos.containing(source.getPosition()));
                    return show(source, source.getLevel(), entry -> Chronicle.touches(entry, cell), "this cell");
                }))
                .then(Commands.literal("anchor")
                        .then(Commands.argument("anchor", StringArgumentType.word()).suggests(ANCHORS).executes(context -> {
                            String id = StringArgumentType.getString(context, "anchor");
                            return show(context.getSource(), context.getSource().getLevel(),
                                    entry -> id.equals(Chronicle.string(entry, "anchor")), id);
                        })))
                .then(Commands.literal("faction")
                        .then(Commands.argument("faction", StringArgumentType.word()).suggests(WorldwrightCommand.FACTIONS).executes(context -> {
                            // Removed factions are still in the history, so any id is allowed.
                            String id = StringArgumentType.getString(context, "faction");
                            Predicate<JsonObject> about = entry -> id.equals(Chronicle.string(entry, "faction")) || id.equals(Chronicle.string(entry, "from"));
                            // Faction events are in the Overworld's file; land and anchors in each dimension's own.
                            List<JsonObject> entries = new ArrayList<>();
                            MinecraftServer server = context.getSource().getServer();
                            for (ServerLevel level : server.getAllLevels()) entries.addAll(Chronicle.read(level).stream().filter(about).toList());
                            entries.sort((a, b) -> Long.compare(Chronicle.number(a, "tick"), Chronicle.number(b, "tick")));
                            return print(context.getSource(), entries, id);
                        })));
    }

    private static int show(CommandSourceStack source, ServerLevel level, Predicate<JsonObject> filter, String what) {
        return print(source, Chronicle.read(level).stream().filter(filter).toList(), what);
    }

    /** The last few entries, newest first. */
    private static int print(CommandSourceStack source, List<JsonObject> entries, String what) {
        if (entries.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No history for " + what + " yet"), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal("History of " + what + " (newest first):"), false);
        FactionRegistry registry = FactionRegistry.get(source.getServer());
        for (int i = entries.size() - 1; i >= Math.max(0, entries.size() - HISTORY_LINES); i--) {
            MutableComponent line = describe(source.getServer(), registry, entries.get(i));
            source.sendSuccess(() -> line, false);
        }
        return entries.size();
    }

    /** "Day 89: Fort Ashfall captured by Northern Alliance from Ashen Empire (by Steve)". */
    static MutableComponent describe(MinecraftServer server, FactionRegistry registry, JsonObject entry) {
        String type = String.valueOf(Chronicle.string(entry, "type"));
        String anchor = Chronicle.string(entry, "name");
        boolean knownActor = Chronicle.string(entry, "faction") != null;
        MutableComponent faction = name(registry, Chronicle.string(entry, "faction"));
        MutableComponent from = name(registry, Chronicle.string(entry, "from"));
        MutableComponent line = Component.literal("Day " + Chronicle.number(entry, "day") + ": ").withStyle(ChatFormatting.GRAY);
        MutableComponent text = switch (type) {
            case Chronicle.FOUND -> Component.literal(anchor + " founded by ").append(faction);
            case Chronicle.RAID -> withBy(Component.literal(anchor + " of ").append(from).append(" raided"), knownActor, faction);
            case Chronicle.CAPTURE -> Component.literal(anchor + " captured by ").append(faction).append(" from ").append(from);
            case Chronicle.RAZE -> withBy(Component.literal(anchor + " of ").append(from).append(" razed"), knownActor, faction);
            case Chronicle.RECLAIM -> Component.literal("The ruins of " + anchor + " reclaimed by ").append(faction);
            case Chronicle.UPGRADE -> Component.literal(anchor + " of ").append(faction).append(" grew into "
                    + aTier(Chronicle.string(entry, "tier")));
            case Chronicle.ANCHOR_REMOVED -> Component.literal(anchor + " removed from the world");
            case Chronicle.CELLS_GAINED -> faction.append(" gained " + Chronicle.number(entry, "count") + " cell(s)");
            case Chronicle.CELLS_LOST -> faction.append(" lost " + Chronicle.number(entry, "count") + " cell(s)");
            case Chronicle.FACTION_CREATED -> faction.append(" was founded");
            case Chronicle.FACTION_FALLEN -> faction.append(" has fallen: it holds no anchors");
            case Chronicle.FACTION_RESTORED -> faction.append(" has risen again");
            case Chronicle.FACTION_REMOVED -> faction.append(" is gone");
            default -> Component.literal(type);
        };
        line.append(text.withStyle(ChatFormatting.WHITE));
        String who = causeName(server, Chronicle.string(entry, "cause"));
        if (who != null) line.append(Component.literal(" (" + who + ")").withStyle(ChatFormatting.DARK_GRAY));
        return line;
    }

    /** "an outpost". */
    private static String aTier(String id) {
        AnchorTier tier = id == null ? null : AnchorTier.byId(id);
        if (tier == null) return "a bigger place";
        String name = tier.id();
        return ("aeiou".indexOf(name.charAt(0)) >= 0 ? "an " : "a ") + name;
    }

    private static MutableComponent withBy(MutableComponent text, boolean known, MutableComponent faction) {
        return known ? text.append(" by ").append(faction) : text;
    }

    /** The faction's colored name, or its id if it no longer exists. */
    private static MutableComponent name(FactionRegistry registry, @Nullable String id) {
        if (id == null) return Component.literal("someone");
        Faction faction = registry.get(id);
        return faction != null ? faction.displayName() : Component.literal(id);
    }

    /**
     * Who or what did it, for people: a player's name, a mob's name ("npc:&lt;type&gt;#&lt;name&gt;", or the type's
     * name for entries written before names were kept), or "spell &lt;name&gt;". Null for commands and the simulation.
     */
    @Nullable
    static String causeName(MinecraftServer server, @Nullable String cause) {
        if (cause == null) return null;
        if (cause.startsWith("npc:")) {
            String rest = cause.substring("npc:".length());
            int hash = rest.indexOf('#');
            if (hash >= 0) return rest.substring(hash + 1);
            ResourceLocation type = ResourceLocation.tryParse(rest);
            return type == null ? rest : BuiltInRegistries.ENTITY_TYPE.getOptional(type).map(t -> t.getDescription().getString()).orElse(rest);
        }
        if (cause.startsWith("spell:")) return "spell " + cause.substring("spell:".length());
        return playerName(server, cause);
    }

    @Nullable
    private static String playerName(MinecraftServer server, String cause) {
        if (!cause.startsWith("player:")) return null;
        try {
            UUID uuid = UUID.fromString(cause.substring("player:".length()));
            var cache = server.getProfileCache();
            Optional<GameProfile> profile = cache == null ? Optional.empty() : cache.get(uuid);
            return profile.map(GameProfile::getName).orElse("a player");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
